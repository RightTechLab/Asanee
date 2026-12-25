//! UniFFI surface over `asanee-core`. Amounts cross as whole sats (`i64`); the ledger underneath keeps
//! millisats. Every call that can reach the network blocks: Kotlin runs it on `Dispatchers.IO`.

uniffi::setup_scaffolding!();

mod app;
mod map;
mod types;

pub use app::*;
pub use types::*;

/// Implemented on the platform side with the Keychain or the Keystore. Holds every credential;
/// none is ever written to the database.
#[uniffi::export(with_foreign)]
pub trait SecretStore: Send + Sync {
    fn put(&self, key: String, value: String);
    fn get(&self, key: String) -> Option<String>;
    fn remove(&self, key: String);
}
