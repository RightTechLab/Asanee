//! Pockets, moves between them, and receiving into them.

use super::{Engine, PayOutcome, token_key, wallet_key};
use crate::lnbits::{Lnbits, RemoteWallet};
use crate::lnurl;
use crate::money::{MAX_SATS, Msat};
use crate::secret::Secret;
use crate::store::{Account, Backend, IssuedInvoice, LOOSE, NewPayment, Pocket, WalletAttempt};
use crate::text::plain;
use crate::{Error, Result, random_id};

/// Seconds. Short, so a move that never arrived is settled as failed soon.
const MOVE_EXPIRY: u32 = 300;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PocketDraft {
    pub name: String,
    pub goal: i64,
    pub icon: String,
    pub color: u32,
    pub address_name: Option<String>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AddressCheck {
    Free,
    Taken,
    Invalid,
    Unknown,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Invoice {
    pub bolt11: String,
    pub payment_hash: String,
    pub amount: Msat,
    pub expires_at: i64,
}

fn whole_sats(amount: i64) -> Result<Msat> {
    if (1..=MAX_SATS).contains(&amount) { Ok(Msat::from_sats(amount)) } else { Err(Error::OutOfRange { min: 1, max: MAX_SATS }) }
}

impl Engine {
    fn wallet_secret(&self, account: &Account, place: &str) -> Result<Secret> {
        self.secret(&wallet_key(&account.id, place))
    }

    /// Runs what needs the account token, and notes when it no longer works.
    fn as_owner<T>(&self, account: &Account, run: impl FnOnce(&Lnbits, &Secret) -> Result<T>) -> Result<T> {
        let api = self.lnbits(account)?;
        let result = self.secret(&token_key(&account.id)).and_then(|token| run(&api, &token));
        self.noting_expiry(account, result)
    }

    pub fn check_address_name(&self, name: &str) -> Result<AddressCheck> {
        let account = self.active()?;
        if account.address_domain.is_none() {
            return Err(Error::Unsupported("this account has no Lightning addresses"));
        }
        if !lnurl::valid_name(name) {
            return Ok(AddressCheck::Invalid);
        }
        Ok(match self.lnbits(&account)?.address_taken(name) {
            Ok(Some(true)) => AddressCheck::Taken,
            Ok(Some(false)) => AddressCheck::Free,
            Ok(None) | Err(_) => AddressCheck::Unknown,
        })
    }

    pub fn create_pocket(&self, draft: PocketDraft) -> Result<Pocket> {
        let account = self.active()?;
        let mut pocket = Pocket {
            id: random_id(),
            name: draft.name,
            goal: draft.goal,
            icon: draft.icon,
            color: draft.color,
            address_name: draft.address_name,
            balance: Msat::ZERO,
        };
        if pocket.address_name.is_some() && account.address_domain.is_none() {
            return Err(Error::Unsupported("this account has no Lightning addresses"));
        }
        if account.backend == Backend::Lnbits {
            let wallet = self.as_owner(&account, |api, token| {
                let (wallet, addresses) = match self.lost_wallet(&account, api, token, &pocket.name)? {
                    Some(lost) => {
                        let addresses = if account.address_domain.is_some() { api.addresses(&lost.key)? } else { vec![] };
                        (lost, addresses)
                    }
                    None => (api.create_wallet(token, &pocket.name)?, vec![]),
                };
                for (_, old) in addresses.iter().filter(|(_, name)| Some(name) != pocket.address_name.as_ref()) {
                    api.delete_address(&wallet.key, old)?;
                }
                if let Some(name) = &pocket.address_name
                    && !addresses.iter().any(|(_, has)| has == name)
                    && let Err(e) = api.create_address(&wallet.key, &wallet.id, name)
                {
                    // A lost answer may hide an address that was made and would keep the name.
                    let _ = api.delete_address(&wallet.key, name);
                    let _ = api.delete_wallet(token, &wallet.id);
                    return Err(e);
                }
                Ok(wallet)
            })?;
            self.secrets.put(&wallet_key(&account.id, &wallet.id), &wallet.key);
            pocket.id = wallet.id;
        }
        self.store().add_pocket(&account.id, &pocket)?;
        Ok(pocket)
    }

    /// The wallet of an earlier attempt whose answer never came, so that trying again does not make a second one.
    /// Without one, writes down the attempt that is about to start.
    fn lost_wallet(&self, account: &Account, api: &Lnbits, token: &Secret, name: &str) -> Result<Option<RemoteWallet>> {
        let wallets = api.wallets(token)?;
        let (attempt, pockets) = {
            let store = self.store();
            (store.wallet_attempt(&account.id)?, store.pockets(&account.id)?)
        };
        if let Some(mut attempt) = attempt {
            // By either name: the answer to the renaming below can get lost too.
            let ours = |w: &&RemoteWallet| {
                (w.name == plain(&attempt.name) || w.name == plain(name))
                    && w.balance == Msat::ZERO
                    && !attempt.known.contains(&w.id)
                    && !pockets.iter().any(|p| p.id == w.id)
            };
            if let Some(lost) = wallets.iter().find(ours) {
                if attempt.name != name {
                    api.rename_wallet(&lost.key, name)?;
                    attempt.name = name.into();
                    self.store().set_wallet_attempt(&account.id, &attempt)?;
                }
                return Ok(Some(lost.clone()));
            }
        }
        let known = wallets.into_iter().map(|w| w.id).collect();
        self.store().set_wallet_attempt(&account.id, &WalletAttempt { name: name.into(), known })?;
        Ok(None)
    }

    pub fn update_pocket(&self, id: &str, draft: PocketDraft) -> Result<Pocket> {
        let account = self.active()?;
        let mut pocket = self.store().pocket(&account.id, id)?;
        if draft.address_name.is_some() && account.address_domain.is_none() {
            return Err(Error::Unsupported("this account has no Lightning addresses"));
        }
        if account.backend == Backend::Lnbits {
            let api = self.lnbits(&account)?;
            if draft.address_name != pocket.address_name {
                let key = self.wallet_secret(&account, id)?;
                // The new address first: when its name is taken the old one must still work.
                if let Some(new) = &draft.address_name {
                    api.create_address(&key, id, new)?;
                }
                let old = std::mem::replace(&mut pocket.address_name, draft.address_name.clone());
                let removed = old.map_or(Ok(()), |old| api.delete_address(&key, &old));
                if draft.address_name.is_none() {
                    removed?;
                }
                self.store().edit_pocket(&account.id, &pocket)?;
            }
            if draft.name != pocket.name {
                api.rename_wallet(&self.wallet_secret(&account, id)?, &draft.name)?;
            }
        }
        let pocket = Pocket { name: draft.name, goal: draft.goal, icon: draft.icon, color: draft.color, ..pocket };
        self.store().edit_pocket(&account.id, &pocket)?;
        Ok(pocket)
    }

    pub fn delete_pocket(&self, id: &str) -> Result<()> {
        let account = self.active()?;
        self.store().pocket(&account.id, id)?;
        if account.backend == Backend::Lnbits {
            // The move below takes the ledger's word for what the pocket holds.
            self.sync(&account)?;
            if self.store().pocket(&account.id, id).is_err() {
                return Ok(());
            }
        }
        {
            let mut store = self.store();
            if store.is_checking(&account.id, id)? {
                return Err(Error::AlreadyPaid);
            }
            if account.backend == Backend::Nwc {
                return store.dissolve_pocket(&account.id, id, self.now());
            }
            // Whoever holds the invoice could still pay it, into a wallet that nobody can open.
            let open = store.open_invoices(&account.id)?;
            if let Some(until) = open.iter().filter(|i| i.pocket == id && i.expires_at > self.now()).map(|i| i.expires_at).max() {
                return Err(Error::AwaitingPayment { until });
            }
        }
        self.as_owner(&account, |api, token| {
            // Less than one sat cannot be moved and does not count.
            let left = || -> Result<Option<i64>> { Ok(api.wallets(token)?.iter().find(|w| w.id == id).map(|w| w.balance.sats())) };
            let Some(balance) = left()? else { return Ok(()) };
            if balance > 0 {
                match self.move_wallet_sats(&account, id, LOOSE, balance)? {
                    PayOutcome::Paid { .. } => {}
                    PayOutcome::Failed { reason } => return Err(Error::Service(reason)),
                    PayOutcome::Checking => return Err(Error::AlreadyPaid),
                }
            }
            still_empty(left()?)?;
            let key = self.wallet_secret(&account, id)?;
            let address = self.store().pocket(&account.id, id)?.address_name;
            if let Some(name) = address {
                api.delete_address(&key, &name)?;
            }
            // Someone may have paid into the address until just now.
            still_empty(left()?)?;
            if self.store().is_checking(&account.id, id)? {
                return Err(Error::AlreadyPaid);
            }
            api.delete_wallet(token, id)
        })?;
        self.store().remove_pocket(&account.id, id)?;
        self.secrets.remove(&wallet_key(&account.id, id));
        Ok(())
    }

    /// `Checking` means the move was sent and shows up in the snapshot's unresolved payments.
    pub fn move_sats(&self, from: &str, to: &str, amount: i64) -> Result<PayOutcome> {
        let account = self.active()?;
        let msat = whole_sats(amount)?;
        if from == to {
            return Err(Error::Unsupported("a move needs two pockets"));
        }
        if account.backend == Backend::Nwc {
            self.store().move_in_ledger(&account.id, from, to, msat, self.now())?;
            return Ok(PayOutcome::Paid { fee: Msat::ZERO });
        }
        let short = msat - self.store().available(&account.id, from)?;
        if short > Msat::ZERO {
            return Err(Error::Insufficient { short_by: short.sats_up() });
        }
        self.move_wallet_sats(&account, from, to, amount)
    }

    /// An invoice on `to`, paid by `from`. Dying before the payment leaves an unpaid invoice; dying
    /// after it leaves a `Checking` move that a lookup resolves.
    fn move_wallet_sats(&self, account: &Account, from: &str, to: &str, amount: i64) -> Result<PayOutcome> {
        let made = self.lnbits(account)?.make_invoice(&self.wallet_secret(account, to)?, amount, Some(MOVE_EXPIRY));
        let invoice = self.noting_expiry(account, made)?;
        let payment = NewPayment {
            payment_hash: &invoice.payment_hash,
            from,
            to: Some(to),
            title: "",
            payee: to,
            amount: Msat::from_sats(amount),
            max_fee: Msat::ZERO,
            expires_at: invoice.expires_at,
        };
        Ok(self.send(&account.id, &invoice, &payment)?.outcome)
    }

    pub fn address_qr_text(&self, id: &str) -> Result<Option<String>> {
        let account = self.active()?;
        if id == LOOSE {
            return Ok(None);
        }
        let name = self.store().pocket(&account.id, id)?.address_name;
        let url = name.zip(account.address_domain).and_then(|(name, domain)| lnurl::address_url(&format!("{name}@{domain}")));
        Ok(url.map(|url| format!("lightning:{}", lnurl::encode(&url))))
    }

    pub fn make_invoice(&self, place: &str, amount: i64) -> Result<Invoice> {
        let account = self.active()?;
        let msat = whole_sats(amount)?;
        self.store().available(&account.id, place)?;
        let made = self.remote(&account).and_then(|mut remote| remote.make_invoice(place, amount, None));
        let made = self.noting_expiry(&account, made)?;
        let issued = IssuedInvoice { payment_hash: made.payment_hash, pocket: place.into(), amount: msat, expires_at: made.expires_at, paid: false };
        self.store().add_invoice(&account.id, &issued)?;
        Ok(Invoice { bolt11: made.text, payment_hash: issued.payment_hash, amount: msat, expires_at: issued.expires_at })
    }

    pub fn invoice_paid(&self, payment_hash: &str) -> Result<bool> {
        let (account, invoice) = self.store().invoice(payment_hash)?.ok_or(Error::Unsupported("not an invoice of this app"))?;
        if invoice.paid {
            return Ok(true);
        }
        let account = self.store().account(&account)?;
        let asked = self.remote(&account).and_then(|mut remote| remote.received(&invoice.pocket, payment_hash));
        let paid = self.noting_expiry(&account, asked)?;
        if paid {
            self.store().credit(&account.id, &invoice, self.now())?;
            self.note("invoice on screen: paid");
        }
        Ok(paid)
    }
}

/// `None`: the wallet is gone, which is as good as empty.
fn still_empty(balance: Option<i64>) -> Result<()> {
    match balance {
        Some(left) if left > 0 => Err(Error::Insufficient { short_by: left }),
        _ => Ok(()),
    }
}
