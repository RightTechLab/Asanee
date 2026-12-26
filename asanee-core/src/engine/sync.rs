//! Catching up with the service: unresolved payments, new transactions, balances.

use super::{Engine, Remote, token_key, wallet_key};
use crate::invoice::Bolt11;
use crate::money::Msat;
use crate::remote::{Balances, Lookup, RemoteTx, Sent};
use crate::secret::Secret;
use crate::store::{Account, Backend, LOOSE, Snapshot, Tx, TxState};
use crate::{Error, Result};

/// Enough for the first import of a long history, and an end for a server that never stops.
const MAX_PAGES: usize = 50;
/// How far the service's clock may be behind this one.
const CLOCK_SKEW: i64 = 60;
/// How long a payment may stay in flight after its invoice expired: the 2,016 blocks nodes allow a route to be locked,
/// and a day.
const LONGEST_HOLD: i64 = 15 * 86_400;

impl Remote<'_> {
    fn key(secrets: &dyn crate::secret::SecretStore, account: &str, place: &str) -> Result<Secret> {
        secrets.get(&wallet_key(account, place)).ok_or(Error::SessionExpired)
    }

    /// An error means nothing was sent.
    pub(super) fn pay(&mut self, place: &str, bolt11: &str, amount: Option<Msat>) -> Result<Sent> {
        match self {
            Remote::Lnbits { api, secrets, account } => api.pay(&Self::key(*secrets, account, place)?, bolt11, amount),
            Remote::Nwc(session) => session.pay(bolt11, amount),
        }
    }

    pub(super) fn make_invoice(&mut self, place: &str, sats: i64, expiry: Option<u32>) -> Result<Bolt11> {
        match self {
            Remote::Lnbits { api, secrets, account } => api.make_invoice(&Self::key(*secrets, account, place)?, sats, expiry),
            Remote::Nwc(session) => session.make_invoice(Msat::from_sats(sats)),
        }
    }

    pub(super) fn received(&mut self, place: &str, payment_hash: &str) -> Result<bool> {
        match self {
            Remote::Lnbits { api, secrets, account } => api.received(&Self::key(*secrets, account, place)?, payment_hash),
            Remote::Nwc(session) => session.received(payment_hash),
        }
    }

    fn lookup(&mut self, tx: &Tx) -> Result<Lookup> {
        let hash = tx.payment_hash.as_deref().unwrap_or_default();
        match self {
            Remote::Lnbits { api, secrets, account } => api.lookup(&Self::key(*secrets, account, &tx.pocket)?, hash),
            Remote::Nwc(session) => session.lookup(hash, tx.amount),
        }
    }

    fn page(&mut self, place: &str, page: usize) -> Result<(Vec<RemoteTx>, bool)> {
        match self {
            Remote::Lnbits { api, secrets, account } => api.payments(&Self::key(*secrets, account, place)?, place, page),
            Remote::Nwc(session) => session.transactions(place, page),
        }
    }
}

/// What LNbits says about the account's wallets.
struct Wallets {
    balances: Balances,
    /// Pockets whose wallet no longer exists.
    gone: Vec<String>,
}

/// Money that came in. `pocket` is its name, or `None` for the loose money.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Income {
    pub pocket: Option<String>,
    pub amount: Msat,
}

impl Engine {
    /// Refreshes every account and tells what came in that nothing had seen before. An account that cannot be reached
    /// is left for the next time.
    pub fn look_for_income(&self) -> Result<Vec<Income>> {
        let mut found = Vec::new();
        for account in self.accounts()? {
            self.note(&format!("look: asking {}", account.host));
            match self.sync_for_news(&account) {
                Ok(news) => {
                    // Without its credentials an account is not an error, only blind.
                    let blind = self.store().account(&account.id).is_ok_and(|a| a.session_expired);
                    self.note(&format!("look: {} new{}", news.len(), if blind { ", session expired" } else { "" }));
                    found.extend(news);
                }
                Err(e) => self.note(&format!("look: failed, {e}")),
            }
        }
        Ok(found)
    }

    /// [`Engine::refresh`], telling what came in.
    pub fn refresh_for_news(&self) -> Result<Vec<Income>> {
        match self.sync_for_news(&self.active()?) {
            Err(Error::SessionExpired) => Ok(vec![]),
            Ok(news) => {
                if !news.is_empty() {
                    self.note(&format!("app: {} new", news.len()));
                }
                Ok(news)
            }
            Err(e) => Err(e),
        }
    }

    fn sync_for_news(&self, account: &Account) -> Result<Vec<Income>> {
        let seen = self.store().last_tx()?;
        self.sync(account)?;
        // The first refresh lists the whole past, which is no news.
        if account.refreshed_at.is_none() {
            return Ok(vec![]);
        }
        let store = self.store();
        let name = |id: &str| if id == LOOSE { Ok(None) } else { store.pocket(&account.id, id).map(|p| Some(p.name)) };
        store.received_after(&account.id, seen)?.into_iter().map(|tx| Ok(Income { pocket: name(&tx.pocket)?, amount: tx.amount })).collect()
    }

    pub fn refresh(&self) -> Result<Snapshot> {
        let account = self.active()?;
        match self.sync(&account) {
            Err(Error::SessionExpired) | Ok(()) => self.store().snapshot(&account.id),
            Err(e) => Err(e),
        }
    }

    /// Only asks. Nothing here can send a payment.
    pub(super) fn sync(&self, account: &Account) -> Result<()> {
        let result = self.catch_up(account);
        self.noting_expiry(account, result)
    }

    fn catch_up(&self, account: &Account) -> Result<()> {
        let mut remote = self.remote(account)?;
        let now = self.now();
        let checking = self.store().snapshot(&account.id)?.checking;
        let (mut held, mut never_arrived) = (Vec::new(), Vec::new());
        // LNbits writes a payment down before it sends it, so one it does not know was never sent. An NWC wallet may
        // just not say, while the payee still holds the money.
        let grace = match account.backend {
            Backend::Lnbits => CLOCK_SKEW,
            Backend::Nwc => LONGEST_HOLD,
        };
        // A `Reserved` payment belongs to the call that is sending it.
        for tx in checking.iter().filter(|t| t.state == TxState::Checking) {
            match remote.lookup(tx) {
                Ok(Lookup::Settled { fee }) => self.store().settle(tx.id, fee)?,
                Ok(Lookup::Failed) => self.store().fail(tx.id)?,
                Ok(Lookup::Pending { held: taken }) => held.push((tx.id, taken)),
                // The request may still be on its way. After the invoice expired nothing new can be sent.
                Ok(Lookup::Missing) if tx.expires_at.saturating_add(grace) < now => never_arrived.push(tx.id),
                Ok(Lookup::Missing) => {}
                Err(e @ Error::Unreachable(_)) => return Err(e),
                Err(_) => {}
            }
        }

        let epoch = self.store().epoch(&account.id)?;
        let mut places = vec![LOOSE.to_string()];
        if matches!(remote, Remote::Lnbits { .. }) {
            places.extend(self.store().pockets(&account.id)?.into_iter().map(|p| p.id));
        }
        let mut txs = self.new_transactions(account, &mut remote, &places)?;
        let (balances, gone) = match &mut remote {
            Remote::Lnbits { .. } => {
                let wallets = self.wallets(account, &places)?;
                (wallets.balances, wallets.gone)
            }
            Remote::Nwc(session) => {
                let open = self.store().open_invoices(&account.id)?;
                for invoice in open {
                    if txs.iter().any(|t| t.incoming && t.payment_hash == invoice.payment_hash) {
                        continue;
                    }
                    match session.received(&invoice.payment_hash) {
                        Ok(true) => txs.push(invoice.as_received(now)),
                        Ok(false) if invoice.expires_at.saturating_add(CLOCK_SKEW) < now => self.store().close_invoice(&account.id, &invoice.payment_hash)?,
                        Err(e @ Error::Unreachable(_)) => return Err(e),
                        _ => {}
                    }
                }
                let total = session.balance()?;
                self.store().set_session_expired(&account.id, false)?;
                (Balances::Total(total), vec![])
            }
        };

        let mut store = self.store();
        store.apply(&account.id, epoch, &txs, &balances, &held, now)?;
        for id in never_arrived {
            store.fail(id)?;
        }
        for pocket in gone {
            if !store.is_checking(&account.id, &pocket)? {
                store.remove_pocket(&account.id, &pocket)?;
                self.secrets.remove(&wallet_key(&account.id, &pocket));
            }
        }
        Ok(())
    }

    fn new_transactions(&self, account: &Account, remote: &mut Remote, places: &[String]) -> Result<Vec<RemoteTx>> {
        let mut txs = Vec::new();
        for place in places {
            for page in 0..MAX_PAGES {
                let (listed, more) = match remote.page(place, page) {
                    Ok(listed) => listed,
                    // The key of this wallet stopped working. The others may be fine.
                    Err(Error::SessionExpired) if matches!(remote, Remote::Lnbits { .. }) => break,
                    Err(e) => return Err(e),
                };
                let mut any_new = false;
                for tx in &listed {
                    any_new |= self.store().is_new(&account.id, tx)?;
                }
                txs.extend(listed);
                if !any_new || !more {
                    break;
                }
            }
        }
        Ok(txs)
    }

    /// With the account token one request tells everything. Without it the wallet keys still give the
    /// balances.
    fn wallets(&self, account: &Account, places: &[String]) -> Result<Wallets> {
        let api = self.lnbits(account)?;
        let wallet_id = |place: &str| if place == LOOSE { account.id.clone() } else { place.to_string() };
        let listed = self.secret(&token_key(&account.id)).and_then(|token| api.wallets(&token));
        let (mut balances, mut gone) = (Vec::new(), Vec::new());
        match listed {
            Ok(wallets) => {
                // Held throughout, or a disconnect in between would leave the keys behind for good.
                let mut store = self.store();
                store.account(&account.id)?;
                for place in places {
                    match wallets.iter().find(|w| w.id == wallet_id(place)) {
                        Some(w) => {
                            self.secrets.put(&wallet_key(&account.id, place), &w.key);
                            balances.push((place.clone(), w.balance));
                        }
                        None if place == LOOSE => return Err(Error::SessionExpired),
                        None => gone.push(place.clone()),
                    }
                }
                store.set_session_expired(&account.id, false)?;
            }
            Err(Error::SessionExpired) => {
                self.store().set_session_expired(&account.id, true)?;
                for place in places {
                    let key = self.secret(&wallet_key(&account.id, place));
                    match key.and_then(|key| api.balance(&key)) {
                        Ok(balance) => balances.push((place.clone(), balance)),
                        Err(Error::SessionExpired | Error::Service(_)) => {}
                        Err(e) => return Err(e),
                    }
                }
            }
            Err(e) => return Err(e),
        }
        Ok(Wallets { balances: Balances::Wallets(balances), gone })
    }
}
