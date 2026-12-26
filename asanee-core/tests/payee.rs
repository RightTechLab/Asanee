//! Reading what was scanned, LNURL-pay, and the price of a bitcoin.

mod common;

use asanee_core::engine::{Engine, Language, PayOutcome, PayeeKind, Prefs, Theme};
use asanee_core::money::Msat;
use asanee_core::rate::RateFeed;
use asanee_core::secret::Secret;
use asanee_core::store::LOOSE;
use asanee_core::{Error, lnurl};
use common::relay::{FakeWallet, OnPay};
use common::{Phone, Says, bill, invoice, invoice_on};
use lightning_invoice::Currency;
use mockito::{Matcher, Server, ServerGuard};
use serde_json::json;

const META: &str = r#"[["text/identifier","shop@x"],["text/plain","Coffee shop"]]"#;

/// An LNURL service that answers with an invoice for `msat` committed to `metadata`.
fn shop(msat: u64, metadata: &'static str) -> ServerGuard {
    shop_saying(msat, || Says::Metadata(metadata))
}

fn shop_saying(msat: u64, says: impl Fn() -> Says<'static> + Send + Sync + 'static) -> ServerGuard {
    let mut s = Server::new();
    let params = json!({"tag": "payRequest", "callback": format!("{}/cb?id=1", s.url()), "minSendable": 10_000, "maxSendable": 900_000, "metadata": META});
    s.mock("GET", "/.well-known/lnurlp/shop").with_body(params.to_string()).create();
    s.mock("GET", "/cb")
        .match_query(Matcher::Regex("id=1&amount=".into()))
        .with_body_from_request(move |_| json!({"pr": invoice(Some(msat), says(), 600)}).to_string().into_bytes())
        .create();
    s
}

fn app(phone: &Phone) -> (FakeWallet, Engine) {
    let (wallet, app) = (FakeWallet::new(5_000), phone.open());
    app.connect_nwc(Secret::new(wallet.link())).unwrap();
    (wallet, app)
}

#[test]
fn reads_every_way_to_write_a_payee() {
    let shop = shop(100_000, META);
    let app = Phone::new().open();
    let (url, host) = (format!("{}/.well-known/lnurlp/shop", shop.url()), shop.host_with_port());
    let encoded = lnurl::encode(&url.parse().unwrap());
    let texts = [
        (format!("Shop@{host}"), PayeeKind::Address),
        (format!("lightning:shop@{host}"), PayeeKind::Address),
        (encoded.clone(), PayeeKind::Lnurl),
        (format!("LIGHTNING:{encoded}"), PayeeKind::Lnurl),
        (format!("https://shop.example/pay?lightning={encoded}"), PayeeKind::Lnurl),
        (format!("lnurlp://{host}/.well-known/lnurlp/shop"), PayeeKind::Lnurl),
    ];
    for (text, kind) in texts {
        let p = app.read_payee(&text).unwrap();
        assert_eq!((p.kind, p.note.as_deref(), p.min.sats(), p.max.sats()), (kind, Some("Coffee shop"), 10, 900), "{text}");
    }
    let bill = bill(21);
    for text in [bill.clone(), bill.to_uppercase(), format!("lightning:{bill}"), format!("bitcoin:bc1qxyz?amount=1&lightning={bill}")] {
        let p = app.read_payee(&text).unwrap();
        assert_eq!((p.kind, p.name.as_str(), p.fixed_amount), (PayeeKind::Invoice, "coffee", Some(Msat::from_sats(21))));
    }
}

#[test]
fn refuses_what_cannot_be_paid() {
    let app = Phone::new().open();
    let testnet = invoice_on(Currency::BitcoinTestnet, Some(1_000), Says::Text("x"), 600);
    let plain_http = lnurl::encode(&"http://shop.example/pay".parse().unwrap());
    for text in ["", "hello", "ก", "bc1qar0srrr7xfkvy5l643lydnw9re59gtzzwf5mdq", "https://example.com", "me@", "a@b@c", &testnet, &plain_http] {
        assert_eq!(app.read_payee(text), Err(Error::NotPayable), "{text}");
    }
    let phone = Phone::new();
    let late = phone.open();
    let bill = bill(1);
    let ticket = late.read_payee(&bill).unwrap().ticket;
    phone.pass(601);
    assert_eq!(late.read_payee(&bill), Err(Error::InvoiceExpired));
    let (_wallet, late) = (app_on(&phone, &late), late);
    assert_eq!(late.pay(&ticket, Msat::ZERO, LOOSE), Err(Error::InvoiceExpired));
}

fn app_on(_phone: &Phone, app: &Engine) -> FakeWallet {
    let wallet = FakeWallet::new(5_000);
    app.connect_nwc(Secret::new(wallet.link())).unwrap();
    wallet
}

#[test]
fn an_lnurl_invoice_must_be_the_one_that_was_asked_for() {
    for (msat, metadata, fine) in [(100_000, META, true), (200_000, META, false), (100_000, "[]", false)] {
        let (shop, phone) = (shop(msat, metadata), Phone::new());
        let (wallet, app) = app(&phone);
        let ticket = app.read_payee(&format!("shop@{}", shop.host_with_port())).unwrap().ticket;
        let paid = app.pay(&ticket, Msat::from_sats(100), LOOSE);
        assert_eq!((paid.is_ok(), wallet.with(|w| w.paid.len())), (fine, usize::from(fine)));
        if !fine {
            assert_eq!(paid, Err(Error::NotPayable));
        }
    }
}

/// LNbits 1.7.0 answers like this.
#[test]
fn an_lnurl_invoice_may_carry_the_metadata_as_plain_text() {
    let (shop, phone) = (shop_saying(100_000, || Says::Text(META)), Phone::new());
    let (wallet, app) = app(&phone);
    let ticket = app.read_payee(&format!("shop@{}", shop.host_with_port())).unwrap().ticket;
    assert!(matches!(app.pay(&ticket, Msat::from_sats(100), LOOSE).unwrap().outcome, PayOutcome::Paid { .. }));
    assert_eq!(wallet.with(|w| w.paid.len()), 1);
}

#[test]
fn an_lnurl_amount_must_be_in_range() {
    let (shop, phone) = (shop(100_000, META), Phone::new());
    let (_wallet, app) = app(&phone);
    let ticket = app.read_payee(&format!("shop@{}", shop.host_with_port())).unwrap().ticket;
    for sats in [9, 901, -5, i64::MAX] {
        assert_eq!(app.pay(&ticket, Msat::from_sats(sats), LOOSE), Err(Error::OutOfRange { min: 10, max: 900 }));
    }
}

#[test]
fn a_double_tap_on_an_address_pays_once_and_a_repeat_is_noticed() {
    let (shop, phone) = (shop(100_000, META), Phone::new());
    let (wallet, app) = app(&phone);
    wallet.with(|w| w.on_pay = OnPay::Lost);
    let address = format!("shop@{}", shop.host_with_port());
    let ticket = app.read_payee(&address).unwrap().ticket;
    let amount = Msat::from_sats(100);
    assert!(!app.quote(&ticket, amount, LOOSE).unwrap().twin_checking);
    let results: Vec<_> = std::thread::scope(|s| {
        let taps: Vec<_> = (0..2).map(|_| s.spawn(|| app.pay(&ticket, amount, LOOSE))).collect();
        taps.into_iter().map(|t| t.join().unwrap()).collect()
    });
    assert_eq!(results.iter().filter(|r| matches!(r, Ok(p) if p.outcome == PayOutcome::Checking)).count(), 1);
    assert!(results.contains(&Err(Error::AlreadyPaid)));
    let again = app.read_payee(&address).unwrap().ticket;
    assert!(app.quote(&again, amount, LOOSE).unwrap().twin_checking);
    assert!(!app.quote(&again, Msat::from_sats(101), LOOSE).unwrap().twin_checking);
}

#[test]
fn a_service_error_keeps_its_words() {
    let mut s = Server::new();
    s.mock("GET", "/.well-known/lnurlp/shop").with_body(r#"{"status":"ERROR","reason":"ปิดร้านแล้ว"}"#).create();
    let app = Phone::new().open();
    assert_eq!(app.read_payee(&format!("shop@{}", s.host_with_port())), Err(Error::Payee("ปิดร้านแล้ว".into())));
}

#[test]
fn a_payee_may_redirect_but_not_to_plain_http() {
    let target = shop(100_000, META);
    let mut s = Server::new();
    s.mock("GET", "/.well-known/lnurlp/shop").with_status(301).with_header("location", &format!("{}/.well-known/lnurlp/shop", target.url())).create();
    s.mock("GET", "/.well-known/lnurlp/evil").with_status(301).with_header("location", "http://shop.example/").create();
    let app = Phone::new().open();
    assert!(app.read_payee(&format!("shop@{}", s.host_with_port())).is_ok());
    assert_eq!(app.read_payee(&format!("evil@{}", s.host_with_port())), Err(Error::NotPayable));
}

#[test]
fn the_rate_comes_from_the_first_feed_that_answers_and_is_kept() {
    let mut s = Server::new();
    s.mock("GET", "/a").with_status(500).create();
    let used = s.mock("GET", "/b").with_body(r#"[{"last":"3400000.5"}]"#).expect(1).create();
    let mut phone = Phone::new();
    phone.rate_feeds = vec![(RateFeed::CoinGecko, format!("{}/a", s.url())), (RateFeed::Bitkub, format!("{}/b", s.url()))];
    let app = phone.open();
    assert_eq!((app.btc_thb(), app.btc_thb()), (Ok(3_400_000.5), Ok(3_400_000.5)));
    used.assert();
    phone.rate_feeds.truncate(1);
    assert!(matches!(phone.open().btc_thb(), Err(Error::Unreachable(_))));
}

#[test]
fn preferences_have_defaults_and_stay() {
    let phone = Phone::new();
    let defaults = Prefs { lock_on_open: true, ask_before_pay: true, hide_on_open: false, baht_first: false, notify: false, theme: Theme::System, language: Language::System };
    assert_eq!(phone.open().prefs(), Ok(defaults));
    let mine = Prefs { lock_on_open: false, baht_first: true, notify: true, theme: Theme::Light, language: Language::English, ..defaults };
    phone.open().set_prefs(mine).unwrap();
    assert_eq!(phone.open().prefs(), Ok(mine));
}

#[test]
fn an_address_shows_the_host_that_is_asked() {
    for hidden in ["bob@good.example\n.evil.example", "bob@good.example\t.evil.example", "bob@good%2eexample"] {
        assert_eq!(lnurl::address_url(hidden), None, "{hidden:?}");
    }
    let shop = shop(100_000, META);
    let port = shop.host_with_port().split(':').next_back().unwrap().to_string();
    let app = Phone::new().open();
    // Full-width letters, which mean the same host.
    let payee = app.read_payee(&format!("shop@ｌｏｃａｌｈｏｓｔ:{port}")).unwrap();
    assert_eq!(payee.name, format!("shop@localhost:{port}"));
}
