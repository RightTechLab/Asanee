//! The LNbits HTTP API, as version 1.7.0 answers.

use std::time::{Duration, Instant};

use base64::prelude::{BASE64_URL_SAFE_NO_PAD, Engine as _};
use serde_json::{Value, json};
use url::Url;

use crate::calendar::parse_utc;
use crate::http::{Http, Reply, authority};
use crate::invoice::Bolt11;
use crate::money::Msat;
use crate::remote::{Lookup, RemoteTx, Sent};
use crate::secret::Secret;
use crate::text::plain;
use crate::{Error, Result};

const CHALLENGE: &str = "two_factor_challenge";
const CHALLENGE_TTL: Duration = Duration::from_secs(300);
const TOKEN_MINUTES: u32 = 60 * 24 * 365;
const ACL_NAME: &str = "Asanee";
const ADDRESS_MAX_SATS: i64 = 10_000_000;
pub const PAGE: usize = 100;

/// `Account` creates and deletes wallets; `Wallet` holds the admin key of one wallet.
#[derive(Clone, Copy)]
pub enum Auth<'a> {
    Nobody,
    Account(&'a Secret),
    Wallet(&'a Secret),
}

pub enum LoggedIn {
    Token(Secret),
    NeedsCode(Challenge),
}

/// The cookie that ties the 6-digit code to the password that came before it.
pub struct Challenge {
    cookie: Secret,
    expires: Instant,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RemoteWallet {
    pub id: String,
    pub name: String,
    pub key: Secret,
    pub balance: Msat,
    created_at: String,
}

pub struct Lnbits<'a> {
    pub http: &'a Http,
    pub base: Url,
}

/// What the user typed as `https://host`. A bare host gets HTTPS, and so does `http://`.
pub fn server_url(typed: &str) -> Option<Url> {
    let typed = typed.trim();
    let rest = typed.split_once("://").map_or(typed, |(_, rest)| rest);
    let local = Url::parse(&format!("http://{rest}")).ok().filter(|u| typed.starts_with("http://") && crate::http::is_secure(u, "https"));
    let url = local.or_else(|| Url::parse(&format!("https://{rest}")).ok())?;
    url.host_str()?;
    // Drops the path of a pasted wallet page, and any user name before the host.
    Url::parse(&url.origin().ascii_serialization()).ok()
}

impl Lnbits<'_> {
    fn unreachable(&self) -> Error {
        Error::Unreachable(authority(&self.base))
    }

    fn url(&self, path: &str) -> Url {
        self.base.join(path).expect("paths are fixed or checked")
    }

    fn send(&self, auth: Auth, method: &str, path: &str, body: Option<Value>, deadline: Duration) -> std::result::Result<Reply, crate::http::HttpError> {
        let bearer;
        let header = match auth {
            Auth::Nobody => None,
            Auth::Account(token) => {
                bearer = format!("Bearer {}", token.expose());
                Some(("Authorization", bearer.as_str()))
            }
            Auth::Wallet(key) => Some(("X-Api-Key", key.expose())),
        };
        self.http.send(method, &self.url(path), header.as_slice(), body.as_ref(), deadline)
    }

    fn call(&self, auth: Auth, method: &str, path: &str, body: Option<Value>) -> Result<Value> {
        let reply = self.send(auth, method, path, body, self.http.deadlines.request)?;
        match (reply.status, auth) {
            (200..300, _) => Ok(reply.json),
            (401, _) | (403, Auth::Account(_)) => Err(Error::SessionExpired),
            _ => Err(reason(&reply.json).map_or_else(|| self.unreachable(), Error::Service)),
        }
    }

    pub fn check(&self) -> Result<()> {
        let health = self.call(Auth::Nobody, "GET", "/api/v1/health", None).map_err(|_| self.unreachable())?;
        if health.get("server_time").is_none() {
            return Err(self.unreachable());
        }
        Ok(())
    }

    pub fn login(&self, username: &str, password: &Secret) -> Result<LoggedIn> {
        let body = json!({"username": username, "password": password.expose()});
        let reply = self.send(Auth::Nobody, "POST", "/api/v1/auth", Some(body), self.http.deadlines.request)?;
        match reply.status {
            200..300 => {}
            400 | 401 | 403 | 422 => return Err(Error::WrongPassword),
            _ => return Err(reason(&reply.json).map_or_else(|| self.unreachable(), Error::Service)),
        }
        if let Some(token) = access_token(&reply.json) {
            return Ok(LoggedIn::Token(token));
        }
        if reply.json["enrollment_required"] == true {
            return Err(Error::TwoFactorNotSetUp);
        }
        let cookie = challenge_cookie(&reply).ok_or_else(|| self.unreachable())?;
        Ok(LoggedIn::NeedsCode(Challenge { cookie, expires: Instant::now() + CHALLENGE_TTL }))
    }

    /// `WrongCode` leaves the challenge usable.
    pub fn verify_code(&self, challenge: &mut Challenge, code: &str) -> Result<Secret> {
        if Instant::now() >= challenge.expires {
            return Err(Error::CodeExpired);
        }
        let cookie = format!("{CHALLENGE}={}", challenge.cookie.expose());
        let body = json!({"code": code.trim()});
        let url = self.url("/api/v1/auth/2fa/verify");
        let reply = self.http.send("POST", &url, &[("Cookie", &cookie)], Some(&body), self.http.deadlines.request)?;
        if let Some(renewed) = challenge_cookie(&reply) {
            challenge.cookie = renewed;
        }
        let said = reason(&reply.json);
        match reply.status {
            200..300 => access_token(&reply.json).ok_or_else(|| self.unreachable()),
            // The two cases share a status, so only the wording tells them apart.
            400 | 401 | 403 if said.as_ref().is_some_and(|s| ["expired", "challenge", "log in"].iter().any(|w| s.to_lowercase().contains(w))) => {
                Err(Error::CodeExpired)
            }
            400 | 401 | 403 | 422 => Err(Error::WrongCode),
            _ => Err(said.map_or_else(|| self.unreachable(), Error::Service)),
        }
    }

    /// The account's own Lightning wallets, oldest first.
    pub fn wallets(&self, token: &Secret) -> Result<Vec<RemoteWallet>> {
        let list = self.call(Auth::Account(token), "GET", "/api/v1/wallets", None)?;
        let list = list.as_array().ok_or_else(|| self.unreachable())?;
        // A wallet someone else shared holds their money.
        let own = |w: &&Value| w["deleted"] != true && w["wallet_type"].as_str().is_none_or(|t| t == "lightning");
        let mut wallets: Vec<_> = list.iter().filter(own).filter_map(read_wallet).collect();
        wallets.sort_by(|a, b| a.created_at.cmp(&b.created_at));
        Ok(wallets)
    }

    pub fn create_wallet(&self, token: &Secret, name: &str) -> Result<RemoteWallet> {
        let wallet = self.call(Auth::Account(token), "POST", "/api/v1/wallet", Some(json!({"name": name})))?;
        read_wallet(&wallet).ok_or_else(|| self.unreachable())
    }

    pub fn delete_wallet(&self, token: &Secret, id: &str) -> Result<()> {
        self.call(Auth::Account(token), "DELETE", &format!("/api/v1/wallet/{id}"), None).map(|_| ())
    }

    pub fn rename_wallet(&self, key: &Secret, name: &str) -> Result<()> {
        self.call(Auth::Wallet(key), "PATCH", "/api/v1/wallet", Some(json!({"name": name}))).map(|_| ())
    }

    pub fn balance(&self, key: &Secret) -> Result<Msat> {
        let wallet = self.call(Auth::Wallet(key), "GET", "/api/v1/wallet", None)?;
        wallet["balance"].as_i64().map(Msat::reported).ok_or_else(|| self.unreachable())
    }

    /// A one-year token for the wallets and nothing else of the account. Listing them gives their admin keys, so it can
    /// still spend everything.
    pub fn mint_token(&self, session: &Secret, password: &Secret) -> Result<Secret> {
        let auth = Auth::Account(session);
        let put = |mut acl: Value| {
            acl["password"] = json!(password.expose());
            self.call(auth, "PUT", "/api/v1/auth/acl", Some(acl))
        };
        let mut acl = match own_acl(&self.call(auth, "GET", "/api/v1/auth/acl", None)?) {
            Some(acl) => acl,
            None => own_acl(&put(json!({"id": "", "name": ACL_NAME}))?).ok_or_else(|| self.unreachable())?,
        };
        for endpoint in acl["endpoints"].as_array_mut().into_iter().flatten() {
            let ours = matches!(endpoint["path"].as_str().map(|p| p.trim_end_matches('/')), Some("/api/v1/wallet" | "/api/v1/wallets"));
            if let Some(endpoint) = endpoint.as_object_mut() {
                endpoint.insert("read".into(), json!(ours));
                endpoint.insert("write".into(), json!(ours));
            }
        }
        let id = acl["id"].clone();
        put(acl)?;
        let request = json!({"acl_id": id, "token_name": format!("{ACL_NAME} {}", &crate::random_id()[..6]),
            "password": password.expose(), "expiration_time_minutes": TOKEN_MINUTES});
        let token = self.call(auth, "POST", "/api/v1/auth/acl/token", Some(request))?;
        token["api_token"].as_str().map(Secret::new).ok_or_else(|| self.unreachable())
    }

    /// Cancels those of the tokens that the app made. One the user made and pasted is theirs, and other apps may use it.
    pub fn revoke_tokens(&self, session: &Secret, password: &Secret, ids: &[String]) -> Result<()> {
        let auth = Auth::Account(session);
        let Some(acl) = own_acl(&self.call(auth, "GET", "/api/v1/auth/acl", None)?) else { return Ok(()) };
        let listed = |id: &&String| acl["token_id_list"].as_array().is_some_and(|tokens| tokens.iter().any(|t| t["id"] == **id));
        for id in ids.iter().filter(listed) {
            let request = json!({"id": id, "acl_id": acl["id"], "password": password.expose()});
            self.call(auth, "DELETE", "/api/v1/auth/acl/token", Some(request))?;
        }
        Ok(())
    }

    pub fn enable_addresses(&self, token: &Secret) -> Result<()> {
        self.call(Auth::Account(token), "PUT", "/api/v1/extension/lnurlp/enable", None).map(|_| ())
    }

    /// `(link id, address name)` of every address on this wallet.
    pub fn addresses(&self, key: &Secret) -> Result<Vec<(String, String)>> {
        let links = self.call(Auth::Wallet(key), "GET", "/lnurlp/api/v1/links", None)?;
        let read = |l: &Value| Some((l["id"].as_str()?.to_string(), l["username"].as_str().filter(|u| !u.is_empty())?.to_string()));
        Ok(links.as_array().ok_or_else(|| self.unreachable())?.iter().filter_map(read).collect())
    }

    pub fn create_address(&self, key: &Secret, wallet: &str, name: &str) -> Result<()> {
        // Payers see the description, so it must not be the pocket's private name.
        let body = json!({"description": name, "wallet": wallet, "min": 1, "max": ADDRESS_MAX_SATS, "username": name, "disposable": false});
        let reply = self.send(Auth::Wallet(key), "POST", "/lnurlp/api/v1/links", Some(body), self.http.deadlines.request)?;
        match reply.status {
            200..300 => Ok(()),
            401 => Err(Error::SessionExpired),
            409 => Err(Error::AddressTaken),
            _ => Err(reason(&reply.json).map_or_else(|| self.unreachable(), Error::Service)),
        }
    }

    pub fn delete_address(&self, key: &Secret, name: &str) -> Result<()> {
        for (id, _) in self.addresses(key)?.iter().filter(|(_, n)| n == name) {
            self.call(Auth::Wallet(key), "DELETE", &format!("/lnurlp/api/v1/links/{id}"), None)?;
        }
        Ok(())
    }

    /// `None` when the answer says neither.
    pub fn address_taken(&self, name: &str) -> Result<Option<bool>> {
        let reply = self.http.get_public(&self.url(&format!("/.well-known/lnurlp/{name}")))?;
        let not_found = reply.json["reason"].as_str().is_some_and(|r| r.to_lowercase().contains("not found"));
        Ok(match reply.json["tag"].as_str() {
            Some("payRequest") => Some(true),
            _ if not_found => Some(false),
            _ => None,
        })
    }

    pub fn make_invoice(&self, key: &Secret, sats: i64, expiry: Option<u32>) -> Result<Bolt11> {
        let body = json!({"out": false, "amount": sats, "unit": "sat", "memo": "", "expiry": expiry});
        let made = self.call(Auth::Wallet(key), "POST", "/api/v1/payments", Some(body))?;
        let text = ["bolt11", "payment_request"].iter().find_map(|k| made[k].as_str());
        text.and_then(Bolt11::parse).filter(|i| i.amount == Some(Msat::from_sats(sats))).ok_or_else(|| self.unreachable())
    }

    /// An error means the server never saw the payment.
    pub fn pay(&self, key: &Secret, bolt11: &str, amount: Option<Msat>) -> Result<Sent> {
        let mut body = json!({"out": true, "bolt11": bolt11});
        if let Some(amount) = amount {
            body["amount"] = json!(amount.sats());
        }
        let reply = match self.send(Auth::Wallet(key), "POST", "/api/v1/payments", Some(body), self.http.deadlines.pay) {
            Ok(reply) => reply,
            Err(e @ crate::http::HttpError::NotSent { .. }) => return Err(e.into()),
            Err(_) => return Ok(Sent::Unknown),
        };
        let status = reply.json["status"].as_str().unwrap_or_default();
        Ok(match (reply.status, reason(&reply.json)) {
            (200..300, _) if status == "success" => Sent::Settled { fee: abs(&reply.json["fee"]) },
            (200..300, _) if status == "failed" => Sent::Failed { reason: String::new() },
            (520, Some(reason)) if status == "failed" => Sent::Failed { reason },
            // LNbits turns any bad value into a 400, even one it met after it sent the payment.
            (400, Some(reason)) if status.is_empty() => self.after_refusal(key, bolt11, reason),
            // Refused before LNbits looks at the invoice. A proxy's error page has no `detail`.
            (400 | 401 | 403 | 404 | 422, Some(reason)) if status.is_empty() || status == "failed" => Sent::Failed { reason },
            _ => Sent::Unknown,
        })
    }

    fn after_refusal(&self, key: &Secret, bolt11: &str, reason: String) -> Sent {
        let Some(invoice) = Bolt11::parse(bolt11) else { return Sent::Unknown };
        match self.lookup(key, &invoice.payment_hash) {
            Ok(Lookup::Settled { fee }) => Sent::Settled { fee },
            Ok(Lookup::Failed | Lookup::Missing) => Sent::Failed { reason },
            Ok(Lookup::Pending { .. }) | Err(_) => Sent::Unknown,
        }
    }

    /// What became of an outgoing payment.
    pub fn lookup(&self, key: &Secret, payment_hash: &str) -> Result<Lookup> {
        let Some(single) = self.payment(key, payment_hash)? else { return Ok(Lookup::Missing) };
        let outgoing = |d: &Value| d["amount"].as_i64().is_some_and(|a| a < 0);
        let mut details = single["details"].clone();
        if !outgoing(&details) {
            // The wallet also received under this hash: the single answer may be about that half.
            let list = self.call(Auth::Wallet(key), "GET", &format!("/api/v1/payments?payment_hash={payment_hash}"), None)?;
            let ours = |d: &&Value| outgoing(d) && d["payment_hash"] == payment_hash;
            let Some(found) = list.as_array().and_then(|l| l.iter().find(ours)) else { return Ok(Lookup::Missing) };
            details = found.clone();
        } else if single["paid"] == true {
            return Ok(Lookup::Settled { fee: abs(&details["fee"]) });
        }
        Ok(match details["status"].as_str() {
            Some("success") => Lookup::Settled { fee: abs(&details["fee"]) },
            Some("failed") => Lookup::Failed,
            _ => Lookup::Pending { held: abs(&details["amount"]) + abs(&details["fee"]) },
        })
    }

    /// Whether an invoice of this wallet was paid.
    pub fn received(&self, key: &Secret, payment_hash: &str) -> Result<bool> {
        Ok(self.payment(key, payment_hash)?.is_some_and(|p| p["paid"] == true))
    }

    fn payment(&self, key: &Secret, payment_hash: &str) -> Result<Option<Value>> {
        let reply = self.send(Auth::Wallet(key), "GET", &format!("/api/v1/payments/{payment_hash}"), None, self.http.deadlines.request)?;
        match reply.status {
            200..300 if reply.json.is_object() => Ok(Some(reply.json)),
            404 if reason(&reply.json).is_some() => Ok(None),
            401 => Err(Error::SessionExpired),
            _ => Err(self.unreachable()),
        }
    }

    /// One page of `place`'s settled payments, newest first, and whether there may be another page.
    pub fn payments(&self, key: &Secret, place: &str, page: usize) -> Result<(Vec<RemoteTx>, bool)> {
        let path = format!("/api/v1/payments?limit={PAGE}&offset={}&sortby=time&direction=desc", page * PAGE);
        let list = self.call(Auth::Wallet(key), "GET", &path, None)?;
        let list = list.as_array().ok_or_else(|| self.unreachable())?;
        let read = |p: &Value| {
            let amount = p["amount"].as_i64()?;
            let time = &p["time"];
            Some(RemoteTx {
                place: place.to_string(),
                payment_hash: p["payment_hash"].as_str()?.to_string(),
                incoming: amount > 0,
                amount: Msat::reported(amount.saturating_abs()),
                fee: if amount > 0 { Msat::ZERO } else { abs(&p["fee"]) },
                at: time.as_i64().or_else(|| parse_utc(time.as_str()?))?,
                title: plain(p["memo"].as_str().unwrap_or_default()),
            })
        };
        Ok((list.iter().filter(|p| p["status"] == "success").filter_map(read).collect(), list.len() == PAGE))
    }
}

fn own_acl(lists: &Value) -> Option<Value> {
    lists["access_control_list"].as_array()?.iter().find(|a| a["name"] == ACL_NAME).cloned()
}

/// What LNbits lists an access token by, which gives no access itself. The token of a login has none.
pub fn token_id(token: &Secret) -> Option<String> {
    let claims = BASE64_URL_SAFE_NO_PAD.decode(token.expose().split('.').nth(1)?).ok()?;
    let claims: Value = serde_json::from_slice(&claims).ok()?;
    claims["api_token_id"].as_str().filter(|id| !id.is_empty()).map(str::to_string)
}

fn read_wallet(w: &Value) -> Option<RemoteWallet> {
    // The id goes into URLs.
    let id = w["id"].as_str().filter(|id| !id.is_empty() && id.chars().all(|c| c.is_ascii_alphanumeric() || c == '-'))?;
    Some(RemoteWallet {
        id: id.to_string(),
        name: plain(w["name"].as_str()?),
        key: Secret::new(w["adminkey"].as_str()?),
        balance: Msat::reported(w["balance_msat"].as_i64()?),
        created_at: w["created_at"].as_str().unwrap_or_default().to_string(),
    })
}

fn access_token(body: &Value) -> Option<Secret> {
    body["access_token"].as_str().filter(|t| !t.is_empty()).map(Secret::new)
}

fn challenge_cookie(reply: &Reply) -> Option<Secret> {
    let value = |c: &String| Some(c.split(';').next()?.split_once('=').filter(|(n, v)| n.trim() == CHALLENGE && !v.is_empty())?.1.to_string());
    reply.cookies.iter().find_map(value).map(Secret::new)
}

/// The server's own words. A validation error is a list that quotes the input back, which may be the
/// password, so only its message is taken.
fn reason(body: &Value) -> Option<String> {
    let detail = &body["detail"];
    let text = detail.as_str().or_else(|| detail[0]["msg"].as_str()).or_else(|| body["reason"].as_str())?;
    Some(plain(text))
}

fn abs(v: &Value) -> Msat {
    Msat::reported(v.as_i64().unwrap_or(0).saturating_abs())
}
