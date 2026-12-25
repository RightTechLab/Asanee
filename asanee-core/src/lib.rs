//! Everything Asanee decides, without a UI: the ledger that splits one Lightning wallet into
//! pockets, and the LNbits and NWC clients behind it. Calls block; the FFI layer runs them off the
//! UI thread.

pub mod calendar;
pub mod engine;
mod error;
pub mod http;
pub mod invoice;
pub mod lnbits;
pub mod lnurl;
pub mod money;
pub mod nwc;
pub mod rate;
pub mod remote;
pub mod secret;
pub mod store;
mod text;

pub use error::{Error, Result};

/// Random hex, for ids and tickets.
pub(crate) fn random_id() -> String {
    let mut bytes = [0u8; 16];
    getrandom::fill(&mut bytes).expect("the system has randomness");
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}
