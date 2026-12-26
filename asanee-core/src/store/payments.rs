use rusqlite::{Connection, OptionalExtension, Row, TransactionBehavior};

use super::accounts::{add_to_pocket, add_to_total, available, bump_epoch, pocket_exists, write_balances};
use super::{LOOSE, Store};
use crate::money::Msat;
use crate::remote::{Balances, RemoteTx};
use crate::{Error, Result};

pub(super) const UNRESOLVED: &str = "state IN ('reserved', 'checking')";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TxKind {
    In,
    Out,
    Move,
}

impl TxKind {
    pub(super) fn as_str(self) -> &'static str {
        match self {
            TxKind::In => "in",
            TxKind::Out => "out",
            TxKind::Move => "move",
        }
    }
}

/// `Reserved` -> `Settled`, `Failed` or `Checking`; `Checking` -> `Settled` or `Failed`. A `Failed`
/// payment that the service later lists as settled becomes `Settled`: its history is the truth.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TxState {
    /// This process is sending it right now.
    Reserved,
    /// It may have been sent. Only a lookup can tell.
    Checking,
    Settled,
    Failed,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Tx {
    pub id: i64,
    pub account: String,
    pub kind: TxKind,
    pub state: TxState,
    pub payment_hash: Option<String>,
    pub pocket: String,
    pub to_pocket: Option<String>,
    pub title: String,
    pub amount: Msat,
    /// The most it may be, until the payment settles.
    pub fee: Msat,
    pub at: i64,
    pub expires_at: i64,
}

pub(super) fn read_tx(r: &Row) -> rusqlite::Result<Tx> {
    Ok(Tx {
        id: r.get("id")?,
        account: r.get("account")?,
        kind: match r.get::<_, String>("kind")?.as_str() {
            "in" => TxKind::In,
            "move" => TxKind::Move,
            _ => TxKind::Out,
        },
        state: match r.get::<_, String>("state")?.as_str() {
            "settled" => TxState::Settled,
            "failed" => TxState::Failed,
            "reserved" => TxState::Reserved,
            _ => TxState::Checking,
        },
        payment_hash: r.get("payment_hash")?,
        pocket: r.get("pocket")?,
        to_pocket: r.get("to_pocket")?,
        title: r.get("title")?,
        amount: r.get("amount")?,
        fee: r.get("fee")?,
        at: r.get("at")?,
        expires_at: r.get("expires_at")?,
    })
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct IssuedInvoice {
    pub payment_hash: String,
    pub pocket: String,
    pub amount: Msat,
    pub expires_at: i64,
    pub paid: bool,
}

impl IssuedInvoice {
    pub fn as_received(&self, at: i64) -> RemoteTx {
        RemoteTx {
            place: self.pocket.clone(),
            payment_hash: self.payment_hash.clone(),
            incoming: true,
            amount: self.amount,
            fee: Msat::ZERO,
            at,
            title: String::new(),
        }
    }
}

fn read_invoice(r: &Row) -> rusqlite::Result<IssuedInvoice> {
    Ok(IssuedInvoice {
        payment_hash: r.get("payment_hash")?,
        pocket: r.get("pocket")?,
        amount: r.get("amount")?,
        expires_at: r.get("expires_at")?,
        paid: r.get::<_, String>("state")? == "paid",
    })
}

pub struct NewPayment<'a> {
    pub payment_hash: &'a str,
    pub from: &'a str,
    /// Set for a move between two pockets of the account.
    pub to: Option<&'a str>,
    pub title: &'a str,
    /// Tells payees apart when a repeated payment must be noticed.
    pub payee: &'a str,
    pub amount: Msat,
    pub max_fee: Msat,
    pub expires_at: i64,
}

/// Moves the money of a payment that went through. Does nothing the second time.
fn settle(conn: &Connection, id: i64, fee: Msat) -> Result<bool> {
    let changed = conn.execute("UPDATE tx SET state = 'settled', fee = ?2 WHERE id = ?1 AND state <> 'settled'", (id, fee))?;
    if changed == 0 {
        return Ok(false);
    }
    let tx = conn.query_row("SELECT * FROM tx WHERE id = ?1", [id], read_tx)?;
    let zero = Msat::ZERO;
    add_to_pocket(conn, &tx.account, &tx.pocket, zero - tx.amount - fee)?;
    match &tx.to_pocket {
        Some(to) => {
            add_to_pocket(conn, &tx.account, to, tx.amount)?;
            add_to_total(conn, &tx.account, zero - fee)?;
        }
        None => add_to_total(conn, &tx.account, zero - tx.amount - fee)?,
    }
    bump_epoch(conn, &tx.account)?;
    Ok(true)
}

/// Records money that arrived. Only an invoice this app made changes the ledger here; other money
/// is already in the balance the service reports.
fn receive(conn: &Connection, account: &str, tx: &RemoteTx) -> Result<bool> {
    if knows(conn, account, &tx.payment_hash, true)? {
        return Ok(false);
    }
    let issued_for: Option<String> =
        conn.query_row("SELECT pocket FROM invoice WHERE account = ?1 AND payment_hash = ?2", (account, &tx.payment_hash), |r| r.get(0)).optional()?;
    let place = issued_for.as_deref().unwrap_or(&tx.place);
    let place = if pocket_exists(conn, account, place)? { place } else { LOOSE };
    if issued_for.is_some() {
        conn.execute("UPDATE invoice SET state = 'paid' WHERE account = ?1 AND payment_hash = ?2", (account, &tx.payment_hash))?;
        add_to_pocket(conn, account, place, tx.amount)?;
        add_to_total(conn, account, tx.amount)?;
        bump_epoch(conn, account)?;
    }
    // Money sent from one pocket to another through an invoice is a move, not income.
    let moved = conn.execute(
        "UPDATE tx SET kind = 'move', to_pocket = ?3 WHERE account = ?1 AND payment_hash = ?2 AND kind = 'out' AND state = 'settled'",
        (account, &tx.payment_hash, place),
    )?;
    if moved == 0 {
        conn.execute(
            "INSERT INTO tx (account, kind, state, payment_hash, pocket, title, amount, fee, at) VALUES (?1, 'in', 'settled', ?2, ?3, ?4, ?5, 0, ?6)",
            (account, &tx.payment_hash, place, &tx.title, tx.amount, tx.at),
        )?;
    }
    Ok(true)
}

/// Records money that left. A payment of this app settles; one made elsewhere is only listed,
/// because the reported balance already shows it.
fn spent(conn: &Connection, account: &str, tx: &RemoteTx) -> Result<bool> {
    if knows(conn, account, &tx.payment_hash, false)? {
        return Ok(false);
    }
    let own: Option<i64> = conn
        .query_row(
            "SELECT id FROM tx WHERE account = ?1 AND payment_hash = ?2 AND kind <> 'in' ORDER BY state = 'failed', id DESC LIMIT 1",
            (account, &tx.payment_hash),
            |r| r.get(0),
        )
        .optional()?;
    if let Some(id) = own {
        return settle(conn, id, tx.fee);
    }
    let moved = conn.execute(
        "UPDATE tx SET kind = 'move', to_pocket = pocket, pocket = ?3, fee = ?4 WHERE account = ?1 AND payment_hash = ?2 AND kind = 'in'",
        (account, &tx.payment_hash, &tx.place, tx.fee),
    )?;
    if moved == 0 {
        conn.execute(
            "INSERT INTO tx (account, kind, state, payment_hash, pocket, title, amount, fee, at) VALUES (?1, 'out', 'settled', ?2, ?3, ?4, ?5, ?6, ?7)",
            (account, &tx.payment_hash, &tx.place, &tx.title, tx.amount, tx.fee, tx.at),
        )?;
    }
    Ok(true)
}

/// Whether this side of a settled payment is recorded.
fn knows(conn: &Connection, account: &str, payment_hash: &str, incoming: bool) -> Result<bool> {
    // The receiving side of this app's own move is part of the move, whatever its state.
    let side = if incoming { "kind <> 'out' AND (kind = 'in' OR state <> 'failed')" } else { "kind <> 'in' AND state = 'settled'" };
    let sql = format!("SELECT 1 FROM tx WHERE account = ?1 AND payment_hash = ?2 AND {side}");
    Ok(conn.prepare_cached(&sql)?.exists((account, payment_hash))?)
}

impl Store {
    /// Sets aside the amount and the highest fee, in one step with the checks, before anything is
    /// sent. The same invoice is refused while a payment of it is unresolved or after it settled.
    pub fn reserve(&mut self, account: &str, p: &NewPayment, now: i64) -> Result<i64> {
        let tx = self.conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let sent = "SELECT 1 FROM tx WHERE payment_hash = ?1 AND kind <> 'in' AND state <> 'failed' UNION SELECT 1 FROM sent_before WHERE payment_hash = ?1";
        if tx.prepare(sent)?.exists([p.payment_hash])? {
            return Err(Error::AlreadyPaid);
        }
        let short = p.amount + p.max_fee - available(&tx, account, p.from)?;
        if short > Msat::ZERO {
            return Err(Error::Insufficient { short_by: short.sats_up() });
        }
        let kind = if p.to.is_some() { TxKind::Move } else { TxKind::Out };
        tx.execute(
            "INSERT INTO tx (account, kind, state, payment_hash, pocket, to_pocket, title, payee, amount, fee, at, expires_at)
             VALUES (?1, ?2, 'reserved', ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)",
            (account, kind.as_str(), p.payment_hash, p.from, p.to, p.title, p.payee, p.amount, p.max_fee, now, p.expires_at),
        )?;
        let id = tx.last_insert_rowid();
        bump_epoch(&tx, account)?;
        tx.commit()?;
        Ok(id)
    }

    pub fn settle(&mut self, id: i64, fee: Msat) -> Result<()> {
        let tx = self.conn.transaction()?;
        settle(&tx, id, fee)?;
        Ok(tx.commit()?)
    }

    /// The service said that the payment did not happen.
    pub fn fail(&mut self, id: i64) -> Result<()> {
        self.conn.execute(&format!("UPDATE tx SET state = 'failed' WHERE id = ?1 AND {UNRESOLVED}"), [id])?;
        Ok(())
    }

    pub fn keep_checking(&mut self, id: i64) -> Result<()> {
        self.conn.execute("UPDATE tx SET state = 'checking' WHERE id = ?1 AND state = 'reserved'", [id])?;
        Ok(())
    }

    pub fn tx(&self, id: i64) -> Result<Tx> {
        self.conn.query_row("SELECT * FROM tx WHERE id = ?1", [id], read_tx).optional()?.ok_or(Error::Unsupported("no such payment"))
    }

    /// Whether a payment from or to `place` is unresolved.
    pub fn last_tx(&self) -> Result<i64> {
        Ok(self.conn.query_row("SELECT coalesce(max(id), 0) FROM tx", [], |r| r.get(0))?)
    }

    pub fn received_after(&self, account: &str, id: i64) -> Result<Vec<Tx>> {
        let mut query = self.conn.prepare_cached("SELECT * FROM tx WHERE account = ?1 AND id > ?2 AND kind = 'in' ORDER BY id")?;
        Ok(query.query_map((account, id), read_tx)?.collect::<rusqlite::Result<_>>()?)
    }

    pub fn is_checking(&self, account: &str, place: &str) -> Result<bool> {
        let sql = format!("SELECT 1 FROM tx WHERE account = ?1 AND ?2 IN (pocket, to_pocket) AND {UNRESOLVED}");
        Ok(self.conn.prepare(&sql)?.exists((account, place))?)
    }

    pub fn has_twin(&self, account: &str, payee: &str, amount: Msat) -> Result<bool> {
        let sql = format!("SELECT 1 FROM tx WHERE account = ?1 AND payee = ?2 AND amount = ?3 AND {UNRESOLVED}");
        Ok(self.conn.prepare(&sql)?.exists((account, payee, amount))?)
    }

    /// A move that exists only in the ledger, for NWC.
    pub fn move_in_ledger(&mut self, account: &str, from: &str, to: &str, amount: Msat, now: i64) -> Result<()> {
        let tx = self.conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        if to != LOOSE && !pocket_exists(&tx, account, to)? {
            return Err(Error::Unsupported("no such pocket"));
        }
        let short = amount - available(&tx, account, from)?;
        if short > Msat::ZERO {
            return Err(Error::Insufficient { short_by: short.sats_up() });
        }
        record_ledger_move(&tx, account, from, to, amount, now)?;
        Ok(tx.commit()?)
    }

    /// Gives an NWC pocket's whole allocation back to loose and removes the pocket. The allocation
    /// may be more than the account still has.
    pub fn dissolve_pocket(&mut self, account: &str, id: &str, now: i64) -> Result<()> {
        let tx = self.conn.transaction()?;
        let balance: Msat = tx.query_row("SELECT balance FROM pocket WHERE account = ?1 AND id = ?2", (account, id), |r| r.get(0))?;
        if balance > Msat::ZERO {
            record_ledger_move(&tx, account, id, LOOSE, balance, now)?;
        }
        tx.execute("DELETE FROM pocket WHERE account = ?1 AND id = ?2", (account, id))?;
        Ok(tx.commit()?)
    }

    pub fn add_invoice(&mut self, account: &str, invoice: &IssuedInvoice) -> Result<()> {
        self.conn.execute(
            "INSERT OR IGNORE INTO invoice (account, payment_hash, pocket, amount, expires_at) VALUES (?1, ?2, ?3, ?4, ?5)",
            (account, &invoice.payment_hash, &invoice.pocket, invoice.amount, invoice.expires_at),
        )?;
        Ok(())
    }

    /// An invoice this app made, with the account it belongs to.
    pub fn invoice(&self, payment_hash: &str) -> Result<Option<(String, IssuedInvoice)>> {
        let mut query = self.conn.prepare("SELECT * FROM invoice WHERE payment_hash = ?1")?;
        Ok(query.query_row([payment_hash], |r| Ok((r.get("account")?, read_invoice(r)?))).optional()?)
    }

    pub fn open_invoices(&self, account: &str) -> Result<Vec<IssuedInvoice>> {
        let mut query = self.conn.prepare("SELECT * FROM invoice WHERE account = ?1 AND state = 'open'")?;
        Ok(query.query_map([account], read_invoice)?.collect::<rusqlite::Result<_>>()?)
    }

    pub fn close_invoice(&mut self, account: &str, payment_hash: &str) -> Result<()> {
        self.conn.execute("UPDATE invoice SET state = 'closed' WHERE account = ?1 AND payment_hash = ?2 AND state = 'open'", (account, payment_hash))?;
        Ok(())
    }

    /// Credits an invoice this app made, once.
    pub fn credit(&mut self, account: &str, invoice: &IssuedInvoice, now: i64) -> Result<()> {
        let tx = self.conn.transaction()?;
        receive(&tx, account, &invoice.as_received(now))?;
        Ok(tx.commit()?)
    }

    pub fn is_new(&self, account: &str, tx: &RemoteTx) -> Result<bool> {
        Ok(!knows(&self.conn, account, &tx.payment_hash, tx.incoming)?)
    }

    /// Changes whenever this app changes the ledger. Balances asked for before that are out of date.
    pub fn epoch(&self, account: &str) -> Result<i64> {
        Ok(self.conn.query_row("SELECT epoch FROM account WHERE id = ?1", [account], |r| r.get(0))?)
    }

    /// Takes over what the service reported. Returns false, with the history taken but not the
    /// balances, when a payment started or ended while the service was being asked.
    pub fn apply(&mut self, account: &str, epoch: i64, txs: &[RemoteTx], balances: &Balances, held: &[(i64, Msat)], now: i64) -> Result<bool> {
        let tx = self.conn.transaction_with_behavior(TransactionBehavior::Immediate)?;
        let current: i64 = tx.query_row("SELECT epoch FROM account WHERE id = ?1", [account], |r| r.get(0))?;
        // The service may or may not have taken a payment being sent right now out of its balance.
        let sending = tx.prepare("SELECT 1 FROM tx WHERE account = ?1 AND state = 'reserved'")?.exists([account])?;
        for t in txs {
            if t.incoming { receive(&tx, account, t)? } else { spent(&tx, account, t)? };
        }
        let fresh = current == epoch && !sending;
        if fresh {
            write_balances(&tx, account, balances, held, now)?;
        }
        tx.commit()?;
        Ok(fresh)
    }
}

fn record_ledger_move(conn: &Connection, account: &str, from: &str, to: &str, amount: Msat, now: i64) -> Result<()> {
    conn.execute(
        "INSERT INTO tx (account, kind, state, pocket, to_pocket, title, amount, fee, at) VALUES (?1, 'move', 'settled', ?2, ?3, '', ?4, 0, ?5)",
        (account, from, to, amount, now),
    )?;
    add_to_pocket(conn, account, from, Msat::ZERO - amount)?;
    add_to_pocket(conn, account, to, amount)
}
