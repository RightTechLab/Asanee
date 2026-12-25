use std::iter::Sum;
use std::ops::{Add, Sub};

use rusqlite::types::{Assign, FromSql, FromSqlResult, ToSql, ValueRef};

/// Millisatoshis. Signed, because loose money goes below zero when it was spent outside the app.
/// Arithmetic saturates: the numbers come from servers.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct Msat(pub i64);

/// Every bitcoin there will ever be.
pub const MAX_SATS: i64 = 21_000_000 * 100_000_000;

impl Msat {
    pub const ZERO: Msat = Msat(0);

    /// An amount as a server gave it. The limit, 21,000 bitcoin, keeps the database's own sums from overflowing.
    pub fn reported(msat: i64) -> Msat {
        const LIMIT: i64 = MAX_SATS;
        Msat(msat.clamp(-LIMIT, LIMIT))
    }

    pub fn from_sats(sats: i64) -> Msat {
        Msat(sats.saturating_mul(1_000))
    }

    /// Whole sats, rounded down: what a balance is worth.
    pub fn sats(self) -> i64 {
        self.0.div_euclid(1_000)
    }

    /// Whole sats, rounded up: what a price or a fee takes.
    pub fn sats_up(self) -> i64 {
        self.0.div_euclid(1_000) + i64::from(self.0.rem_euclid(1_000) > 0)
    }
}

impl Add for Msat {
    type Output = Msat;
    fn add(self, rhs: Msat) -> Msat {
        Msat(self.0.saturating_add(rhs.0))
    }
}

impl Sub for Msat {
    type Output = Msat;
    fn sub(self, rhs: Msat) -> Msat {
        Msat(self.0.saturating_sub(rhs.0))
    }
}

impl Sum for Msat {
    fn sum<I: Iterator<Item = Msat>>(iter: I) -> Msat {
        iter.fold(Msat::ZERO, Add::add)
    }
}

impl ToSql for Msat {
    fn to_sql(&self, to: Assign) -> rusqlite::Result<()> {
        self.0.to_sql(to)
    }
}

impl FromSql for Msat {
    fn column_result(value: ValueRef<'_>) -> FromSqlResult<Self> {
        i64::column_result(value).map(Msat)
    }
}
