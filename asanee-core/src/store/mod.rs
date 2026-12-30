//! The ledger, in one SQLite file. No credential is ever written here.
//!
//! `account.total` and `pocket.balance` still contain the money of unresolved payments. What the
//! user sees and may spend is that minus what those payments reserve. Loose money is not stored: it
//! is whatever the pockets do not hold, so loose + pockets == total cannot break.

mod accounts;
mod history;
mod payments;

use std::path::Path;

use rusqlite::Connection;

pub use accounts::{Account, Backend, Pocket, Snapshot, WalletAttempt};
pub use history::{History, HistoryFilter};
pub use payments::{IssuedInvoice, NewPayment, Tx, TxKind, TxState};

use crate::{Error, Result};

/// The pocket id of money that is in no pocket.
pub const LOOSE: &str = "loose";

const SCHEMA_VERSION: i64 = 3;
/// Lines the journal keeps: some days of looking.
const JOURNAL_LINES: i64 = 1_000;

pub struct Store {
    conn: Connection,
}

impl Store {
    pub fn open(path: impl AsRef<Path>) -> Result<Store> {
        let mut conn = Connection::open(path)?;
        conn.execute_batch("PRAGMA journal_mode = WAL; PRAGMA foreign_keys = ON;")?;
        let version: i64 = conn.query_row("PRAGMA user_version", [], |r| r.get(0))?;
        if version > SCHEMA_VERSION {
            return Err(Error::Database(format!("schema version {version} is newer than this app")));
        }
        let tx = conn.transaction()?;
        if version < 1 {
            tx.execute_batch(include_str!("schema.sql"))?;
        }
        if version < 2 {
            tx.execute_batch(include_str!("schema_2.sql"))?;
        }
        if version < 3 {
            tx.execute_batch(include_str!("schema_3.sql"))?;
        }
        tx.pragma_update(None, "user_version", SCHEMA_VERSION)?;
        // The app died while sending, so the payment may have left.
        tx.execute("UPDATE tx SET state = 'checking' WHERE state = 'reserved'", [])?;
        tx.commit()?;
        Ok(Store { conn })
    }

    pub fn note(&mut self, at: i64, what: &str) -> Result<()> {
        self.conn.execute("INSERT INTO journal (at, what) VALUES (?1, ?2)", (at, what))?;
        self.conn.execute("DELETE FROM journal WHERE id <= ?1", [self.conn.last_insert_rowid() - JOURNAL_LINES])?;
        Ok(())
    }

    pub fn pref(&self, key: &str) -> Result<Option<i64>> {
        let mut query = self.conn.prepare_cached("SELECT value FROM pref WHERE key = ?1")?;
        Ok(query.query_map([key], |r| r.get(0))?.next().transpose()?)
    }

    pub fn set_prefs(&mut self, prefs: &[(&str, i64)]) -> Result<()> {
        let tx = self.conn.transaction()?;
        for (key, value) in prefs {
            tx.execute("INSERT INTO pref (key, value) VALUES (?1, ?2) ON CONFLICT (key) DO UPDATE SET value = excluded.value", (key, value))?;
        }
        Ok(tx.commit()?)
    }
}
