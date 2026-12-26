//! Reading what was scanned, and paying it at most once.

use url::Url;

use super::Engine;
use crate::http::authority;
use crate::invoice::Bolt11;
use crate::lnurl::{self, PayParams, address_url};
use crate::money::{MAX_SATS, Msat};
use crate::remote::Sent;
use crate::store::{Backend, NewPayment, TxState};
use crate::text::plain;
use crate::{Error, Result, random_id};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PayeeKind {
    Invoice,
    Address,
    Lnurl,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Payee {
    pub ticket: String,
    pub kind: PayeeKind,
    pub name: String,
    pub note: Option<String>,
    pub fixed_amount: Option<Msat>,
    pub min: Msat,
    pub max: Msat,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Quote {
    pub amount: Msat,
    pub max_fee: Msat,
    /// Zero when the pocket covers the amount and the fee.
    pub short_by: Msat,
    pub left_after: Msat,
    pub twin_checking: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum PayOutcome {
    Paid { fee: Msat },
    Failed { reason: String },
    Checking,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Payment {
    pub tx_id: i64,
    pub outcome: PayOutcome,
}

#[derive(Clone)]
enum Target {
    Invoice(Bolt11),
    Lnurl(PayParams),
}

/// A payee that was read. An LNURL gives a new invoice each time, so the invoice's hash does not
/// stop a double tap; `spent` does.
#[derive(Clone)]
pub(super) struct Ticket {
    target: Target,
    name: String,
    /// The same for every payment to this payee.
    payee: String,
    spent: bool,
}

impl Target {
    /// The amount that will be paid when the user typed `typed`.
    fn amount(&self, typed: Msat) -> Result<Msat> {
        let (min, max) = self.range();
        match self {
            Target::Invoice(Bolt11 { amount: Some(fixed), .. }) => Ok(*fixed),
            _ if typed < min || typed > max => Err(Error::OutOfRange { min: min.sats_up(), max: max.sats() }),
            _ => Ok(typed),
        }
    }

    fn range(&self) -> (Msat, Msat) {
        match self {
            Target::Invoice(Bolt11 { amount: Some(fixed), .. }) => (*fixed, *fixed),
            Target::Invoice(_) => (Msat::from_sats(1), Msat::from_sats(MAX_SATS)),
            Target::Lnurl(p) => (p.min.max(Msat::from_sats(1)), p.max),
        }
    }
}

/// What to set aside for routing: 1%, and at least what the service itself demands. LNbits asks for
/// 2 sats by default, Alby Hub for 10.
fn max_fee(backend: Backend, amount: Msat) -> Msat {
    let least = match backend {
        Backend::Lnbits => 2,
        Backend::Nwc => 10,
    };
    Msat::from_sats(Msat(amount.0 / 100).sats_up().max(least))
}

/// The payable part of what was scanned: `lightning:` links, BIP-21 and web links that carry one.
fn payable(text: &str) -> String {
    let text = text.trim();
    let carried = Url::parse(text).ok().and_then(|u| u.query_pairs().find(|(k, _)| k.eq_ignore_ascii_case("lightning")).map(|(_, v)| v.into_owned()));
    let text = carried.as_deref().unwrap_or(text);
    let scheme = text.get(..10).filter(|s| s.eq_ignore_ascii_case("lightning:"));
    text[scheme.map_or(0, str::len)..].trim_start_matches('/').to_string()
}

impl Engine {
    pub fn read_payee(&self, text: &str) -> Result<Payee> {
        let text = payable(text);
        let (kind, name, note, payee, target) = if let Some(invoice) = Bolt11::parse(&text) {
            if invoice.expires_at <= self.now() {
                return Err(Error::InvoiceExpired);
            }
            let name = match plain(&invoice.description) {
                empty if empty.is_empty() => format!("{}…{}", &invoice.text[..10], &invoice.text[invoice.text.len() - 6..]),
                description => description,
            };
            (PayeeKind::Invoice, name, None, invoice.payment_hash.clone(), Target::Invoice(invoice))
        } else {
            let address = text.to_lowercase();
            let (kind, name, url) = match address_url(&address) {
                // The host that will be asked, not the text: lookalike letters show as `xn--`.
                Some(url) => (PayeeKind::Address, format!("{}@{}", address.split('@').next().unwrap_or_default(), authority(&url)), url),
                None => {
                    let url = lnurl::decode(&text).ok_or(Error::NotPayable)?;
                    (PayeeKind::Lnurl, url.host_str().unwrap_or_default().to_string(), url)
                }
            };
            let params = PayParams::fetch(&self.http, &url)?;
            (kind, name, params.note(), url.to_string(), Target::Lnurl(params))
        };
        let (min, max) = target.range();
        let fixed_amount = (min == max && matches!(target, Target::Invoice(_))).then_some(min);
        let ticket = random_id();
        self.payees.lock().unwrap().insert(ticket.clone(), Ticket { target, name: name.clone(), payee, spent: false });
        Ok(Payee { ticket, kind, name, note, fixed_amount, min, max })
    }

    pub fn quote(&self, ticket: &str, amount: Msat, place: &str) -> Result<Quote> {
        let ticket = self.payees.lock().unwrap().get(ticket).cloned().ok_or(Error::NotPayable)?;
        let amount = ticket.target.amount(amount)?;
        let account = self.active()?;
        let max_fee = max_fee(account.backend, amount);
        let store = self.store();
        let left = store.available(&account.id, place)? - amount - max_fee;
        Ok(Quote {
            amount,
            max_fee,
            short_by: (Msat::ZERO - left).max(Msat::ZERO),
            left_after: left.max(Msat::ZERO),
            twin_checking: store.has_twin(&account.id, &ticket.payee, amount)?,
        })
    }

    /// An error means nothing was sent.
    pub fn pay(&self, ticket: &str, amount: Msat, place: &str) -> Result<Payment> {
        let claimed = {
            let mut payees = self.payees.lock().unwrap();
            let t = payees.get_mut(ticket).ok_or(Error::NotPayable)?;
            if std::mem::replace(&mut t.spent, true) {
                return Err(Error::AlreadyPaid);
            }
            t.clone()
        };
        let result = self.pay_target(&claimed, amount, place);
        if matches!(&result, Err(_) | Ok(Payment { outcome: PayOutcome::Failed { .. }, .. }))
            && let Some(t) = self.payees.lock().unwrap().get_mut(ticket)
        {
            t.spent = false;
        }
        result
    }

    fn pay_target(&self, ticket: &Ticket, typed: Msat, place: &str) -> Result<Payment> {
        let account = self.active()?;
        let amount = ticket.target.amount(typed)?;
        let max_fee = max_fee(account.backend, amount);
        let short = amount + max_fee - self.store().available(&account.id, place)?;
        if short > Msat::ZERO {
            return Err(Error::Insufficient { short_by: short.sats_up() });
        }
        let invoice = match &ticket.target {
            Target::Invoice(invoice) => invoice.clone(),
            Target::Lnurl(params) => params.invoice(&self.http, amount)?,
        };
        if invoice.expires_at <= self.now() {
            return Err(Error::InvoiceExpired);
        }
        if self.store().invoice(&invoice.payment_hash)?.is_some_and(|(a, i)| a == account.id && i.pocket == place) {
            return Err(Error::NotPayable);
        }
        self.send(
            &account.id,
            &invoice,
            &NewPayment {
                payment_hash: &invoice.payment_hash,
                from: place,
                to: None,
                title: &ticket.name,
                payee: &ticket.payee,
                amount,
                max_fee,
                expires_at: invoice.expires_at,
            },
        )
    }

    /// Reserves, sends, and records what is known. The only place that sends a payment.
    pub(super) fn send(&self, account: &str, invoice: &Bolt11, payment: &NewPayment) -> Result<Payment> {
        let account = self.store().account(account)?;
        let opened = self.remote(&account);
        let mut remote = self.noting_expiry(&account, opened)?;
        let tx_id = self.store().reserve(&account.id, payment, self.now())?;
        let sent = remote.pay(payment.from, &invoice.text, invoice.amount.is_none().then_some(payment.amount));
        let mut store = self.store();
        // From here a database error must not read as "nothing was sent". The row stays reserved
        // and turns into `Checking` when the app opens again.
        let outcome = match sent {
            Ok(Sent::Settled { fee }) => {
                let _ = store.settle(tx_id, fee);
                PayOutcome::Paid { fee }
            }
            Ok(Sent::Failed { reason }) => {
                let _ = store.fail(tx_id);
                PayOutcome::Failed { reason }
            }
            Ok(Sent::Unknown) => {
                let _ = store.keep_checking(tx_id);
                PayOutcome::Checking
            }
            Err(e) => {
                store.fail(tx_id)?;
                return Err(e);
            }
        };
        Ok(Payment { tx_id, outcome })
    }

    /// Asks what became of a payment. Never sends.
    pub fn recheck(&self, tx_id: i64) -> Result<PayOutcome> {
        let tx = self.store().tx(tx_id)?;
        if tx.state == TxState::Checking {
            let account = self.store().account(&tx.account)?;
            self.sync(&account)?;
        }
        let tx = self.store().tx(tx_id)?;
        Ok(match tx.state {
            TxState::Settled => PayOutcome::Paid { fee: tx.fee },
            TxState::Failed => PayOutcome::Failed { reason: String::new() },
            TxState::Reserved | TxState::Checking => PayOutcome::Checking,
        })
    }
}
