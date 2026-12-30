use rusqlite::{Connection, OptionalExtension, Row};

use super::payments::{UNRESOLVED, read_tx};
use super::{LOOSE, Store, Tx};
use crate::money::Msat;
use crate::remote::Balances;
use crate::{Error, Result};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Backend {
    Lnbits,
    Nwc,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Account {
    /// On LNbits the id of the main wallet, whose money is loose. On NWC the connection's public key.
    pub id: String,
    pub name: String,
    pub backend: Backend,
    /// The LNbits server. Empty on NWC, whose link is a secret.
    pub url: String,
    pub host: String,
    pub address_domain: Option<String>,
    /// What is there and not reserved.
    pub total: Msat,
    pub refreshed_at: Option<i64>,
    pub session_expired: bool,
    pub active: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Pocket {
    pub id: String,
    pub name: String,
    /// Whole sats. 0 when there is none.
    pub goal: i64,
    pub icon: String,
    pub color: u32,
    pub address_name: Option<String>,
    /// What is there and not reserved.
    pub balance: Msat,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Snapshot {
    pub account: Account,
    pub loose: Msat,
    pub pockets: Vec<Pocket>,
    pub checking: Vec<Tx>,
}

/// What unresolved payments hold back, in one place or (`?2` NULL) in the whole account.
const RESERVED: &str = "SELECT COALESCE(SUM(amount + fee), 0) FROM tx WHERE account = ?1 AND state IN ('reserved', 'checking') AND (?2 IS NULL OR pocket = ?2)";

fn reserved(conn: &Connection, account: &str, place: Option<&str>) -> Result<Msat> {
    Ok(conn.prepare_cached(RESERVED)?.query_row((account, place), |r| r.get(0))?)
}

fn read_account(r: &Row) -> rusqlite::Result<Account> {
    Ok(Account {
        id: r.get("id")?,
        name: r.get("name")?,
        backend: if r.get::<_, String>("backend")? == "nwc" { Backend::Nwc } else { Backend::Lnbits },
        url: r.get("url")?,
        host: r.get("host")?,
        address_domain: r.get("address_domain")?,
        total: r.get("total")?,
        refreshed_at: r.get("refreshed_at")?,
        session_expired: r.get("session_expired")?,
        active: r.get("active")?,
    })
}

/// A wallet that was asked for, and the ids of those there were before.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct WalletAttempt {
    pub name: String,
    pub known: Vec<String>,
}

pub(super) fn bump_epoch(conn: &Connection, account: &str) -> Result<()> {
    conn.execute("UPDATE account SET epoch = epoch + 1 WHERE id = ?1", [account])?;
    Ok(())
}

/// Adds to a pocket. Loose money needs no change: it is what remains.
pub(super) fn add_to_pocket(conn: &Connection, account: &str, place: &str, amount: Msat) -> Result<()> {
    conn.execute("UPDATE pocket SET balance = balance + ?3 WHERE account = ?1 AND id = ?2", (account, place, amount))?;
    Ok(())
}

pub(super) fn add_to_total(conn: &Connection, account: &str, amount: Msat) -> Result<()> {
    conn.execute("UPDATE account SET total = total + ?2 WHERE id = ?1", (account, amount))?;
    Ok(())
}

pub(super) fn pocket_exists(conn: &Connection, account: &str, place: &str) -> Result<bool> {
    Ok(conn.prepare_cached("SELECT 1 FROM pocket WHERE account = ?1 AND id = ?2")?.exists((account, place))?)
}

/// What `place` may spend: its own free money, and never more than the account has free.
pub(super) fn available(conn: &Connection, account: &str, place: &str) -> Result<Msat> {
    let total: Msat = conn.query_row("SELECT total FROM account WHERE id = ?1", [account], |r| r.get(0))?;
    let free = total - reserved(conn, account, None)?;
    let held = if place == LOOSE {
        total - conn.query_row("SELECT COALESCE(SUM(balance), 0) FROM pocket WHERE account = ?1", [account], |r| r.get(0))?
    } else {
        let balance = conn.query_row("SELECT balance FROM pocket WHERE account = ?1 AND id = ?2", (account, place), |r| r.get(0));
        balance.optional()?.ok_or(Error::Unsupported("no such pocket"))?
    };
    Ok(free.min(held - reserved(conn, account, Some(place))?))
}

/// Writes balances the service reported. `held` is what each payment in flight has already taken out
/// of them.
pub(super) fn write_balances(conn: &Connection, account: &str, balances: &Balances, held: &[(i64, Msat)], now: i64) -> Result<()> {
    let mut in_flight = Vec::new();
    for (id, amount) in held {
        let place = conn.query_row("SELECT pocket FROM tx WHERE id = ?1 AND state = 'checking'", [id], |r| r.get::<_, String>(0)).optional()?;
        in_flight.extend(place.map(|p| (p, *amount)));
    }
    let extra = |place: &str| in_flight.iter().filter(|(p, _)| p == place).map(|(_, a)| *a).sum::<Msat>();
    let total = match balances {
        Balances::Total(reported) => *reported + in_flight.iter().map(|(_, a)| *a).sum(),
        Balances::Wallets(wallets) => {
            let mut loose = total_minus_pockets(conn, account)?;
            for (place, reported) in wallets {
                let balance = *reported + extra(place);
                if place == LOOSE {
                    loose = balance;
                }
                conn.execute("UPDATE pocket SET balance = ?3 WHERE account = ?1 AND id = ?2", (account, place, balance))?;
            }
            loose + conn.query_row("SELECT COALESCE(SUM(balance), 0) FROM pocket WHERE account = ?1", [account], |r| r.get(0))?
        }
    };
    conn.execute("UPDATE account SET total = ?2, refreshed_at = ?3 WHERE id = ?1", (account, total, now))?;
    Ok(())
}

fn total_minus_pockets(conn: &Connection, account: &str) -> Result<Msat> {
    let sql = "SELECT total - (SELECT COALESCE(SUM(balance), 0) FROM pocket WHERE account = ?1) FROM account WHERE id = ?1";
    Ok(conn.query_row(sql, [account], |r| r.get(0))?)
}

impl Store {
    pub fn accounts(&self) -> Result<Vec<Account>> {
        let mut query = self.conn.prepare("SELECT * FROM account ORDER BY seq")?;
        let mut accounts = query.query_map([], read_account)?.collect::<rusqlite::Result<Vec<_>>>()?;
        for a in &mut accounts {
            a.total = a.total - reserved(&self.conn, &a.id, None)?;
        }
        Ok(accounts)
    }

    pub fn active(&self) -> Result<Option<Account>> {
        Ok(self.accounts()?.into_iter().find(|a| a.active))
    }

    pub fn account(&self, id: &str) -> Result<Account> {
        self.accounts()?.into_iter().find(|a| a.id == id).ok_or(Error::Unsupported("no such account"))
    }

    pub fn activate(&mut self, id: &str) -> Result<()> {
        self.account(id)?;
        self.conn.execute("UPDATE account SET active = (id = ?1)", [id])?;
        Ok(())
    }

    pub fn set_session_expired(&mut self, id: &str, expired: bool) -> Result<()> {
        self.conn.execute("UPDATE account SET session_expired = ?2 WHERE id = ?1", (id, expired))?;
        Ok(())
    }

    /// Adds an account, or brings back one that is already here with its name and pockets. Makes it
    /// the active one.
    pub fn connect(&mut self, account: &Account, pockets: &[Pocket]) -> Result<()> {
        let tx = self.conn.transaction()?;
        tx.execute(
            "INSERT INTO account (id, name, backend, url, host, address_domain, total) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
             ON CONFLICT (id) DO UPDATE SET url = excluded.url, host = excluded.host, address_domain = excluded.address_domain, session_expired = 0, epoch = epoch + 1",
            (
                &account.id,
                &account.name,
                match account.backend {
                    Backend::Lnbits => "lnbits",
                    Backend::Nwc => "nwc",
                },
                &account.url,
                &account.host,
                &account.address_domain,
                account.total,
            ),
        )?;
        for p in pockets {
            if insert_pocket(&tx, &account.id, p)? && account.backend == Backend::Lnbits {
                add_to_total(&tx, &account.id, p.balance)?;
            }
        }
        tx.execute("UPDATE account SET active = (id = ?1)", [&account.id])?;
        Ok(tx.commit()?)
    }

    pub fn set_address_domain(&mut self, account: &str, domain: Option<&str>) -> Result<()> {
        self.conn.execute("UPDATE account SET address_domain = ?2 WHERE id = ?1", (account, domain))?;
        Ok(())
    }

    pub fn remove_account(&mut self, id: &str) -> Result<()> {
        let tx = self.conn.transaction()?;
        tx.execute(
            "INSERT OR IGNORE INTO sent_before SELECT payment_hash FROM tx
             WHERE account = ?1 AND kind <> 'in' AND state <> 'failed' AND payment_hash IS NOT NULL",
            [id],
        )?;
        tx.execute("DELETE FROM account WHERE id = ?1", [id])?;
        tx.execute(
            "UPDATE account SET active = 1 WHERE seq = (SELECT MIN(seq) FROM account) AND NOT EXISTS (SELECT 1 FROM account WHERE active)",
            [],
        )?;
        Ok(tx.commit()?)
    }

    pub fn snapshot(&self, account: &str) -> Result<Snapshot> {
        let account = self.account(account)?;
        let pockets = self.pockets(&account.id)?;
        let mut query = self.conn.prepare(&format!("SELECT * FROM tx WHERE account = ?1 AND {UNRESOLVED} ORDER BY at DESC, id DESC"))?;
        let checking = query.query_map([&account.id], read_tx)?.collect::<rusqlite::Result<_>>()?;
        Ok(Snapshot { loose: account.total - pockets.iter().map(|p| p.balance).sum(), account, pockets, checking })
    }

    pub fn pockets(&self, account: &str) -> Result<Vec<Pocket>> {
        let mut query = self.conn.prepare("SELECT * FROM pocket WHERE account = ?1 ORDER BY seq")?;
        let read = |r: &Row| {
            Ok(Pocket {
                id: r.get("id")?,
                name: r.get("name")?,
                goal: r.get("goal")?,
                icon: r.get("icon")?,
                color: r.get("color")?,
                address_name: r.get("address_name")?,
                balance: r.get("balance")?,
            })
        };
        let mut pockets = query.query_map([account], read)?.collect::<rusqlite::Result<Vec<_>>>()?;
        for p in &mut pockets {
            p.balance = p.balance - reserved(&self.conn, account, Some(&p.id))?;
        }
        Ok(pockets)
    }

    pub fn pocket(&self, account: &str, id: &str) -> Result<Pocket> {
        self.pockets(account)?.into_iter().find(|p| p.id == id).ok_or(Error::Unsupported("no such pocket"))
    }

    /// Also ends the attempt to make its wallet.
    pub fn add_pocket(&mut self, account: &str, pocket: &Pocket) -> Result<()> {
        let tx = self.conn.transaction()?;
        insert_pocket(&tx, account, pocket)?;
        tx.execute("DELETE FROM wallet_attempt WHERE account = ?1", [account])?;
        Ok(tx.commit()?)
    }

    pub fn wallet_attempt(&self, account: &str) -> Result<Option<WalletAttempt>> {
        let read = |r: &Row| Ok(WalletAttempt { name: r.get("name")?, known: r.get::<_, String>("known")?.split(' ').map(str::to_string).collect() });
        Ok(self.conn.query_row("SELECT * FROM wallet_attempt WHERE account = ?1", [account], read).optional()?)
    }

    pub fn set_wallet_attempt(&mut self, account: &str, attempt: &WalletAttempt) -> Result<()> {
        self.conn.execute(
            "INSERT OR REPLACE INTO wallet_attempt (account, name, known) VALUES (?1, ?2, ?3)",
            (account, &attempt.name, attempt.known.join(" ")),
        )?;
        Ok(())
    }

    pub fn leftover_tokens(&self, account: &str, url: &str) -> Result<Vec<String>> {
        let mut query = self.conn.prepare_cached("SELECT id FROM leftover_token WHERE account = ?1 AND url = ?2")?;
        Ok(query.query_map((account, url), |r| r.get(0))?.collect::<rusqlite::Result<_>>()?)
    }

    pub fn add_leftover_token(&mut self, account: &str, url: &str, id: &str) -> Result<()> {
        self.conn.execute("INSERT OR IGNORE INTO leftover_token (account, url, id) VALUES (?1, ?2, ?3)", (account, url, id))?;
        Ok(())
    }

    pub fn forget_leftover_token(&mut self, account: &str, url: &str, id: &str) -> Result<()> {
        self.conn.execute("DELETE FROM leftover_token WHERE account = ?1 AND url = ?2 AND id = ?3", (account, url, id))?;
        Ok(())
    }

    /// Everything but the balance.
    pub fn edit_pocket(&mut self, account: &str, p: &Pocket) -> Result<()> {
        self.conn.execute(
            "UPDATE pocket SET name = ?3, goal = ?4, icon = ?5, color = ?6, address_name = ?7 WHERE account = ?1 AND id = ?2",
            (account, &p.id, &p.name, p.goal, &p.icon, p.color, &p.address_name),
        )?;
        Ok(())
    }

    /// The caller has emptied the pocket or knows that its wallet is gone.
    pub fn remove_pocket(&mut self, account: &str, id: &str) -> Result<()> {
        let tx = self.conn.transaction()?;
        let backend: String = tx.query_row("SELECT backend FROM account WHERE id = ?1", [account], |r| r.get(0))?;
        if backend == "lnbits" {
            // Its wallet went with it, so what the ledger still had there is not loose now.
            tx.execute(
                "UPDATE account SET total = total - COALESCE((SELECT balance FROM pocket WHERE account = ?1 AND id = ?2), 0) WHERE id = ?1",
                (account, id),
            )?;
        }
        tx.execute("DELETE FROM pocket WHERE account = ?1 AND id = ?2", (account, id))?;
        bump_epoch(&tx, account)?;
        Ok(tx.commit()?)
    }

    pub fn available(&self, account: &str, place: &str) -> Result<Msat> {
        available(&self.conn, account, place)
    }
}

/// False when the pocket was already there.
fn insert_pocket(conn: &Connection, account: &str, p: &Pocket) -> Result<bool> {
    let added = conn.execute(
        "INSERT OR IGNORE INTO pocket (account, id, name, goal, icon, color, address_name, balance) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)",
        (account, &p.id, &p.name, p.goal, &p.icon, p.color, &p.address_name, p.balance),
    )?;
    Ok(added == 1)
}
