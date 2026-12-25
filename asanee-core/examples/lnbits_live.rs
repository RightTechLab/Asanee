//! Runs the LNbits side of the app against a real server. Pays nothing and prints no secret.
//!
//!     cargo run -p asanee-core --example lnbits_live -- <credentials.json> <https://server>
//!
//! The credentials file holds `username`, `password` and `setup.secret`, the TOTP secret. Everything
//! it makes is deleted again, also after an error or a panic, but not after Ctrl-C.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

use asanee_core::engine::{AddressCheck, Engine, Options, PocketDraft};
use asanee_core::http::{Deadlines, Http};
use asanee_core::lnbits::{Lnbits, LoggedIn, server_url};
use asanee_core::lnurl::{PayParams, address_url};
use asanee_core::money::Msat;
use asanee_core::secret::{Secret, SecretStore};
use bitcoin::hashes::{Hash, HashEngine, Hmac, HmacEngine, sha1};
use serde_json::{Value, json};

type AnyError = Box<dyn std::error::Error>;

#[derive(Default)]
struct Memory(Mutex<HashMap<String, Secret>>);

impl SecretStore for Memory {
    fn put(&self, key: &str, value: &Secret) {
        self.0.lock().unwrap().insert(key.into(), value.clone());
    }
    fn get(&self, key: &str) -> Option<Secret> {
        self.0.lock().unwrap().get(key).cloned()
    }
    fn remove(&self, key: &str) {
        self.0.lock().unwrap().remove(key);
    }
}

/// Deletes what this run made, with the login's full token.
struct Cleanup<'a> {
    api: &'a Lnbits<'a>,
    session: &'a Secret,
    password: &'a Secret,
    before: Vec<String>,
    had_acl: bool,
    db: std::path::PathBuf,
}

impl Cleanup<'_> {
    fn acl(&self) -> Option<Value> {
        acl(self.api, self.session).ok().flatten()
    }
}

impl Drop for Cleanup<'_> {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.db);
        match self.api.wallets(self.session) {
            Ok(wallets) => {
                for w in wallets.iter().filter(|w| !self.before.contains(&w.id) && w.name.starts_with("asanee-live")) {
                    for (_, name) in self.api.addresses(&w.key).unwrap_or_default() {
                        println!("cleanup: delete address {name}: {:?}", self.api.delete_address(&w.key, &name));
                    }
                    println!("cleanup: delete {}: {:?}", w.name, self.api.delete_wallet(self.session, &w.id));
                }
            }
            Err(e) => println!("cleanup FAILED to list the wallets: {e}. Look for wallets named asanee-live on the server."),
        }
        if self.had_acl {
            println!("cleanup: the account already had an \"Asanee\" access list, so one more token stays in it");
        } else if let Some(acl) = self.acl() {
            let bearer = format!("Bearer {}", self.session.expose());
            let body = json!({"id": acl["id"], "password": self.password.expose()});
            let url = self.api.base.join("/api/v1/auth/acl").expect("a fixed path");
            let deleted = self.api.http.send("DELETE", &url, &[("Authorization", &bearer)], Some(&body), self.api.http.deadlines.request);
            println!("cleanup: delete the access list and its token: {:?}", deleted.map(|r| r.status));
        }
    }
}

fn acl(api: &Lnbits, session: &Secret) -> Result<Option<Value>, AnyError> {
    let bearer = format!("Bearer {}", session.expose());
    let url = api.base.join("/api/v1/auth/acl")?;
    let reply = api.http.send("GET", &url, &[("Authorization", &bearer)], None, api.http.deadlines.request).map_err(asanee_core::Error::from)?;
    if reply.status != 200 {
        return Err(format!("reading the access lists answered HTTP {}", reply.status).into());
    }
    Ok(reply.json["access_control_list"].as_array().and_then(|l| l.iter().find(|a| a["name"] == "Asanee")).cloned())
}

/// RFC 6238 with SHA-1, 6 digits and 30 seconds.
fn totp(secret: &str, unix: u64) -> Option<String> {
    let (mut key, mut bits, mut count) = (Vec::new(), 0u32, 0);
    for c in secret.trim_end_matches('=').bytes() {
        let value = match c.to_ascii_uppercase() {
            c @ b'A'..=b'Z' => c - b'A',
            c @ b'2'..=b'7' => c - b'2' + 26,
            _ => return None,
        };
        bits = (bits << 5) | u32::from(value);
        count += 5;
        if count >= 8 {
            count -= 8;
            key.push((bits >> count) as u8);
        }
    }
    let mut engine = HmacEngine::<sha1::Hash>::new(&key);
    engine.input(&(unix / 30).to_be_bytes());
    let mac = Hmac::<sha1::Hash>::from_engine(engine).to_byte_array();
    let at = usize::from(mac[19] & 15);
    let number = u32::from_be_bytes([mac[at] & 0x7f, mac[at + 1], mac[at + 2], mac[at + 3]]);
    Some(format!("{:06}", number % 1_000_000))
}

fn main() -> Result<(), AnyError> {
    let mut args = std::env::args().skip(1);
    let (Some(file), Some(server)) = (args.next(), args.next()) else {
        return Err("usage: lnbits_live <credentials.json> <https://server>".into());
    };
    let credentials: Value = serde_json::from_str(&std::fs::read_to_string(file)?).map_err(|_| "the credentials file is not JSON")?;
    let field = |pointer: &str| credentials.pointer(pointer).and_then(Value::as_str).ok_or(format!("the credentials file has no {pointer}"));
    let password = Secret::new(field("/password")?);
    let unix = SystemTime::now().duration_since(UNIX_EPOCH)?;

    let http = Http::new(Deadlines::default());
    let api = Lnbits { http: &http, base: server_url(&server).ok_or("not a server address")? };
    api.check()?;
    let session = match api.login(field("/username")?, &password)? {
        LoggedIn::Token(token) => token,
        LoggedIn::NeedsCode(mut challenge) => {
            let code = totp(field("/setup/secret")?, unix.as_secs()).ok_or("the TOTP secret is not base32")?;
            api.verify_code(&mut challenge, &code)?
        }
    };
    println!("login: ok");

    let db = std::env::temp_dir().join(format!("asanee-live-{}", unix.as_nanos()));
    let before = api.wallets(&session)?.into_iter().map(|w| w.id).collect::<Vec<_>>();
    let had_acl = acl(&api, &session)?.is_some();
    std::fs::create_dir(&db)?;
    let _cleanup = Cleanup { api: &api, session: &session, password: &password, before, had_acl, db: db.clone() };

    let limited = api.mint_token(&session, &password)?;
    println!("limited token: minted");
    api.enable_addresses(&session)?;

    let path = db.join("asanee.db");
    let app = Engine::open(path.to_str().ok_or("odd temp path")?, Arc::new(Memory::default()), Options::default())?;
    let ticket = app.use_token(&server, limited)?;
    println!("wallets on the account: {}", 1 + app.import_preview(&ticket)?.others.len());
    let account = app.finish_import(&ticket, &[])?;
    let domain = account.address_domain.ok_or("the server gives no Lightning addresses")?;

    let suffix = format!("{:06x}", unix.as_micros() & 0xff_ffff);
    let draft = |name: &str, address: &str| PocketDraft {
        name: format!("asanee-live {name}"),
        goal: 0,
        icon: "bag".into(),
        color: 0,
        address_name: Some(format!("{address}{suffix}")),
    };
    let expect = |what: &str, ok: bool| {
        if !ok {
            return Err(format!("{what}: NOT as expected"));
        }
        println!("{what}: ok");
        Ok(())
    };

    expect("a free name is free", app.check_address_name(&format!("live-a{suffix}"))? == AddressCheck::Free)?;
    let (a, b) = (app.create_pocket(draft("A", "live-a"))?, app.create_pocket(draft("B", "live-b"))?);
    println!("two pockets with addresses, made with the limited token: ok");
    expect("its name is taken now", app.check_address_name(&format!("live-a{suffix}"))? == AddressCheck::Taken)?;
    expect("a taken name is refused", app.update_pocket(&b.id, draft("B", "live-a")) == Err(asanee_core::Error::AddressTaken))?;

    for (pocket, name) in [(&a, "live-a"), (&b, "live-b")] {
        let url = address_url(&format!("{name}{suffix}@{domain}")).ok_or("not an address")?;
        let invoice = PayParams::fetch(&http, &url)?.invoice(&http, Msat::from_sats(21))?;
        expect(&format!("an invoice through {name}"), invoice.amount == Some(Msat::from_sats(21)))?;
        let own = app.make_invoice(&pocket.id, 22)?;
        expect("the pocket's own invoice is unpaid", !app.invoice_paid(&own.payment_hash)?)?;
    }

    let renamed = app.update_pocket(&a.id, draft("A2", "live-c"))?;
    expect("rename and new address", renamed.address_name == Some(format!("live-c{suffix}")))?;
    expect("the old name is free again", app.check_address_name(&format!("live-a{suffix}"))? == AddressCheck::Free)?;
    let s = app.refresh()?;
    expect("refresh", s.pockets.len() == 2 && !s.account.session_expired && s.pockets[0].name == "asanee-live A2")?;

    app.delete_pocket(&a.id)?;
    app.delete_pocket(&b.id)?;
    println!("both pockets deleted with the limited token: ok");
    expect("nothing left in the app", app.refresh()?.pockets.is_empty())?;
    Ok(())
}
