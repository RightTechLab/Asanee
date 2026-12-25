use std::str::FromStr;

use bitcoin::hashes::{Hash, sha256};
use lightning_invoice::{Bolt11Invoice, Bolt11InvoiceDescriptionRef, Currency};

use crate::money::Msat;

/// A signed mainnet invoice.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Bolt11 {
    pub text: String,
    /// Hex.
    pub payment_hash: String,
    /// `None`: the payer chooses.
    pub amount: Option<Msat>,
    pub description: String,
    description_hash: Option<sha256::Hash>,
    /// Unix seconds.
    pub expires_at: i64,
}

impl Bolt11 {
    pub fn parse(text: &str) -> Option<Bolt11> {
        let text = text.trim().to_lowercase();
        let invoice = Bolt11Invoice::from_str(&text).ok().filter(|i| i.currency() == Currency::Bitcoin)?;
        let amount = match invoice.amount_milli_satoshis() {
            Some(msat) => Some(Msat(i64::try_from(msat).ok()?)).filter(|a| *a > Msat::ZERO),
            None => None,
        };
        let (description, description_hash) = match invoice.description() {
            Bolt11InvoiceDescriptionRef::Direct(d) => (d.to_string(), None),
            Bolt11InvoiceDescriptionRef::Hash(h) => (String::new(), Some(h.0)),
        };
        Some(Bolt11 {
            payment_hash: invoice.payment_hash().to_string(),
            amount,
            description,
            description_hash,
            expires_at: invoice.expires_at().map_or(i64::MAX, |d| d.as_secs() as i64),
            text,
        })
    }

    /// Whether this is the invoice an LNURL service owes for `amount` under `metadata`. LUD-06 asks
    /// only for the amount. LNbits writes the metadata out as a plain description on some funding
    /// sources, so a hash is checked only when there is one.
    pub fn answers(&self, amount: Msat, metadata: &str) -> bool {
        self.amount == Some(amount) && self.description_hash.is_none_or(|h| h == sha256::Hash::hash(metadata.as_bytes()))
    }
}
