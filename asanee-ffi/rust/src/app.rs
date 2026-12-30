use std::sync::Arc;

use asanee_core::engine::{self, Engine, Options};
use asanee_core::money::Msat;
use asanee_core::secret::{self, Secret};
use asanee_core::store;

use crate::{
    Account, AddressCheck, AsaneeError, History, HistoryFilter, ImportPreview, Income, Invoice, LoginStep, PayOutcome, Payee, Payment, Pocket, PocketDraft,
    Prefs, Qr, Quote, SecretStore, Snapshot,
};

type Result<T> = std::result::Result<T, AsaneeError>;

struct Platform(Arc<dyn SecretStore>);

impl secret::SecretStore for Platform {
    fn put(&self, key: &str, value: &Secret) {
        self.0.put(key.into(), value.expose().into());
    }
    fn get(&self, key: &str) -> Option<Secret> {
        self.0.get(key.into()).map(Secret::new)
    }
    fn remove(&self, key: &str) {
        self.0.remove(key.into());
    }
}

/// The whole app behind the UI. Calls marked "network" block until an answer or a deadline.
#[derive(uniffi::Object)]
pub struct Asanee {
    engine: Engine,
}

#[uniffi::export]
impl Asanee {
    #[uniffi::constructor]
    pub fn open(db_path: String, secrets: Arc<dyn SecretStore>) -> Result<Arc<Self>> {
        let engine = Engine::open(&db_path, Arc::new(Platform(secrets)), Options::default())?;
        Ok(Arc::new(Asanee { engine }))
    }

    pub fn accounts(&self) -> Result<Vec<Account>> {
        Ok(self.engine.accounts()?.into_iter().map(Into::into).collect())
    }
    pub fn activate(&self, account_id: String) -> Result<()> {
        Ok(self.engine.activate(&account_id)?)
    }
    /// Forgets the account and its credentials on this device. Money and wallets stay on the service, and so does the
    /// LNbits token, until the next login to the same account with a password cancels it.
    pub fn disconnect(&self, account_id: String) -> Result<()> {
        Ok(self.engine.disconnect(&account_id)?)
    }

    /// Network. The normalized server address when an LNbits answers there.
    pub fn check_server(&self, address: String) -> Result<String> {
        Ok(self.engine.check_server(&address)?)
    }
    /// Network. The password is used once and never stored.
    pub fn login(&self, server: String, username: String, password: String) -> Result<LoginStep> {
        Ok(self.engine.login(&server, &username, Secret::new(password))?.into())
    }
    /// Network. On `WrongCode` the ticket stays usable; on `CodeExpired` it does not.
    pub fn submit_code(&self, ticket: String, code: String) -> Result<()> {
        Ok(self.engine.submit_code(&ticket, &code)?)
    }
    /// Network. Returns a ready ticket.
    pub fn use_token(&self, server: String, token: String) -> Result<String> {
        Ok(self.engine.use_token(&server, Secret::new(token))?)
    }
    /// Drops a login that the user gave up, and its password. Waits for a `submit_code` that is under way.
    pub fn cancel_login(&self, ticket: String) {
        self.engine.end_login(&ticket);
    }
    /// Network.
    pub fn import_preview(&self, ticket: String) -> Result<ImportPreview> {
        Ok(self.engine.import_preview(&ticket)?.into())
    }
    /// Network. Makes and activates an account with the chosen wallets as pockets.
    pub fn finish_import(&self, ticket: String, wallet_ids: Vec<String>) -> Result<Account> {
        Ok(self.engine.finish_import(&ticket, &wallet_ids)?.into())
    }
    /// Network. Gives an account whose session expired the credentials of a ready ticket.
    pub fn renew_session(&self, account_id: String, ticket: String) -> Result<()> {
        Ok(self.engine.renew_session(&account_id, &ticket)?)
    }
    /// Network. Makes and activates an NWC account.
    pub fn connect_nwc(&self, link: String) -> Result<Account> {
        Ok(self.engine.connect_nwc(Secret::new(link))?.into())
    }
    /// Network.
    pub fn renew_nwc(&self, account_id: String, link: String) -> Result<()> {
        Ok(self.engine.renew_nwc(&account_id, Secret::new(link))?)
    }

    /// The active account as last seen, without the network. `None` when no account is connected.
    pub fn snapshot(&self) -> Result<Option<Snapshot>> {
        Ok(self.engine.snapshot()?.map(Into::into))
    }
    /// Network. Balances, new transactions and unresolved payments of the active account. Returns the money that came
    /// in since something last looked.
    pub fn refresh(&self) -> Result<Vec<Income>> {
        Ok(self.engine.refresh_for_news()?.into_iter().map(Into::into).collect())
    }
    /// Network. Refreshes every account and returns the money that came in since something last looked.
    pub fn look_for_income(&self) -> Result<Vec<Income>> {
        Ok(self.engine.look_for_income()?.into_iter().map(Into::into).collect())
    }
    /// Adds a line to the journal of the background search for income. Must not hold a credential or an amount.
    pub fn note(&self, what: String) {
        self.engine.note(&what)
    }
    pub fn history(&self, filter: HistoryFilter) -> Result<History> {
        Ok(self.engine.history(&filter.into())?.into())
    }

    /// Network on LNbits.
    pub fn check_address_name(&self, name: String) -> Result<AddressCheck> {
        Ok(self.engine.check_address_name(&name)?.into())
    }
    /// Network on LNbits.
    pub fn create_pocket(&self, draft: PocketDraft) -> Result<Pocket> {
        let pocket = self.engine.create_pocket(draft.into())?;
        self.with_domain(pocket)
    }
    /// Network when the name or address changes.
    pub fn update_pocket(&self, pocket_id: String, draft: PocketDraft) -> Result<Pocket> {
        let pocket = self.engine.update_pocket(&pocket_id, draft.into())?;
        self.with_domain(pocket)
    }
    /// Network on LNbits. The pocket's money moves to loose first; if that fails nothing is deleted.
    pub fn delete_pocket(&self, pocket_id: String) -> Result<()> {
        Ok(self.engine.delete_pocket(&pocket_id)?)
    }
    /// Network on LNbits. Either end may be `loose_id()`.
    pub fn move_sats(&self, from: String, to: String, amount: i64) -> Result<()> {
        match self.engine.move_sats(&from, &to, amount)? {
            engine::PayOutcome::Failed { reason } => Err(AsaneeError::Service { reason }),
            // An unresolved move is in the snapshot's `checking`. An error here would invite a second one.
            engine::PayOutcome::Paid { .. } | engine::PayOutcome::Checking => Ok(()),
        }
    }

    /// What the QR of a pocket's Lightning address holds; `None` when it has no address.
    pub fn address_qr_text(&self, pocket_id: String) -> Result<Option<String>> {
        Ok(self.engine.address_qr_text(&pocket_id)?)
    }
    /// Network.
    pub fn make_invoice(&self, pocket_id: String, amount: i64) -> Result<Invoice> {
        Ok(self.engine.make_invoice(&pocket_id, amount)?.into())
    }
    /// Network. Credits the pocket once when it is.
    pub fn invoice_paid(&self, payment_hash: String) -> Result<bool> {
        Ok(self.engine.invoice_paid(&payment_hash)?)
    }

    /// Network for a Lightning address or an LNURL.
    pub fn read_payee(&self, text: String) -> Result<Payee> {
        Ok(self.engine.read_payee(&text)?.into())
    }
    /// Without the network.
    pub fn quote(&self, ticket: String, amount: i64, pocket_id: String) -> Result<Quote> {
        Ok(self.engine.quote(&ticket, Msat::from_sats(amount), &pocket_id)?.into())
    }
    /// Network. An error means nothing was sent.
    pub fn pay(&self, ticket: String, amount: i64, pocket_id: String) -> Result<Payment> {
        Ok(self.engine.pay(&ticket, Msat::from_sats(amount), &pocket_id)?.into())
    }
    /// Network. Looks up a payment that was `Checking`; never sends anything.
    pub fn recheck(&self, tx_id: String) -> Result<PayOutcome> {
        let id = tx_id.parse().map_err(|_| AsaneeError::Unsupported { reason: "no such payment".into() })?;
        Ok(self.engine.recheck(id)?.into())
    }

    /// Network, cached for 30 seconds. Baht per bitcoin.
    pub fn btc_thb(&self) -> Result<f64> {
        Ok(self.engine.btc_thb()?)
    }
    pub fn prefs(&self) -> Result<Prefs> {
        Ok(self.engine.prefs()?.into())
    }
    pub fn set_prefs(&self, prefs: Prefs) -> Result<()> {
        Ok(self.engine.set_prefs(prefs.into())?)
    }
}

impl Asanee {
    fn with_domain(&self, pocket: store::Pocket) -> Result<Pocket> {
        let domain = self.engine.snapshot()?.and_then(|s| s.account.address_domain);
        Ok(crate::map::pocket(pocket, domain.as_deref()))
    }
}

#[uniffi::export]
pub fn qr(text: String) -> Option<Qr> {
    let code = qrcode::QrCode::new(text.as_bytes()).ok()?;
    let dark = code.to_colors().iter().map(|c| *c == qrcode::Color::Dark).collect();
    Some(Qr { size: code.width() as u32, dark })
}
