//! LNURL-pay: LUD-01, LUD-06, LUD-16 and LUD-17.

use bitcoin::bech32::{self, Bech32, Hrp};
use serde_json::Value;
use url::Url;

use crate::http::{Http, authority, is_secure};
use crate::invoice::Bolt11;
use crate::money::Msat;
use crate::text::plain;
use crate::{Error, Result};

/// What a Lightning address or an LNURL accepts.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PayParams {
    callback: Url,
    pub min: Msat,
    pub max: Msat,
    metadata: String,
}

/// `name@domain` as the URL that answers for it.
pub fn address_url(address: &str) -> Option<Url> {
    let (name, domain) = address.split_once('@')?;
    // LUD-16 also allows a `+tag`.
    if !name.split('+').all(valid_name) || domain.is_empty() || domain.contains(|c: char| "/@?#\\%".contains(c) || c.is_whitespace() || c.is_control()) {
        return None;
    }
    let path = format!("{domain}/.well-known/lnurlp/{name}");
    // Only this machine may answer without TLS, and only that can have a plain-text address.
    let local = Url::parse(&format!("http://{path}")).ok().filter(|u| is_secure(u, "https"));
    local.or_else(|| Url::parse(&format!("https://{path}")).ok().filter(|u| u.domain().is_some_and(|d| d.contains('.'))))
}

/// The characters LNbits allows in an address name.
pub fn valid_name(name: &str) -> bool {
    !name.is_empty() && name.chars().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || "-_.".contains(c))
}

/// Uppercase, which makes a smaller QR.
pub fn encode(url: &Url) -> String {
    bech32::encode_upper::<Bech32>(Hrp::parse_unchecked("lnurl"), url.as_str().as_bytes()).unwrap_or_default()
}

/// An `lnurl1...` or `lnurlp://...` as the URL inside it.
pub fn decode(text: &str) -> Option<Url> {
    let url = match text.split_once("://") {
        Some((scheme, rest)) if scheme.eq_ignore_ascii_case("lnurlp") => {
            let local = Url::parse(&format!("http://{rest}")).ok().filter(|u| is_secure(u, "https"));
            local.or_else(|| Url::parse(&format!("https://{rest}")).ok())?
        }
        _ => {
            let (hrp, bytes) = bech32::decode(text).ok()?;
            (hrp.to_lowercase() == "lnurl").then_some(())?;
            Url::parse(&String::from_utf8(bytes).ok()?).ok()?
        }
    };
    is_secure(&url, "https").then_some(url)
}

impl PayParams {
    pub fn fetch(http: &Http, url: &Url) -> Result<PayParams> {
        let body = answer(http, url)?;
        let msat = |key: &str| body[key].as_i64().map(Msat);
        if body["tag"] != "payRequest" {
            return Err(Error::NotPayable);
        }
        let callback = body["callback"].as_str().and_then(|c| Url::parse(c).ok()).filter(|c| is_secure(c, "https"));
        match (callback, msat("minSendable"), msat("maxSendable"), body["metadata"].as_str()) {
            (Some(callback), Some(min), Some(max), Some(metadata)) if min <= max => {
                Ok(PayParams { callback, min, max, metadata: metadata.to_string() })
            }
            _ => Err(Error::NotPayable),
        }
    }

    pub fn note(&self) -> Option<String> {
        let entries: Vec<(String, Value)> = serde_json::from_str(&self.metadata).ok()?;
        entries.into_iter().find(|(kind, _)| kind == "text/plain").and_then(|(_, text)| text.as_str().map(plain)).filter(|note| !note.is_empty())
    }

    /// An invoice for exactly `amount`.
    pub fn invoice(&self, http: &Http, amount: Msat) -> Result<Bolt11> {
        let mut url = self.callback.clone();
        url.query_pairs_mut().append_pair("amount", &amount.0.to_string());
        let body = answer(http, &url)?;
        body["pr"].as_str().and_then(Bolt11::parse).filter(|i| i.answers(amount, &self.metadata)).ok_or(Error::NotPayable)
    }
}

/// LNURL services say `{"status":"ERROR","reason":"..."}` with HTTP 200.
fn answer(http: &Http, url: &Url) -> Result<Value> {
    let reply = http.get_public(url)?;
    if reply.json["status"].as_str().is_some_and(|s| s.eq_ignore_ascii_case("ERROR")) {
        return Err(Error::Payee(plain(reply.json["reason"].as_str().unwrap_or_default())));
    }
    match reply.status {
        200..300 => Ok(reply.json),
        404 => Err(Error::NotPayable),
        _ => Err(Error::Unreachable(authority(url))),
    }
}
