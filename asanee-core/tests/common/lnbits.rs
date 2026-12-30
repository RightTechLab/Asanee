//! An LNbits that behaves like the 1.7.0 server that was probed, behind mockito.

use std::sync::{Arc, Mutex};
use std::time::Duration;

use base64::prelude::{BASE64_URL_SAFE_NO_PAD, Engine as _};
use mockito::{Matcher, Server, ServerGuard};
use serde_json::{Value, json};

use super::{Says, hash_of, invoice, msat_of, now};

pub const USER: &str = "somchai";
pub const PASSWORD: &str = "hunter2-very-secret";
pub const SESSION: &str = "session-token-secret";
pub const COOKIE: &str = "challenge-cookie-secret";

/// A JWT, as LNbits makes them.
pub fn api_token(id: &str) -> String {
    let part = |json: Value| BASE64_URL_SAFE_NO_PAD.encode(json.to_string());
    format!("{}.{}.signature-secret", part(json!({"alg": "HS256", "typ": "JWT"})), part(json!({"sub": USER, "api_token_id": id})))
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum OnPay {
    Settle { fee_msat: i64 },
    /// LNbits answers that the payment failed.
    Refuse,
    /// LNbits gets the request, and the answer comes too late.
    LoseAnswer { then: &'static str },
    /// The request is lost before LNbits sees it.
    LoseRequest,
    /// A proxy in front answers instead.
    BadGateway,
    /// LNbits answers in time that it is still trying.
    Pending,
    /// LNbits sends the payment and then trips over a bad value.
    BadValue { after_sending: bool },
}

#[derive(Clone)]
pub struct Wallet {
    pub id: String,
    pub name: String,
    pub key: String,
    pub created: String,
    pub funded: i64,
}

#[derive(Clone, Debug)]
pub struct Row {
    pub wallet: String,
    pub hash: String,
    pub amount: i64,
    pub fee: i64,
    pub status: &'static str,
    pub bolt11: String,
    pub memo: String,
    pub at: i64,
}

pub struct State {
    pub wallets: Vec<Wallet>,
    pub rows: Vec<Row>,
    /// `(id, wallet, name)`.
    pub links: Vec<(String, String, String)>,
    pub on_pay: OnPay,
    pub two_factor: bool,
    pub enrolled: bool,
    /// Tokens the server accepts.
    pub tokens: Vec<String>,
    pub can_mint: bool,
    pub addresses_enabled: bool,
    /// Moves between wallets of this server are refused.
    pub refuse_moves: bool,
    pub acl: Option<Value>,
    pub log: Vec<String>,
    /// Every wallet key that was sent here.
    pub keys_seen: Vec<String>,
    /// Each wallet reports this instead.
    pub claims: Option<i64>,
    pub slow_list: Duration,
    /// Requests, by how they start, that are done but whose answer gets lost.
    pub lose: Vec<&'static str>,
    /// Requests, by how they start, that never arrive.
    pub cut: Vec<&'static str>,
    next: u32,
    reply: (usize, Value),
}

impl State {
    pub fn balance(&self, wallet: &str) -> i64 {
        let funded = self.wallets.iter().find(|w| w.id == wallet).map_or(0, |w| w.funded);
        // LNbits counts a pending payment, with its fee reserve, as spent.
        let counts = |r: &&Row| r.wallet == wallet && (r.status == "success" || (r.status == "pending" && r.amount < 0));
        funded + self.rows.iter().filter(counts).map(|r| r.amount - r.fee.abs()).sum::<i64>()
    }

    pub fn sent(&self, bolt11: &str) -> usize {
        self.log.iter().filter(|l| l.contains("\"out\":true") && l.contains(bolt11)).count()
    }

    fn wallet_json(&self, w: &Wallet) -> Value {
        json!({"id": w.id, "user": "user-id-secret", "adminkey": w.key, "inkey": "inkey", "name": w.name, "wallet_type": "lightning",
            "deleted": false, "created_at": w.created, "balance_msat": self.claims.unwrap_or(self.balance(&w.id))})
    }

    fn row_json(r: &Row) -> Value {
        json!({"checking_id": r.hash, "payment_hash": r.hash, "wallet_id": r.wallet, "amount": r.amount, "fee": r.fee, "bolt11": r.bolt11,
            "status": r.status, "memo": r.memo, "time": utc(r.at)})
    }

    pub fn add_wallet(&mut self, name: &str, sats: i64) -> String {
        self.next += 1;
        let n = self.next;
        let id = format!("wallet{n}");
        let created = format!("2026-01-{n:02}T00:00:00+00:00");
        self.wallets.push(Wallet { id: id.clone(), name: name.into(), key: format!("adminkey-{n}-secret"), created, funded: sats * 1_000 });
        id
    }

    fn answer(&mut self, method: &str, path: &str, headers: impl Fn(&str) -> String, body: Value) -> (usize, Value) {
        let hit = |list: &[&str]| list.iter().any(|start| format!("{method} {path}").starts_with(start));
        if hit(&self.cut) {
            return (502, Value::Null);
        }
        let lost = hit(&self.lose);
        let answer = self.handle(method, path, headers, body);
        if lost { (502, Value::Null) } else { answer }
    }

    fn handle(&mut self, method: &str, path: &str, headers: impl Fn(&str) -> String, body: Value) -> (usize, Value) {
        self.log.push(format!("{method} {path} {body}"));
        let (route, query) = path.split_once('?').unwrap_or((path, ""));
        let bearer = headers("authorization").trim_start_matches("Bearer ").to_string();
        let account = self.tokens.contains(&bearer);
        let key = headers("x-api-key");
        let wallet = self.wallets.iter().find(|w| w.key == key).cloned();
        self.keys_seen.push(key);
        if route == "/api/v1/wallets" {
            std::thread::sleep(self.slow_list);
        }
        let denied = (401, json!({"detail": "Not allowed."}));
        let parts: Vec<&str> = route.trim_start_matches('/').split('/').collect();
        match (method, parts.as_slice()) {
            ("GET", ["api", "v1", "health"]) => (200, json!({"server_time": now(), "up_time": "00:00:01"})),
            ("POST", ["api", "v1", "auth"]) => {
                if body["username"] != USER || body["password"] != PASSWORD {
                    return (401, json!({"detail": "Invalid credentials."}));
                }
                match (self.two_factor, self.enrolled) {
                    (true, enrolled) => (200, json!({"two_factor_required": true, "enrollment_required": !enrolled})),
                    _ => (200, json!({"access_token": SESSION, "token_type": "bearer"})),
                }
            }
            ("POST", ["api", "v1", "auth", "2fa", "verify"]) => {
                if !headers("cookie").contains(COOKIE) {
                    return (401, json!({"detail": "Login challenge expired."}));
                }
                if body["code"] != "123456" { (401, json!({"detail": "Invalid code."})) } else { (200, json!({"access_token": SESSION, "token_type": "bearer"})) }
            }
            (_, ["api", "v1", "auth", "acl", ..]) if bearer != SESSION || !account => (403, json!({"detail": "Forbidden."})),
            ("GET", ["api", "v1", "auth", "acl"]) => (200, json!({"id": "u", "access_control_list": self.acl.iter().collect::<Vec<_>>()})),
            ("PUT", ["api", "v1", "auth", "acl"]) => {
                if !self.can_mint || body["password"] != PASSWORD {
                    return denied;
                }
                let mut acl = body.clone();
                acl.as_object_mut().unwrap().remove("password");
                if acl["id"] == "" {
                    acl["id"] = json!("acl1");
                    acl["token_id_list"] = json!([]);
                    let paths = ["/api/v1/auth", "/api/v1/wallet", "/api/v1/wallets", "/api/v1/payments"];
                    acl["endpoints"] = paths.iter().map(|p| json!({"path": p, "name": p, "read": false, "write": false})).collect();
                }
                self.acl = Some(acl);
                (200, json!({"id": "u", "access_control_list": [self.acl]}))
            }
            ("POST", ["api", "v1", "auth", "acl", "token"]) => {
                self.next += 1;
                let id = format!("token{}", self.next);
                let token = api_token(&id);
                self.tokens.push(token.clone());
                let tokens = &mut self.acl.as_mut().unwrap()["token_id_list"];
                tokens.as_array_mut().unwrap().push(json!({"id": id, "name": body["token_name"]}));
                (200, json!({"id": id, "api_token": token}))
            }
            ("DELETE", ["api", "v1", "auth", "acl", "token"]) => {
                if body["password"] != PASSWORD || body["acl_id"] != "acl1" {
                    return denied;
                }
                let gone = body["id"].as_str().unwrap();
                self.tokens.retain(|t| *t != api_token(gone));
                self.acl.as_mut().unwrap()["token_id_list"].as_array_mut().unwrap().retain(|t| t["id"] != gone);
                (200, Value::Null)
            }
            ("PUT", ["api", "v1", "extension", "lnurlp", "enable"]) if bearer == SESSION => {
                self.addresses_enabled = true;
                (200, json!({"success": true}))
            }
            ("GET", ["api", "v1", "wallets"]) if account => (200, self.wallets.iter().map(|w| self.wallet_json(w)).collect()),
            ("POST", ["api", "v1", "wallet"]) if account => {
                let id = self.add_wallet(body["name"].as_str().unwrap(), 0);
                (200, self.wallet_json(self.wallets.iter().find(|w| w.id == id).unwrap()))
            }
            ("DELETE", ["api", "v1", "wallet", id]) if account => {
                self.wallets.retain(|w| w.id != *id);
                (200, Value::Null)
            }
            ("GET", [".well-known", "lnurlp", name]) => {
                if !self.links.iter().any(|(_, _, n)| n == name) {
                    return (200, json!({"status": "ERROR", "reason": "Lightning address not found."}));
                }
                let callback = format!("http://{}/cb/{name}", headers("host"));
                (200, json!({"tag": "payRequest", "callback": callback, "minSendable": 1_000, "maxSendable": 1_000_000_000, "metadata": metadata(name)}))
            }
            ("GET", ["cb", name]) => {
                let wallet = self.links.iter().find(|(_, _, n)| n == name).unwrap().1.clone();
                let amount: i64 = query.trim_start_matches("amount=").parse().unwrap();
                let bolt11 = invoice(Some(amount as u64), Says::Metadata(&metadata(name)), 600);
                self.rows.push(Row { wallet, hash: hash_of(&bolt11), amount, fee: 0, status: "pending", bolt11: bolt11.clone(), memo: name.to_string(), at: now() });
                (200, json!({"pr": bolt11}))
            }
            _ => match wallet {
                Some(w) => self.with_key(method, &parts, query, body, w),
                None => denied,
            },
        }
    }

    fn with_key(&mut self, method: &str, parts: &[&str], query: &str, body: Value, w: Wallet) -> (usize, Value) {
        match (method, parts) {
            ("GET", ["api", "v1", "wallet"]) => (200, json!({"id": w.id, "name": w.name, "balance": self.balance(&w.id)})),
            ("PATCH", ["api", "v1", "wallet"]) => {
                self.wallets.iter_mut().find(|x| x.id == w.id).unwrap().name = body["name"].as_str().unwrap().into();
                (200, Value::Null)
            }
            (_, ["lnurlp", ..]) if !self.addresses_enabled => (403, json!({"detail": "Extension not enabled."})),
            ("GET", ["lnurlp", "api", "v1", "links"]) => {
                let own = self.links.iter().filter(|(_, wallet, _)| *wallet == w.id);
                (200, own.map(|(id, wallet, name)| json!({"id": id, "wallet": wallet, "username": name})).collect())
            }
            ("POST", ["lnurlp", "api", "v1", "links"]) => {
                let name = body["username"].as_str().unwrap().to_string();
                if self.links.iter().any(|(_, _, n)| *n == name) {
                    return (409, json!({"detail": "Username already taken."}));
                }
                self.next += 1;
                self.links.push((format!("link{}", self.next), w.id, name));
                (201, json!({}))
            }
            ("DELETE", ["lnurlp", "api", "v1", "links", id]) => {
                self.links.retain(|(l, _, _)| l != id);
                (200, json!({"success": true}))
            }
            ("POST", ["api", "v1", "payments"]) if body["out"] == false => {
                let msat = body["amount"].as_i64().unwrap() * 1_000;
                let bolt11 = invoice(Some(msat as u64), Says::Text(""), body["expiry"].as_u64().unwrap_or(3_600));
                self.rows.push(Row { wallet: w.id, hash: hash_of(&bolt11), amount: msat, fee: 0, status: "pending", bolt11, memo: String::new(), at: now() });
                (201, Self::row_json(self.rows.last().unwrap()))
            }
            ("POST", ["api", "v1", "payments"]) => self.pay(&w, body),
            ("GET", ["api", "v1", "payments", hash]) => match self.rows.iter().find(|r| r.wallet == w.id && r.hash == *hash) {
                Some(r) => (200, json!({"paid": r.status == "success", "status": r.status, "details": Self::row_json(r)})),
                None => (404, json!({"detail": "Payment does not exist."})),
            },
            ("GET", ["api", "v1", "payments"]) => {
                let arg = |name: &str| query.split('&').find_map(|q| q.strip_prefix(&format!("{name}="))).map(str::to_string);
                let number = |name: &str, default| arg(name).map_or(default, |v| v.parse().unwrap());
                let mut own: Vec<&Row> = self.rows.iter().filter(|r| r.wallet == w.id && arg("payment_hash").is_none_or(|h| h == r.hash)).collect();
                own.sort_by_key(|r| -r.at);
                (200, own.into_iter().skip(number("offset", 0)).take(number("limit", 10)).map(Self::row_json).collect())
            }
            _ => (404, json!({"detail": "Not Found"})),
        }
    }

    fn pay(&mut self, w: &Wallet, body: Value) -> (usize, Value) {
        let bolt11 = body["bolt11"].as_str().unwrap().to_string();
        let hash = hash_of(&bolt11);
        let failed = |why: &str| (520, json!({"detail": why, "status": "failed"}));
        let internal = self.rows.iter().position(|r| r.hash == hash && r.amount > 0);
        if self.rows.iter().any(|r| r.hash == hash && r.amount < 0 && r.status == "success") {
            return (520, json!({"detail": "Payment already paid.", "status": "success"}));
        }
        let msat = msat_of(&bolt11).unwrap_or_else(|| body["amount"].as_i64().unwrap() * 1_000);
        let (status, fee) = match self.on_pay {
            OnPay::BadGateway => return (502, Value::Null),
            OnPay::LoseRequest => {
                std::thread::sleep(Duration::from_millis(350));
                return (200, Value::Null);
            }
            OnPay::Refuse => return failed("Payment failed: no route"),
            _ if internal.is_some() && self.refuse_moves => return failed("Insufficient balance: fee reserve"),
            OnPay::Settle { .. } if internal.is_some() => ("success", 0),
            OnPay::Settle { fee_msat } => ("success", fee_msat),
            OnPay::BadValue { after_sending: false } => return (400, json!({"detail": "Bad value."})),
            OnPay::Pending | OnPay::BadValue { .. } => ("pending", 2_000),
            OnPay::LoseAnswer { then } => (then, 2_000),
        };
        if self.balance(&w.id) < msat + fee {
            return failed("Insufficient balance.");
        }
        if let Some(i) = internal.filter(|_| status == "success") {
            self.rows[i].status = "success";
        }
        self.rows.push(Row { wallet: w.id.clone(), hash, amount: -msat, fee: -fee, status, bolt11, memo: "paid".into(), at: now() });
        let answer = Self::row_json(self.rows.last().unwrap());
        if let OnPay::BadValue { .. } = self.on_pay {
            return (400, json!({"detail": "Bad value."}));
        }
        if let OnPay::LoseAnswer { .. } = self.on_pay {
            std::thread::sleep(Duration::from_millis(350));
        }
        (201, answer)
    }
}

fn metadata(name: &str) -> String {
    json!([["text/plain", name]]).to_string()
}

fn utc(at: i64) -> String {
    let (days, rest) = (at.div_euclid(86_400), at.rem_euclid(86_400));
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = yoe + era * 400 + i64::from(m <= 2);
    format!("{y:04}-{m:02}-{:02}T{:02}:{:02}:{:02}.000001+00:00", doy - (153 * mp + 2) / 5 + 1, rest / 3600, rest % 3600 / 60, rest % 60)
}

pub struct FakeLnbits {
    pub http: ServerGuard,
    state: Arc<Mutex<State>>,
}

impl FakeLnbits {
    /// Three wallets. The oldest, `wallet1`, is listed last.
    pub fn new() -> FakeLnbits {
        let mut state = State {
            wallets: vec![],
            rows: vec![],
            links: vec![],
            on_pay: OnPay::Settle { fee_msat: 1_000 },
            two_factor: true,
            enrolled: true,
            tokens: vec![SESSION.into()],
            can_mint: true,
            addresses_enabled: true,
            refuse_moves: false,
            acl: None,
            log: vec![],
            keys_seen: vec![],
            claims: None,
            slow_list: Duration::ZERO,
            lose: vec![],
            cut: vec![],
            next: 0,
            reply: (200, Value::Null),
        };
        for (name, sats) in [("Main", 10_000), ("Trip", 5_000), ("Home", 2_000)] {
            state.add_wallet(name, sats);
        }
        state.wallets.rotate_left(1);
        let state = Arc::new(Mutex::new(state));
        let mut http = Server::new();
        // mockito answers one request at a time, so the reply made for the status fits the body.
        let (status, body) = (state.clone(), state.clone());
        for method in ["GET", "POST", "PUT", "PATCH", "DELETE"] {
            let (status, body) = (status.clone(), body.clone());
            http.mock(method, Matcher::Any)
                .with_header("set-cookie", &format!("two_factor_challenge={COOKIE}; HttpOnly; Max-Age=300; Path=/"))
                .with_status_code_from_request(move |r| {
                    let header = |name: &str| r.header(name).first().map_or(String::new(), |v| v.to_str().unwrap().to_string());
                    let sent = serde_json::from_slice(r.body().unwrap()).unwrap_or(Value::Null);
                    let mut state = status.lock().unwrap();
                    state.reply = state.answer(r.method(), r.path_and_query(), header, sent);
                    state.reply.0
                })
                .with_body_from_request(move |_| body.lock().unwrap().reply.1.to_string().into_bytes())
                .create();
        }
        FakeLnbits { http, state }
    }

    pub fn url(&self) -> String {
        self.http.url()
    }

    pub fn with<T>(&self, change: impl FnOnce(&mut State) -> T) -> T {
        change(&mut self.state.lock().unwrap())
    }
}
