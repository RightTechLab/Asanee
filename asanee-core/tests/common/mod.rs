#![allow(dead_code)]

pub mod lnbits;
pub mod relay;

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicI64, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use asanee_core::engine::{Engine, Options};
use asanee_core::http::Deadlines;
use asanee_core::rate::RateFeed;
use asanee_core::secret::{Secret, SecretStore};
use bitcoin::hashes::{Hash, sha256};
use bitcoin::secp256k1::{Secp256k1, SecretKey};
use lightning_invoice::{Currency, InvoiceBuilder, PaymentSecret};

pub fn now() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_secs() as i64
}

#[derive(Default)]
pub struct Keychain(pub Mutex<HashMap<String, String>>);

impl SecretStore for Keychain {
    fn put(&self, key: &str, value: &Secret) {
        self.0.lock().unwrap().insert(key.into(), value.expose().into());
    }
    fn get(&self, key: &str) -> Option<Secret> {
        self.0.lock().unwrap().get(key).map(Secret::new)
    }
    fn remove(&self, key: &str) {
        self.0.lock().unwrap().remove(key);
    }
}

/// One phone: a database file, a keychain and a clock that can be pushed forward.
pub struct Phone {
    pub path: PathBuf,
    pub keychain: Arc<Keychain>,
    pub ahead: Arc<AtomicI64>,
    pub rate_feeds: Vec<(RateFeed, String)>,
}

impl Phone {
    pub fn new() -> Phone {
        static NEXT: AtomicU64 = AtomicU64::new(0);
        let dir = std::env::temp_dir().join(format!("asanee-{}-{}", std::process::id(), NEXT.fetch_add(1, Ordering::Relaxed)));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        Phone { path: dir.join("asanee.db"), keychain: Arc::default(), ahead: Arc::default(), rate_feeds: vec![] }
    }

    /// Opens the app, as after a crash: nothing of the last run is left but the file and the keychain.
    pub fn open(&self) -> Engine {
        let ahead = self.ahead.clone();
        let options = Options {
            deadlines: Deadlines { connect: Duration::from_millis(500), request: Duration::from_secs(2), pay: Duration::from_millis(250) },
            rate_feeds: self.rate_feeds.clone(),
            clock: Arc::new(move || now() + ahead.load(Ordering::Relaxed)),
        };
        Engine::open(self.path.to_str().unwrap(), self.keychain.clone(), options).unwrap()
    }

    pub fn pass(&self, seconds: i64) {
        self.ahead.fetch_add(seconds, Ordering::Relaxed);
    }

    /// Every byte SQLite wrote.
    pub fn files(&self) -> Vec<u8> {
        let dir = std::fs::read_dir(self.path.parent().unwrap()).unwrap();
        dir.flat_map(|f| std::fs::read(f.unwrap().path()).unwrap()).collect()
    }
}

impl Drop for Phone {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(self.path.parent().unwrap());
    }
}

/// `text` is a plain description; `metadata` is committed to by its hash.
pub enum Says<'a> {
    Text(&'a str),
    Metadata(&'a str),
}

/// A signed invoice with a payment hash of its own.
pub fn invoice(msat: Option<u64>, says: Says, expiry: u64) -> String {
    invoice_on(Currency::Bitcoin, msat, says, expiry)
}

pub fn invoice_on(currency: Currency, msat: Option<u64>, says: Says, expiry: u64) -> String {
    static NEXT: AtomicU64 = AtomicU64::new(1);
    let mut preimage = [7u8; 32];
    preimage[..8].copy_from_slice(&NEXT.fetch_add(1, Ordering::Relaxed).to_be_bytes());
    let key = SecretKey::from_slice(&[0x42; 32]).unwrap();
    let builder = InvoiceBuilder::new(currency);
    let described = match says {
        Says::Text(t) => builder.description(t.into()),
        Says::Metadata(m) => builder.description_hash(sha256::Hash::hash(m.as_bytes())),
    };
    let builder = described
        .payment_hash(sha256::Hash::hash(&preimage))
        .payment_secret(PaymentSecret([9; 32]))
        .duration_since_epoch(Duration::from_secs(now() as u64))
        .expiry_time(Duration::from_secs(expiry))
        .min_final_cltv_expiry_delta(144);
    let builder = match msat {
        Some(msat) => builder.amount_milli_satoshis(msat),
        None => builder,
    };
    builder.build_signed(|h| Secp256k1::new().sign_ecdsa_recoverable(h, &key)).unwrap().to_string()
}

pub fn bill(sats: u64) -> String {
    invoice(Some(sats * 1_000), Says::Text("coffee"), 600)
}

pub fn hash_of(bolt11: &str) -> String {
    bolt11.parse::<lightning_invoice::Bolt11Invoice>().unwrap().payment_hash().to_string()
}

pub fn msat_of(bolt11: &str) -> Option<i64> {
    bolt11.parse::<lightning_invoice::Bolt11Invoice>().unwrap().amount_milli_satoshis().map(|a| a as i64)
}
