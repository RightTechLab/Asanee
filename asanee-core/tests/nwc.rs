//! The NWC protocol, and pockets that exist only in the ledger.

mod common;

use asanee_core::Error;
use asanee_core::engine::{Engine, PayOutcome, PocketDraft};
use asanee_core::money::Msat;
use asanee_core::secret::Secret;
use asanee_core::store::{LOOSE, Snapshot, TxKind};
use common::relay::{FakeWallet, Forge, OnPay};
use common::{Phone, bill};

fn connected(sats: i64) -> (FakeWallet, Phone, Engine) {
    let (wallet, phone) = (FakeWallet::new(sats), Phone::new());
    let app = phone.open();
    app.connect_nwc(Secret::new(wallet.link())).unwrap();
    (wallet, phone, app)
}

fn pocket(app: &Engine, name: &str, sats: i64) -> String {
    let draft = PocketDraft { name: name.into(), goal: 0, icon: "bag".into(), color: 0, address_name: None };
    let id = app.create_pocket(draft).unwrap().id;
    if sats > 0 {
        app.move_sats(LOOSE, &id, sats).unwrap();
    }
    id
}

fn sats(s: &Snapshot) -> (i64, i64, Vec<i64>) {
    (s.account.total.sats(), s.loose.sats(), s.pockets.iter().map(|p| p.balance.sats()).collect())
}

#[test]
fn speaks_the_cipher_the_wallet_announces() {
    for (encryption, announced) in [(Some("nip44_v2 nip04"), true), (Some("nip44_v2"), true), (Some("nip04"), true), (None, true), (None, false)] {
        let wallet = FakeWallet::new(100);
        wallet.with(|w| (w.encryption, w.announced) = (encryption, announced));
        let account = Phone::new().open().connect_nwc(Secret::new(wallet.link())).unwrap();
        assert_eq!((account.name.as_str(), account.total.sats()), ("My Hub", 100), "{encryption:?}");
    }
}

#[test]
fn believes_only_the_wallets_signed_answer_to_this_request() {
    for forge in [Forge::Author, Forge::Signature, Forge::OtherRequest] {
        let (wallet, _phone, app) = connected(1_000);
        wallet.with(|w| w.forge = forge);
        let ticket = app.read_payee(&bill(100)).unwrap().ticket;
        assert_eq!(app.pay(&ticket, Msat::ZERO, LOOSE).unwrap().outcome, PayOutcome::Checking, "{forge:?}");
    }
}

#[test]
fn uses_another_relay_of_the_link_when_one_is_dead() {
    let wallet = FakeWallet::new(100);
    let dead = std::net::TcpListener::bind("127.0.0.1:0").unwrap().local_addr().unwrap().port();
    // This relay works, but the wallet has not announced itself there.
    let elsewhere = FakeWallet::new(0);
    let link = wallet.link_via(&[&format!("ws://127.0.0.1:{dead}"), &elsewhere.relay(), &wallet.relay()]);
    elsewhere.with(|w| w.announced = false);
    assert_eq!(Phone::new().open().connect_nwc(Secret::new(link)).unwrap().total.sats(), 100);
}

#[test]
fn refuses_links_that_are_not_safe_or_not_links() {
    let (wallet, app) = (FakeWallet::new(100), Phone::new().open());
    for bad in ["", "https://example.com", "nostr+walletconnect://abc", &wallet.link_via(&["ws://relay.example"])] {
        assert_eq!(app.connect_nwc(Secret::new(bad)), Err(Error::BadConnectionLink), "{bad}");
    }
    wallet.with(|w| w.revoked = true);
    assert_eq!(app.connect_nwc(Secret::new(wallet.link())), Err(Error::BadConnectionLink));
}

#[test]
fn a_payment_request_expires() {
    let (wallet, _phone, app) = connected(1_000);
    app.pay(&app.read_payee(&bill(100)).unwrap().ticket, Msat::ZERO, LOOSE).unwrap();
    let tags = wallet.with(|w| w.request_tags.clone());
    let expires: i64 = tags.iter().find(|t| t[0] == "expiration").unwrap()[1].parse().unwrap();
    assert!(expires > common::now() && expires < common::now() + 300);
}

#[test]
fn a_revoked_link_expires_the_session_and_can_be_renewed() {
    let (wallet, phone, app) = connected(1_000);
    wallet.with(|w| w.revoked = true);
    let s = app.refresh().unwrap();
    assert!(s.account.session_expired);
    assert_eq!(s.account.total.sats(), 1_000, "the last known balance stays");
    wallet.with(|w| w.revoked = false);
    app.renew_nwc(&s.account.id, Secret::new(wallet.link())).unwrap();
    assert!(!app.refresh().unwrap().account.session_expired);

    let secret = wallet.with(|w| w.client.secret_key().to_secret_hex());
    drop(app);
    assert!(!String::from_utf8_lossy(&phone.files()).contains(&secret));
}

#[test]
fn pockets_split_one_balance() {
    let (_wallet, _phone, app) = connected(10_000);
    let trip = pocket(&app, "Trip", 4_000);
    let home = pocket(&app, "Home", 1_000);
    assert_eq!(sats(&app.snapshot().unwrap().unwrap()), (10_000, 5_000, vec![4_000, 1_000]));
    app.move_sats(&trip, &home, 500).unwrap();
    assert_eq!(app.move_sats(&trip, &home, 3_501), Err(Error::Insufficient { short_by: 1 }));
    app.delete_pocket(&trip).unwrap();
    assert_eq!(sats(&app.refresh().unwrap()), (10_000, 8_500, vec![1_500]));
    let taken = PocketDraft { name: "X".into(), goal: 0, icon: "bag".into(), color: 0, address_name: Some("x".into()) };
    assert!(matches!(app.create_pocket(taken), Err(Error::Unsupported(_))));
}

#[test]
fn money_spent_elsewhere_shows_as_missing_loose_money() {
    let (wallet, _phone, app) = connected(10_000);
    let trip = pocket(&app, "Trip", 8_000);
    wallet.with(|w| w.balance = 5_000_000);
    assert_eq!(sats(&app.refresh().unwrap()), (5_000, -3_000, vec![8_000]));
    let ticket = app.read_payee(&bill(5_500)).unwrap().ticket;
    assert_eq!(app.pay(&ticket, Msat::ZERO, &trip), Err(Error::Insufficient { short_by: 555 }), "a pocket cannot spend more than there is");
}

#[test]
fn income_goes_to_the_pocket_that_asked_for_it() {
    let (wallet, phone, app) = connected(1_000);
    let trip = pocket(&app, "Trip", 0);
    let seen = app.make_invoice(&trip, 200).unwrap();
    let unseen = app.make_invoice(&trip, 300).unwrap();
    wallet.with(|w| w.receive(&seen.payment_hash));
    assert_eq!(app.invoice_paid(&seen.payment_hash), Ok(true));
    assert_eq!(app.invoice_paid(&seen.payment_hash), Ok(true));
    assert_eq!(sats(&app.snapshot().unwrap().unwrap()), (1_200, 1_000, vec![200]));
    drop(app);

    // Paid while the app was closed, along with money that no pocket asked for.
    wallet.with(|w| {
        w.receive(&unseen.payment_hash);
        w.balance += 50_000;
    });
    let app = phone.open();
    for _ in 0..2 {
        assert_eq!(sats(&app.refresh().unwrap()), (1_550, 1_050, vec![500]));
    }
}

#[test]
fn a_wallet_without_a_history_still_attributes_income() {
    let (wallet, _phone, app) = connected(1_000);
    wallet.with(|w| w.lists = false);
    let trip = pocket(&app, "Trip", 0);
    let invoice = app.make_invoice(&trip, 200).unwrap();
    wallet.with(|w| w.receive(&invoice.payment_hash));
    assert_eq!(sats(&app.refresh().unwrap()), (1_200, 1_000, vec![200]));
}

#[test]
fn checking_never_sends() {
    let (wallet, _phone, app) = connected(1_000);
    wallet.with(|w| w.on_pay = OnPay::Lost);
    let payment = app.pay(&app.read_payee(&bill(100)).unwrap().ticket, Msat::ZERO, LOOSE).unwrap();
    wallet.with(|w| w.on_pay = OnPay::Settle { fee_msat: 0 });
    app.recheck(payment.tx_id).unwrap();
    app.refresh().unwrap();
    assert_eq!(wallet.with(|w| w.methods.iter().filter(|m| *m == "pay_invoice").count()), 1);
}

#[test]
fn paying_another_pocket_through_an_invoice_is_a_move() {
    let (wallet, _phone, app) = connected(10_000);
    let (trip, home) = (pocket(&app, "Trip", 4_000), pocket(&app, "Home", 0));
    wallet.with(|w| w.on_pay = OnPay::Settle { fee_msat: 0 });
    let invoice = app.make_invoice(&home, 1_000).unwrap();
    app.pay(&app.read_payee(&invoice.bolt11).unwrap().ticket, Msat::ZERO, &trip).unwrap();
    wallet.with(|w| {
        let row = w.rows.iter().position(|r| !r.outgoing).unwrap();
        w.rows[row].state = "settled";
        w.balance += 1_000_000;
    });
    let s = app.refresh().unwrap();
    assert_eq!(sats(&s), (10_000, 6_000, vec![3_000, 1_000]));
    let kinds: Vec<_> = {
        let (year, month) = month_now();
        app.history(&asanee_core::store::HistoryFilter { year, month, pocket: Some(home), kind: None }).unwrap().txs.iter().map(|t| t.kind).collect()
    };
    assert_eq!(kinds, [TxKind::Move]);
}

fn month_now() -> (i32, u32) {
    let (mut year, mut month) = (2026, 1);
    while asanee_core::calendar::bangkok_month(year, month).unwrap().1 <= common::now() {
        (year, month) = if month == 12 { (year + 1, 1) } else { (year, month + 1) };
    }
    (year, month)
}

#[test]
fn a_relay_that_trickles_does_not_outlast_the_deadline() {
    use std::io::{Read, Write};
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    std::thread::spawn(move || {
        let (mut socket, _) = listener.accept().unwrap();
        let mut request = [0; 4096];
        let read = socket.read(&mut request).unwrap();
        let request = String::from_utf8_lossy(&request[..read]).to_string();
        let key = request.lines().find_map(|l| l.split_once(": ").filter(|(name, _)| name.eq_ignore_ascii_case("sec-websocket-key"))).unwrap().1;
        let accept = tungstenite::handshake::derive_accept_key(key.trim().as_bytes());
        write!(socket, "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: {accept}\r\n\r\n").unwrap();
        socket.write_all(&[0x81, 126, 0xff, 0xff]).unwrap();
        while socket.write_all(b"[").is_ok() {
            std::thread::sleep(std::time::Duration::from_millis(300));
        }
    });
    let wallet = FakeWallet::new(1);
    let started = std::time::Instant::now();
    assert!(Phone::new().open().connect_nwc(Secret::new(wallet.link_via(&[&format!("ws://127.0.0.1:{port}")]))).is_err());
    assert!(started.elapsed().as_secs() < 8, "{:?}", started.elapsed());
}
