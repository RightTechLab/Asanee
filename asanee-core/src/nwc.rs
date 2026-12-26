//! Nostr Wallet Connect (NIP-47) as a client: one websocket per operation, encrypted requests, and
//! only answers the wallet signed for that very request.

use std::io::{self, ErrorKind, Read, Write};
use std::net::{TcpStream, ToSocketAddrs};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use nostr::event::{Event, EventBuilder, FinalizeEvent, Kind, Tag};
use nostr::key::{Keys, PublicKey};
use nostr::nips::nip47::{Nip47Ciphers, NostrWalletConnectUri};
use nostr::types::Timestamp;
use serde_json::{Value, json};
use tungstenite::protocol::WebSocketConfig;
use tungstenite::stream::{MaybeTlsStream, NoDelay};
use tungstenite::{Message, WebSocket};
use url::Url;

use crate::http::{Deadlines, authority, is_secure};
use crate::invoice::Bolt11;
use crate::money::Msat;
use crate::remote::{Lookup, RemoteTx, Sent};
use crate::secret::Secret;
use crate::text::plain;
use crate::{Error, Result};

/// Relays cap the size of an event, so pages are small.
pub const PAGE: usize = 20;
/// How far a phone's clock may be behind before the wallet drops a payment as stale.
const CLOCK_SKEW: Duration = Duration::from_secs(60);
/// Bytes. A page of transactions is far smaller.
const MAX_MESSAGE: usize = 1 << 20;

type Socket = WebSocket<MaybeTlsStream<Timed>>;
type Until = Arc<Mutex<Instant>>;

/// A connection whose reads all end at one moment. A timeout for each read would let a relay that sends a byte now and
/// then keep the app waiting forever.
#[derive(Debug)]
struct Timed {
    tcp: TcpStream,
    until: Until,
}

impl Read for Timed {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let left = self.until.lock().unwrap().saturating_duration_since(Instant::now());
        if left.is_zero() {
            return Err(ErrorKind::TimedOut.into());
        }
        self.tcp.set_read_timeout(Some(left))?;
        self.tcp.read(buf)
    }
}

impl Write for Timed {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        self.tcp.write(buf)
    }

    fn flush(&mut self) -> io::Result<()> {
        self.tcp.flush()
    }
}

impl NoDelay for Timed {
    fn set_nodelay(&mut self, nodelay: bool) -> io::Result<()> {
        TcpStream::set_nodelay(&self.tcp, nodelay)
    }
}

/// A `nostr+walletconnect://` link.
pub struct Link {
    wallet: PublicKey,
    keys: Keys,
    relays: Vec<Url>,
}

impl Link {
    pub fn parse(link: &Secret) -> Result<Link> {
        let uri = NostrWalletConnectUri::parse(link.expose().trim()).map_err(|_| Error::BadConnectionLink)?;
        let relays: Vec<Url> = uri.relays.iter().filter_map(|r| Url::parse(&r.to_string()).ok()).filter(|u| is_secure(u, "wss")).collect();
        if relays.is_empty() {
            return Err(Error::BadConnectionLink);
        }
        Ok(Link { wallet: uri.public_key, keys: Keys::new(uri.secret), relays })
    }

    /// Names this connection. The public half of the link's secret.
    pub fn id(&self) -> String {
        self.keys.public_key().to_hex()
    }

    pub fn host(&self) -> String {
        authority(&self.relays[0])
    }

    /// Connects to the first relay where the wallet has announced itself, or else to the first that
    /// answers.
    pub fn open(&self, deadlines: Deadlines) -> Result<Session> {
        let mut quiet = None;
        for relay in &self.relays {
            let Ok((ws, until)) = connect(relay, deadlines) else { continue };
            // NIP-47: a wallet that does not say how it encrypts uses NIP-04.
            let mut session = Session { ws, until, host: authority(relay), wallet: self.wallet, keys: self.keys.clone(), cipher: Nip47Ciphers::NIP04, deadlines, calls: 0 };
            if let Some(cipher) = session.announced_cipher() {
                session.cipher = cipher;
                return Ok(session);
            }
            quiet.get_or_insert(session);
        }
        quiet.ok_or_else(|| Error::Unreachable(self.host()))
    }
}

pub struct Session {
    ws: Socket,
    until: Until,
    host: String,
    wallet: PublicKey,
    keys: Keys,
    cipher: Nip47Ciphers,
    deadlines: Deadlines,
    calls: u32,
}

/// Why a call has no result.
enum CallError {
    NotSent,
    NoAnswer,
    Refused { code: String, message: String },
}

impl Session {
    fn error(&self, e: CallError) -> Error {
        match e {
            CallError::Refused { code, .. } if code == "UNAUTHORIZED" => Error::SessionExpired,
            CallError::Refused { message, .. } => Error::Service(message),
            CallError::NotSent | CallError::NoAnswer => Error::Unreachable(self.host.clone()),
        }
    }

    fn announced_cipher(&mut self) -> Option<Nip47Ciphers> {
        let until = Instant::now() + self.deadlines.request;
        let filter = json!({"kinds": [13194], "authors": [self.wallet.to_hex()], "limit": 1});
        self.ws.send(Message::text(json!(["REQ", "info", filter]).to_string())).ok()?;
        while let Some(message) = self.next(until) {
            match message[0].as_str() {
                Some("EVENT") => {
                    let Some(info) = self.wallet_event(&message[2], Kind::WalletConnectInfo) else { continue };
                    let offered = info.tags.iter().find(|t| t.kind() == "encryption").and_then(|t| t.content()?.parse::<Nip47Ciphers>().ok());
                    return Some(offered.map_or(Nip47Ciphers::NIP04, |c| c.latest()));
                }
                Some("EOSE" | "CLOSED") if message[1] == "info" => return None,
                _ => {}
            }
        }
        None
    }

    fn call(&mut self, method: &str, params: Value) -> std::result::Result<Value, CallError> {
        let paying = method == "pay_invoice";
        let deadline = if paying { self.deadlines.pay } else { self.deadlines.request };
        let content = json!({"method": method, "params": params}).to_string();
        let content = self.cipher.encrypt(self.keys.secret_key(), &self.wallet, &content).map_err(|_| CallError::NotSent)?;
        let mut request = EventBuilder::new(Kind::WalletConnectRequest, content).tag(Tag::public_key(self.wallet));
        if self.cipher == Nip47Ciphers::NIP44V2 {
            request = request.tag(Tag::custom("encryption", ["nip44_v2"]));
        }
        if paying {
            // Relays may keep the request for a wallet that is offline. It must not pay hours later.
            request = request.tag(Tag::expiration(Timestamp::now() + (deadline + CLOCK_SKEW)));
        }
        let request = request.finalize(&self.keys).map_err(|_| CallError::NotSent)?;
        let id = request.id.to_hex();

        self.calls += 1;
        let answers = json!({"kinds": [23195], "authors": [self.wallet.to_hex()], "#e": [id]});
        let subscribe = json!(["REQ", format!("call{}", self.calls), answers]).to_string();
        self.ws.send(Message::text(subscribe)).map_err(|_| CallError::NotSent)?;
        self.ws.send(Message::text(format!(r#"["EVENT",{}]"#, request.as_json()))).map_err(|_| CallError::NoAnswer)?;

        let until = Instant::now() + deadline;
        while let Some(message) = self.next(until) {
            if message[0] == "OK" && message[1] == id.as_str() && message[2] == false && !paying {
                return Err(CallError::NoAnswer);
            }
            if message[0] != "EVENT" {
                continue;
            }
            let Some(answer) = self.wallet_event(&message[2], Kind::WalletConnectResponse) else { continue };
            if !answer.tags.iter().any(|t| t.kind() == "e" && t.content() == Some(&id)) {
                continue;
            }
            let Ok(text) = self.cipher.decrypt(self.keys.secret_key(), &self.wallet, &answer.content) else { continue };
            let Ok(mut body) = serde_json::from_str::<Value>(&text) else { continue };
            if let Some(code) = body["error"]["code"].as_str() {
                let message = plain(body["error"]["message"].as_str().unwrap_or_default());
                return Err(CallError::Refused { code: code.to_string(), message });
            }
            return Ok(body.get_mut("result").map(Value::take).unwrap_or_default());
        }
        Err(CallError::NoAnswer)
    }

    fn wallet_event(&self, event: &Value, kind: Kind) -> Option<Event> {
        let event = Event::from_json(event.to_string()).ok()?;
        (event.kind == kind && event.pubkey == self.wallet && event.verify().is_ok()).then_some(event)
    }

    /// The relay's next message. `None` at the deadline or when the connection is gone.
    fn next(&mut self, until: Instant) -> Option<Value> {
        loop {
            if Instant::now() >= until {
                return None;
            }
            *self.until.lock().unwrap() = until;
            match self.ws.read() {
                Ok(Message::Text(text)) => {
                    if let Ok(message) = serde_json::from_str(&text) {
                        return Some(message);
                    }
                }
                Ok(_) => {}
                Err(tungstenite::Error::Io(e)) if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {}
                Err(_) => return None,
            }
        }
    }

    /// The wallet's own name for itself, when it has one.
    pub fn alias(&mut self) -> Result<Option<String>> {
        match self.call("get_info", json!({})) {
            Ok(info) => Ok(info["alias"].as_str().map(plain).filter(|a| !a.is_empty())),
            // A link may allow paying and not this.
            Err(CallError::Refused { code, .. }) if code != "UNAUTHORIZED" => Ok(None),
            Err(e) => Err(self.error(e)),
        }
    }

    pub fn balance(&mut self) -> Result<Msat> {
        let result = self.call("get_balance", json!({})).map_err(|e| self.error(e))?;
        result["balance"].as_i64().map(Msat::reported).ok_or_else(|| Error::Unreachable(self.host.clone()))
    }

    pub fn make_invoice(&mut self, amount: Msat) -> Result<Bolt11> {
        let made = self.call("make_invoice", json!({"amount": amount.0})).map_err(|e| self.error(e))?;
        made["invoice"].as_str().and_then(Bolt11::parse).filter(|i| i.amount == Some(amount)).ok_or_else(|| Error::Unreachable(self.host.clone()))
    }

    /// An error means the request never left this device.
    pub fn pay(&mut self, bolt11: &str, amount: Option<Msat>) -> Result<Sent> {
        let mut params = json!({"invoice": bolt11});
        if let Some(amount) = amount {
            params["amount"] = json!(amount.0);
        }
        match self.call("pay_invoice", params) {
            Ok(paid) if paid.is_object() => Ok(Sent::Settled { fee: fees(&paid) }),
            Err(e @ CallError::NotSent) => Err(self.error(e)),
            Err(CallError::Refused { code, message }) if code == "PAYMENT_FAILED" => Ok(self.after_failure(bolt11, message)),
            Err(CallError::Refused { code, message }) if definite_failure(&code) => Ok(Sent::Failed { reason: message }),
            Ok(_) | Err(CallError::Refused { .. } | CallError::NoAnswer) => Ok(Sent::Unknown),
        }
    }

    /// NIP-47 lets `PAYMENT_FAILED` mean a timeout, after which the payment may still go through, so
    /// the wallet is asked once more.
    fn after_failure(&mut self, bolt11: &str, reason: String) -> Sent {
        let Some(invoice) = Bolt11::parse(bolt11) else { return Sent::Unknown };
        match self.lookup(&invoice.payment_hash, Msat::ZERO) {
            Ok(Lookup::Settled { fee }) => Sent::Settled { fee },
            Ok(Lookup::Pending { .. }) | Err(Error::Unreachable(_)) => Sent::Unknown,
            // A wallet that refuses the question, or keeps no failed payments, leaves only its first answer.
            Ok(Lookup::Failed | Lookup::Missing) | Err(_) => Sent::Failed { reason },
        }
    }

    /// What became of an outgoing payment of `amount`.
    pub fn lookup(&mut self, payment_hash: &str, amount: Msat) -> Result<Lookup> {
        let Some(tx) = self.transaction(payment_hash)?.filter(|t| t["type"] == "outgoing") else { return Ok(Lookup::Missing) };
        Ok(match tx["state"].as_str() {
            _ if is_settled(&tx) => Lookup::Settled { fee: fees(&tx) },
            Some("failed") => Lookup::Failed,
            // Channel balances leave out what is in flight.
            _ => Lookup::Pending { held: amount + fees(&tx) },
        })
    }

    /// Whether an invoice of this wallet was paid.
    pub fn received(&mut self, payment_hash: &str) -> Result<bool> {
        Ok(self.transaction(payment_hash)?.is_some_and(|t| t["type"] != "outgoing" && is_settled(&t)))
    }

    fn transaction(&mut self, payment_hash: &str) -> Result<Option<Value>> {
        match self.call("lookup_invoice", json!({"payment_hash": payment_hash})) {
            Ok(tx) if tx["payment_hash"].as_str().is_none_or(|h| h.eq_ignore_ascii_case(payment_hash)) => Ok(Some(tx)),
            Ok(_) => Ok(None),
            Err(CallError::Refused { code, .. }) if code == "NOT_FOUND" => Ok(None),
            Err(e) => Err(self.error(e)),
        }
    }

    /// One page of settled transactions, newest first, and whether there may be another page.
    pub fn transactions(&mut self, place: &str, page: usize) -> Result<(Vec<RemoteTx>, bool)> {
        let result = match self.call("list_transactions", json!({"limit": PAGE, "offset": page * PAGE, "unpaid": false})) {
            // Not every wallet keeps a list. Balances and lookups still work.
            Err(CallError::Refused { code, .. }) if code != "UNAUTHORIZED" => return Ok((vec![], false)),
            other => other.map_err(|e| self.error(e))?,
        };
        let Some(list) = result["transactions"].as_array() else { return Ok((vec![], false)) };
        let read = |t: &Value| {
            Some(RemoteTx {
                place: place.to_string(),
                payment_hash: t["payment_hash"].as_str()?.to_lowercase(),
                incoming: t["type"] == "incoming",
                amount: Msat::reported(t["amount"].as_i64()?.saturating_abs()),
                fee: fees(t),
                at: t["settled_at"].as_i64().or_else(|| t["created_at"].as_i64())?,
                title: plain(t["description"].as_str().unwrap_or_default()),
            })
        };
        Ok((list.iter().filter(|t| is_settled(t)).filter_map(read).collect(), list.len() == PAGE))
    }
}

/// NIP-47 codes that mean the wallet did not try to pay. `INTERNAL`, `OTHER` and unknown codes may come
/// after the payment left.
fn definite_failure(code: &str) -> bool {
    let codes = ["INSUFFICIENT_BALANCE", "QUOTA_EXCEEDED", "RESTRICTED", "UNAUTHORIZED", "RATE_LIMITED", "NOT_IMPLEMENTED", "UNSUPPORTED_ENCRYPTION"];
    codes.contains(&code)
}

fn is_settled(tx: &Value) -> bool {
    match tx["state"].as_str() {
        Some(state) => state == "settled",
        None => tx["settled_at"].as_i64().is_some_and(|t| t > 0),
    }
}

fn fees(tx: &Value) -> Msat {
    Msat::reported(tx["fees_paid"].as_i64().unwrap_or(0).max(0))
}

fn connect(relay: &Url, deadlines: Deadlines) -> std::result::Result<(Socket, Until), Box<dyn std::error::Error>> {
    let host = relay.host_str().ok_or("no host")?.trim_matches(['[', ']']);
    let port = relay.port_or_known_default().ok_or("no port")?;
    let addr = (host, port).to_socket_addrs()?.next().ok_or("no address")?;
    let tcp = TcpStream::connect_timeout(&addr, deadlines.connect)?;
    tcp.set_write_timeout(Some(deadlines.request))?;
    let until = Arc::new(Mutex::new(Instant::now() + deadlines.request));
    let limits = WebSocketConfig::default().max_message_size(Some(MAX_MESSAGE)).max_frame_size(Some(MAX_MESSAGE));
    let stream = Timed { tcp, until: until.clone() };
    let (ws, _) = tungstenite::client_tls_with_config(relay.as_str(), stream, Some(limits), None).map_err(|e| e.to_string())?;
    Ok((ws, until))
}
