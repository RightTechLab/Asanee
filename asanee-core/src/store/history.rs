use super::payments::read_tx;
use super::{Store, Tx, TxKind};
use crate::Result;
use crate::calendar::bangkok_month;
use crate::money::Msat;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct HistoryFilter {
    pub year: i32,
    pub month: u32,
    pub pocket: Option<String>,
    pub kind: Option<TxKind>,
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct History {
    pub txs: Vec<Tx>,
    pub money_in: Msat,
    /// With fees, and with what unresolved payments reserve.
    pub money_out: Msat,
    pub has_older: bool,
    pub has_newer: bool,
}

impl Store {
    /// One month in Bangkok, newest first.
    pub fn history(&self, account: &str, filter: &HistoryFilter) -> Result<History> {
        let Some((start, end)) = bangkok_month(filter.year, filter.month) else { return Ok(History::default()) };
        let visible = "account = ?1 AND state <> 'failed' AND (?2 IS NULL OR ?2 IN (pocket, to_pocket))";
        let mut query = self.conn.prepare(&format!("SELECT * FROM tx WHERE {visible} AND at >= ?3 AND at < ?4 ORDER BY at DESC, id DESC"))?;
        let mut txs = query.query_map((account, &filter.pocket, start, end), read_tx)?.collect::<rusqlite::Result<Vec<_>>>()?;
        let sum = |kind| txs.iter().filter(|t| t.kind == kind).map(|t| t.amount + t.fee).sum();
        let (money_in, money_out) = (sum(TxKind::In), sum(TxKind::Out));
        txs.retain(|t| filter.kind.is_none_or(|k| k == t.kind));
        let beyond = |side: &str, at: i64| -> Result<bool> {
            Ok(self.conn.prepare(&format!("SELECT 1 FROM tx WHERE {visible} AND at {side} ?3"))?.exists((account, &filter.pocket, at))?)
        };
        Ok(History { txs, money_in, money_out, has_older: beyond("<", start)?, has_newer: beyond(">=", end)? })
    }
}
