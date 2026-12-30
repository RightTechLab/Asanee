//! The operations behind the UI. The ledger is locked only while SQLite works, never during a
//! request.

mod connect;
mod pay;
mod pockets;
mod sync;

use std::collections::HashMap;
use std::sync::{Arc, Mutex, MutexGuard};

use url::Url;

pub use connect::{ImportPreview, ImportWallet, LoginStep};
pub use pay::{PayOutcome, Payee, PayeeKind, Payment, Quote};
pub use pockets::{AddressCheck, Invoice, PocketDraft};
pub use sync::Income;

use crate::http::{Deadlines, Http};
use crate::lnbits::{Lnbits, token_id};
use crate::nwc::{self, Session};
use crate::rate::{RateFeed, RateSource};
use crate::secret::{Secret, SecretStore};
use crate::store::{Account, Backend, History, HistoryFilter, LOOSE, Snapshot, Store};
use crate::{Error, Result};

pub struct Options {
    pub deadlines: Deadlines,
    pub rate_feeds: Vec<(RateFeed, String)>,
    /// Unix seconds.
    pub clock: Arc<dyn Fn() -> i64 + Send + Sync>,
}

impl Default for Options {
    fn default() -> Options {
        Options {
            deadlines: Deadlines::default(),
            rate_feeds: RateFeed::ALL.map(|(feed, url)| (feed, url.to_string())).to_vec(),
            clock: Arc::new(|| nostr::types::Timestamp::now().as_secs() as i64),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Prefs {
    pub lock_on_open: bool,
    pub ask_before_pay: bool,
    pub hide_on_open: bool,
    pub baht_first: bool,
    pub notify: bool,
    pub theme: Theme,
    pub language: Language,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Theme {
    /// The phone's own.
    #[default]
    System,
    Light,
    Dark,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Language {
    /// Thai on a Thai phone, English on any other.
    #[default]
    System,
    Thai,
    English,
}

pub struct Engine {
    store: Mutex<Store>,
    secrets: Arc<dyn SecretStore>,
    http: Http,
    rates: RateSource,
    clock: Arc<dyn Fn() -> i64 + Send + Sync>,
    /// Only the latest login: a new one drops the password of the one before.
    login: Mutex<Option<connect::Login>>,
    payees: Mutex<HashMap<String, pay::Ticket>>,
}

/// An open way to an account's service.
enum Remote<'a> {
    Lnbits { api: Lnbits<'a>, secrets: &'a dyn SecretStore, account: String },
    Nwc(Box<Session>),
}

fn token_key(account: &str) -> String {
    format!("asanee.{account}.token")
}

fn link_key(account: &str) -> String {
    format!("asanee.{account}.nwc")
}

/// `place` is a pocket id, which on LNbits is its wallet id, or loose, which is the main wallet.
fn wallet_key(account: &str, place: &str) -> String {
    format!("asanee.{account}.wallet.{place}")
}

impl Engine {
    pub fn open(path: &str, secrets: Arc<dyn SecretStore>, options: Options) -> Result<Engine> {
        Ok(Engine {
            store: Mutex::new(Store::open(path)?),
            secrets,
            http: Http::new(options.deadlines),
            rates: RateSource::new(options.rate_feeds),
            clock: options.clock,
            login: Mutex::new(None),
            payees: Mutex::default(),
        })
    }

    fn store(&self) -> MutexGuard<'_, Store> {
        self.store.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn now(&self) -> i64 {
        (self.clock)()
    }

    fn active(&self) -> Result<Account> {
        self.store().active()?.ok_or(Error::Unsupported("no account is connected"))
    }

    fn secret(&self, key: &str) -> Result<Secret> {
        self.secrets.get(key).ok_or(Error::SessionExpired)
    }

    fn lnbits(&self, account: &Account) -> Result<Lnbits<'_>> {
        let base = Url::parse(&account.url).map_err(|e| Error::Database(e.to_string()))?;
        Ok(Lnbits { http: &self.http, base })
    }

    fn remote(&self, account: &Account) -> Result<Remote<'_>> {
        Ok(match account.backend {
            Backend::Lnbits => Remote::Lnbits { api: self.lnbits(account)?, secrets: &*self.secrets, account: account.id.clone() },
            Backend::Nwc => {
                let link = nwc::Link::parse(&self.secret(&link_key(&account.id))?).map_err(|_| Error::SessionExpired)?;
                Remote::Nwc(Box::new(link.open(self.http.deadlines)?))
            }
        })
    }

    /// Remembers that a credential stopped working, for the screens that ask without the network.
    fn noting_expiry<T>(&self, account: &Account, result: Result<T>) -> Result<T> {
        if matches!(result, Err(Error::SessionExpired)) {
            self.store().set_session_expired(&account.id, true)?;
        }
        result
    }

    /// Adds a line to the journal, which tells afterwards what happened in the background. Must not hold a credential.
    pub fn note(&self, what: &str) {
        // The journal is worth less than whatever it tells about.
        let _ = self.store().note(self.now(), what);
    }

    pub fn accounts(&self) -> Result<Vec<Account>> {
        self.store().accounts()
    }

    pub fn activate(&self, account: &str) -> Result<()> {
        self.store().activate(account)
    }

    pub fn disconnect(&self, account: &str) -> Result<()> {
        let mut store = self.store();
        // The server would take the token for up to a year more. The next login with a password cancels it.
        if let Some(id) = self.secrets.get(&token_key(account)).and_then(|t| token_id(&t)) {
            let url = store.account(account)?.url;
            store.add_leftover_token(account, &url, &id)?;
        }
        for key in [token_key(account), link_key(account), wallet_key(account, LOOSE)] {
            self.secrets.remove(&key);
        }
        for pocket in store.pockets(account)? {
            self.secrets.remove(&wallet_key(account, &pocket.id));
        }
        store.remove_account(account)
    }

    pub fn snapshot(&self) -> Result<Option<Snapshot>> {
        let store = self.store();
        store.active()?.map(|a| store.snapshot(&a.id)).transpose()
    }

    pub fn history(&self, filter: &HistoryFilter) -> Result<History> {
        let account = self.active()?;
        self.store().history(&account.id, filter)
    }

    pub fn btc_thb(&self) -> Result<f64> {
        self.rates.btc_thb()
    }

    pub fn prefs(&self) -> Result<Prefs> {
        let store = self.store();
        let flag = |key, default| store.pref(key).map(|v| v.map_or(default, |v| v != 0));
        Ok(Prefs {
            lock_on_open: flag("lock_on_open", true)?,
            ask_before_pay: flag("ask_before_pay", true)?,
            hide_on_open: flag("hide_on_open", false)?,
            baht_first: flag("baht_first", false)?,
            notify: flag("notify", false)?,
            theme: match store.pref("theme")? {
                Some(1) => Theme::Light,
                Some(2) => Theme::Dark,
                _ => Theme::System,
            },
            language: match store.pref("language")? {
                Some(1) => Language::Thai,
                Some(2) => Language::English,
                _ => Language::System,
            },
        })
    }

    pub fn set_prefs(&self, p: Prefs) -> Result<()> {
        self.store().set_prefs(&[
            ("lock_on_open", p.lock_on_open.into()),
            ("ask_before_pay", p.ask_before_pay.into()),
            ("hide_on_open", p.hide_on_open.into()),
            ("baht_first", p.baht_first.into()),
            ("notify", p.notify.into()),
            ("theme", p.theme as i64),
            ("language", p.language as i64),
        ])
    }
}
