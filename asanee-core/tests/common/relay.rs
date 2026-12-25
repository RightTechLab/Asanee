//! A relay and an NWC wallet in one, on a loopback socket.

use std::net::TcpListener;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use nostr::event::{Event, EventBuilder, FinalizeEvent, Kind, Tag};
use nostr::key::Keys;
use nostr::nips::nip47::Nip47Ciphers;
use serde_json::{Value, json};
use tungstenite::Message;

use super::{Says, hash_of, invoice, msat_of, now};

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum OnPay {
    Settle { fee_msat: i64 },
    Refuse { code: &'static str },
    /// The wallet says `PAYMENT_FAILED` about a payment that it lists as `then`.
    FailButList { then: &'static str },
    /// The wallet gets the request and never answers.
    Silence { then: &'static str },
    /// The wallet never sees the request.
    Lost,
    /// The socket closes after the request.
    Hangup,
}

/// How the wallet's answers are broken, to see that the client does not believe them.
#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Forge {
    No,
    Author,
    Signature,
    OtherRequest,
}

#[derive(Clone, Debug)]
pub struct Row {
    pub outgoing: bool,
    pub hash: String,
    pub amount: i64,
    pub fee: i64,
    pub state: &'static str,
    pub invoice: String,
    pub at: i64,
}

pub struct State {
    pub wallet: Keys,
    pub client: Keys,
    /// The `encryption` tag. `None` leaves the tag out; an unannounced wallet has no info event.
    pub encryption: Option<&'static str>,
    pub announced: bool,
    pub balance: i64,
    pub rows: Vec<Row>,
    pub on_pay: OnPay,
    pub forge: Forge,
    pub revoked: bool,
    pub lists: bool,
    /// Lookups find only what came in.
    pub hides_outgoing: bool,
    /// Answers with a list where an object belongs.
    pub garbles: bool,
    pub methods: Vec<String>,
    pub paid: Vec<String>,
    pub request_tags: Vec<Vec<String>>,
}

impl State {
    pub fn receive(&mut self, hash: &str) {
        let row = self.rows.iter_mut().find(|r| r.hash == hash).unwrap();
        row.state = "settled";
        self.balance += row.amount;
    }

    fn row_json(r: &Row) -> Value {
        json!({"type": if r.outgoing { "outgoing" } else { "incoming" }, "state": r.state, "invoice": r.invoice, "description": "", "payment_hash": r.hash,
            "amount": r.amount, "fees_paid": r.fee, "created_at": r.at, "settled_at": (r.state == "settled").then_some(r.at)})
    }

    fn handle(&mut self, method: &str, p: &Value) -> Option<Result<Value, &'static str>> {
        self.methods.push(method.into());
        if self.revoked {
            return Some(Err("UNAUTHORIZED"));
        }
        Some(match method {
            "get_info" => Ok(json!({"alias": "My Hub", "methods": ["pay_invoice"]})),
            "get_balance" => Ok(json!({"balance": self.balance})),
            "make_invoice" => {
                let msat = p["amount"].as_i64().unwrap();
                let bolt11 = invoice(Some(msat as u64), Says::Text(""), 3_600);
                self.rows.push(Row { outgoing: false, hash: hash_of(&bolt11), amount: msat, fee: 0, state: "pending", invoice: bolt11, at: now() });
                Ok(Self::row_json(self.rows.last().unwrap()))
            }
            "lookup_invoice" => self.rows.iter().rev().find(|r| p["payment_hash"] == r.hash.as_str() && !(r.outgoing && self.hides_outgoing)).map(Self::row_json).ok_or("NOT_FOUND"),
            "list_transactions" if !self.lists => Err("NOT_IMPLEMENTED"),
            "list_transactions" => {
                let (offset, limit) = (p["offset"].as_u64().unwrap() as usize, p["limit"].as_u64().unwrap() as usize);
                let settled = self.rows.iter().rev().filter(|r| r.state == "settled");
                Ok(json!({"transactions": settled.skip(offset).take(limit).map(Self::row_json).collect::<Vec<_>>()}))
            }
            "pay_invoice" => {
                let bolt11 = p["invoice"].as_str().unwrap().to_string();
                let amount = msat_of(&bolt11).unwrap_or_else(|| p["amount"].as_i64().unwrap());
                let mut row = Row { outgoing: true, hash: hash_of(&bolt11), amount, fee: 0, state: "settled", invoice: bolt11.clone(), at: now() };
                match self.on_pay {
                    OnPay::Lost => return None,
                    OnPay::Refuse { code } => return Some(Err(code)),
                    OnPay::Silence { then } | OnPay::FailButList { then } => row.state = then,
                    OnPay::Settle { fee_msat } => row.fee = fee_msat,
                    OnPay::Hangup => {}
                }
                self.paid.push(bolt11);
                if row.state != "failed" {
                    self.balance -= row.amount + row.fee;
                }
                let fee = row.fee;
                self.rows.push(row);
                if matches!(self.on_pay, OnPay::FailButList { .. }) {
                    return Some(Err("PAYMENT_FAILED"));
                }
                if !matches!(self.on_pay, OnPay::Settle { .. }) {
                    return None;
                }
                Ok(json!({"preimage": "00", "fees_paid": fee}))
            }
            _ => Err("NOT_IMPLEMENTED"),
        })
    }
}

pub struct FakeWallet {
    port: u16,
    state: Arc<Mutex<State>>,
}

impl FakeWallet {
    pub fn new(balance_sats: i64) -> FakeWallet {
        let state = Arc::new(Mutex::new(State {
            wallet: Keys::generate(),
            client: Keys::generate(),
            encryption: Some("nip44_v2 nip04"),
            announced: true,
            balance: balance_sats * 1_000,
            rows: vec![],
            on_pay: OnPay::Settle { fee_msat: 1_000 },
            forge: Forge::No,
            revoked: false,
            lists: true,
            hides_outgoing: false,
            garbles: false,
            methods: vec![],
            paid: vec![],
            request_tags: vec![],
        }));
        let port = serve(state.clone());
        FakeWallet { port, state }
    }

    pub fn with<T>(&self, change: impl FnOnce(&mut State) -> T) -> T {
        change(&mut self.state.lock().unwrap())
    }

    pub fn relay(&self) -> String {
        format!("ws://127.0.0.1:{}", self.port)
    }

    pub fn link(&self) -> String {
        self.link_via(&[&self.relay()])
    }

    pub fn link_via(&self, relays: &[&str]) -> String {
        let relays: String = relays.iter().map(|r| format!("&relay={r}")).collect();
        self.with(|s| format!("nostr+walletconnect://{}?secret={}{relays}", s.wallet.public_key().to_hex(), s.client.secret_key().to_secret_hex()))
    }
}

fn serve(state: Arc<Mutex<State>>) -> u16 {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    std::thread::spawn(move || {
        for stream in listener.incoming() {
            let state = state.clone();
            std::thread::spawn(move || {
                let Ok(mut ws) = tungstenite::accept(stream.unwrap()) else { return };
                let mut subscription = String::new();
                while let Ok(message) = ws.read() {
                    let Message::Text(text) = message else { continue };
                    let message: Value = serde_json::from_str(&text).unwrap();
                    let mut say = |m: Value| ws.send(Message::text(m.to_string())).is_ok();
                    if message[0] == "REQ" {
                        subscription = message[1].as_str().unwrap().to_string();
                        if message[2]["kinds"][0] == 13194 {
                            if let Some(info) = info_event(&state.lock().unwrap()) {
                                say(json!(["EVENT", subscription, info]));
                            }
                            say(json!(["EOSE", subscription]));
                        }
                    } else if message[0] == "EVENT" {
                        say(json!(["OK", message[1]["id"], true, ""]));
                        match answer(&mut state.lock().unwrap(), &message[1]) {
                            Some(events) => events.into_iter().for_each(|e| _ = say(json!(["EVENT", subscription, e]))),
                            None => return,
                        }
                    }
                }
            });
        }
    });
    port
}

fn info_event(state: &State) -> Option<Value> {
    let mut info = EventBuilder::new(Kind::WalletConnectInfo, "pay_invoice get_balance");
    if let Some(ciphers) = state.encryption {
        info = info.tag(Tag::custom("encryption", [ciphers]));
    }
    state.announced.then(|| to_json(&info.finalize(&state.wallet).unwrap()))
}

fn to_json(event: &Event) -> Value {
    serde_json::from_str(&event.as_json()).unwrap()
}

/// `None` hangs up.
fn answer(state: &mut State, request: &Value) -> Option<Vec<Value>> {
    let request = Event::from_json(request.to_string()).unwrap();
    assert!(request.verify().is_ok() && request.pubkey == state.client.public_key());
    state.request_tags = request.tags.iter().map(|t| t.as_slice().to_vec()).collect();
    let says_nip44 = state.request_tags.iter().any(|t| t[0] == "encryption" && t[1] == "nip44_v2");
    let cipher = if says_nip44 { Nip47Ciphers::NIP44V2 } else { Nip47Ciphers::NIP04 };
    assert!(state.encryption.unwrap_or("nip04").contains(&cipher.to_string()), "the client used a cipher that was not offered");
    let wallet = state.wallet.clone();
    let body: Value = serde_json::from_str(&cipher.decrypt(wallet.secret_key(), &request.pubkey, &request.content).unwrap()).unwrap();
    let method = body["method"].as_str().unwrap();
    let reply = match state.handle(method, &body["params"]) {
        None if state.on_pay == OnPay::Hangup => return None,
        None => return Some(vec![]),
        Some(Ok(result)) => json!({"result_type": method, "error": null, "result": result}),
        Some(Err(code)) => json!({"result_type": method, "error": {"code": code, "message": format!("wallet says {code}")}, "result": null}),
    };
    let reply = if state.garbles { json!([reply]) } else { reply };
    let author = if state.forge == Forge::Author { Keys::generate() } else { wallet };
    let about = if state.forge == Forge::OtherRequest { "11".repeat(32) } else { request.id.to_hex() };
    let content = cipher.encrypt(author.secret_key(), &request.pubkey, &reply.to_string()).unwrap();
    let event = EventBuilder::new(Kind::WalletConnectResponse, content).tag(Tag::public_key(request.pubkey)).tag(Tag::custom("e", [about]));
    let mut event = to_json(&event.finalize(&author).unwrap());
    if state.forge == Forge::Signature {
        event["sig"] = json!("22".repeat(64));
    }
    std::thread::sleep(Duration::from_millis(1));
    Some(vec![event])
}
