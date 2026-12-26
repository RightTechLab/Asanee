//! What LNbits and an NWC wallet have in common, in the ledger's words.

use crate::money::Msat;

/// The answer to a payment that may have left this device.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Sent {
    Settled { fee: Msat },
    /// The service said so. A guess is `Unknown`.
    Failed { reason: String },
    Unknown,
}

/// What the service knows about a payment hash.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Lookup {
    Settled { fee: Msat },
    Failed,
    /// In flight. The service has already taken `held` out of the balance it reports.
    Pending { held: Msat },
    /// The service has no such payment.
    Missing,
}

/// A settled transaction in the service's own history.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RemoteTx {
    /// The pocket whose wallet listed it.
    pub place: String,
    pub payment_hash: String,
    pub incoming: bool,
    pub amount: Msat,
    pub fee: Msat,
    pub at: i64,
    pub title: String,
}

/// Balances as the service reports them.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Balances {
    /// One wallet; the pockets exist only in the ledger.
    Total(Msat),
    /// One wallet per place, by pocket id. A place left out keeps its last known balance.
    Wallets(Vec<(String, Msat)>),
}
