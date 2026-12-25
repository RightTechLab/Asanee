//! What happens to money while a payment is sent, over LNbits and over NWC.

mod common;

use asanee_core::Error;
use asanee_core::engine::{Engine, PayOutcome, Payment};
use asanee_core::money::Msat;
use asanee_core::secret::Secret;
use asanee_core::store::{HistoryFilter, LOOSE, NewPayment, Store, TxKind};
use common::lnbits::{FakeLnbits, OnPay, Row, SESSION};
use common::relay::{self, FakeWallet};
use common::{Phone, Says, bill, hash_of, invoice, now};

const NONE: Msat = Msat::ZERO;

fn lnbits() -> (FakeLnbits, Phone, Engine) {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    let ticket = app.use_token(&server.url(), Secret::new(SESSION)).unwrap();
    app.finish_import(&ticket, &["wallet2".into()]).unwrap();
    (server, phone, app)
}

fn pay(app: &Engine, text: &str, place: &str) -> Result<Payment, Error> {
    app.pay(&app.read_payee(text)?.ticket, NONE, place)
}

fn pocket(app: &Engine) -> i64 {
    app.snapshot().unwrap().unwrap().pockets[0].balance.sats()
}

#[test]
fn a_payment_takes_the_amount_and_the_real_fee() {
    let (server, _phone, app) = lnbits();
    let quote = app.quote(&app.read_payee(&bill(1_000)).unwrap().ticket, NONE, "wallet2").unwrap();
    assert_eq!((quote.amount.sats(), quote.max_fee.sats(), quote.short_by.sats(), quote.left_after.sats()), (1_000, 10, 0, 3_990));
    let paid = pay(&app, &bill(1_000), "wallet2").unwrap();
    assert_eq!(paid.outcome, PayOutcome::Paid { fee: Msat(1_000) });
    assert_eq!(pocket(&app), 3_999);
    let s = app.refresh().unwrap();
    assert_eq!((s.pockets[0].balance.0, s.loose.sats()), (server.with(|s| s.balance("wallet2")), 10_000));
}

#[test]
fn two_payments_at_once_cannot_overspend_a_pocket() {
    let (server, _phone, app) = lnbits();
    let bills = [bill(3_000), bill(3_000)];
    let results: Vec<_> = std::thread::scope(|s| {
        let running: Vec<_> = bills.iter().map(|b| s.spawn(|| pay(&app, b, "wallet2"))).collect();
        running.into_iter().map(|r| r.join().unwrap()).collect()
    });
    assert_eq!(results.iter().filter(|r| r.is_ok()).count(), 1, "{results:?}");
    assert!(results.iter().any(|r| matches!(r, Err(Error::Insufficient { .. }))));
    assert_eq!(bills.iter().map(|b| server.with(|s| s.sent(b))).sum::<usize>(), 1);
}

#[test]
fn a_lost_answer_is_checked_and_found_settled() {
    let (server, _phone, app) = lnbits();
    server.with(|s| s.on_pay = OnPay::LoseAnswer { then: "success" });
    let bill = bill(1_000);
    let payment = pay(&app, &bill, "wallet2").unwrap();
    assert_eq!(payment.outcome, PayOutcome::Checking);
    assert_eq!(pocket(&app), 3_990, "the amount and the highest fee stay reserved");
    assert_eq!(pay(&app, &bill, "wallet2"), Err(Error::AlreadyPaid));
    assert_eq!(app.recheck(payment.tx_id), Ok(PayOutcome::Paid { fee: Msat(2_000) }));
    assert_eq!(app.recheck(payment.tx_id), Ok(PayOutcome::Paid { fee: Msat(2_000) }));
    assert_eq!(pocket(&app), 3_998);
    assert_eq!(pay(&app, &bill, LOOSE), Err(Error::AlreadyPaid), "settled is as final as unresolved");
    assert_eq!(server.with(|s| s.sent(&bill)), 1);
}

#[test]
fn a_lost_answer_is_checked_and_found_failed() {
    let (server, _phone, app) = lnbits();
    server.with(|s| s.on_pay = OnPay::LoseAnswer { then: "failed" });
    let bill = bill(1_000);
    let payment = pay(&app, &bill, "wallet2").unwrap();
    assert_eq!(payment.outcome, PayOutcome::Checking);
    assert!(matches!(app.recheck(payment.tx_id), Ok(PayOutcome::Failed { .. })));
    assert_eq!(pocket(&app), 5_000);
    server.with(|s| s.on_pay = OnPay::Settle { fee_msat: 0 });
    assert!(matches!(pay(&app, &bill, "wallet2").unwrap().outcome, PayOutcome::Paid { .. }), "a failed invoice may be tried again");
}

#[test]
fn only_a_definite_no_is_a_failure() {
    for (on_pay, expected) in [
        (OnPay::Refuse, PayOutcome::Failed { reason: "Payment failed: no route".into() }),
        (OnPay::BadGateway, PayOutcome::Checking),
        (OnPay::Pending, PayOutcome::Checking),
        (OnPay::LoseRequest, PayOutcome::Checking),
        (OnPay::BadValue { after_sending: false }, PayOutcome::Failed { reason: "Bad value.".into() }),
        (OnPay::BadValue { after_sending: true }, PayOutcome::Checking),
    ] {
        let (server, _phone, app) = lnbits();
        server.with(|s| s.on_pay = on_pay);
        assert_eq!(pay(&app, &bill(1_000), "wallet2").unwrap().outcome, expected, "{on_pay:?}");
        assert_eq!(pocket(&app), if expected == PayOutcome::Checking { 3_990 } else { 5_000 });
    }
}

#[test]
fn money_in_flight_is_not_counted_out_twice() {
    let (server, _phone, app) = lnbits();
    server.with(|s| s.on_pay = OnPay::Pending);
    pay(&app, &bill(1_000), "wallet2").unwrap();
    let s = app.refresh().unwrap();
    assert_eq!((s.checking.len(), s.pockets[0].balance.sats(), s.loose.sats()), (1, 3_990, 10_000));
    server.with(|s| s.rows.last_mut().unwrap().status = "success");
    let s = app.refresh().unwrap();
    assert_eq!((s.checking.len(), s.pockets[0].balance.sats(), s.account.total.sats()), (0, 3_998, 13_998));
}

#[test]
fn a_payment_the_service_never_saw_waits_for_the_invoice_to_expire() {
    let (server, phone, app) = lnbits();
    server.with(|s| s.on_pay = OnPay::LoseRequest);
    let payment = pay(&app, &bill(1_000), "wallet2").unwrap();
    assert_eq!(app.recheck(payment.tx_id), Ok(PayOutcome::Checking));
    phone.pass(700);
    assert!(matches!(app.recheck(payment.tx_id), Ok(PayOutcome::Failed { .. })));
    assert_eq!(pocket(&app), 5_000);
}

#[test]
fn a_crash_while_sending_becomes_checking() {
    let (server, phone, app) = lnbits();
    let bill = bill(1_000);
    drop(app);
    let hash = hash_of(&bill);
    let payment = NewPayment {
        payment_hash: &hash,
        from: "wallet2",
        to: None,
        title: "coffee",
        payee: "x",
        amount: Msat::from_sats(1_000),
        max_fee: Msat::from_sats(10),
        expires_at: now() + 600,
    };
    Store::open(&phone.path).unwrap().reserve("wallet1", &payment, now()).unwrap();

    let app = phone.open();
    let checking = app.snapshot().unwrap().unwrap().checking;
    assert_eq!((checking.len(), pocket(&app)), (1, 3_990));
    assert_eq!(pay(&app, &bill, LOOSE), Err(Error::AlreadyPaid));
    assert_eq!(app.recheck(checking[0].id), Ok(PayOutcome::Checking));

    let row = common::lnbits::Row { wallet: "wallet2".into(), hash, amount: -1_000_000, fee: -3_000, status: "success", bolt11: bill, memo: String::new(), at: now() };
    server.with(|s| s.rows.push(row));
    assert_eq!(app.recheck(checking[0].id), Ok(PayOutcome::Paid { fee: Msat(3_000) }));
    assert_eq!(pocket(&app), 3_997);
}

#[test]
fn a_crash_before_sending_gives_the_money_back() {
    let (_server, phone, app) = lnbits();
    drop(app);
    let payment = NewPayment { payment_hash: &"ab".repeat(32), from: "wallet2", to: None, title: "", payee: "", amount: Msat::from_sats(1_000), max_fee: NONE, expires_at: now() + 600 };
    Store::open(&phone.path).unwrap().reserve("wallet1", &payment, now()).unwrap();
    let app = phone.open();
    phone.pass(700);
    assert!(app.refresh().unwrap().checking.is_empty());
    assert_eq!(pocket(&app), 5_000);
}

#[test]
fn nothing_is_kept_aside_when_nothing_was_sent() {
    let dead = std::net::TcpListener::bind("127.0.0.1:0").unwrap().local_addr().unwrap();
    let (_server, phone, app) = lnbits();
    let db = rusqlite::Connection::open(&phone.path).unwrap();
    db.execute("UPDATE account SET url = ?1", [format!("http://{dead}/")]).unwrap();
    assert_eq!(pay(&app, &bill(1_000), "wallet2"), Err(Error::Unreachable(dead.to_string())));
    assert_eq!((app.snapshot().unwrap().unwrap().checking.len(), pocket(&app)), (0, 5_000));

    let (wallet, phone, app, trip) = nwc();
    phone.keychain.0.lock().unwrap().values_mut().for_each(|link| *link = wallet.link_via(&[&format!("ws://{dead}")]));
    assert_eq!(pay(&app, &bill(1_000), &trip), Err(Error::Unreachable(dead.to_string())));
    assert_eq!((app.snapshot().unwrap().unwrap().checking.len(), pocket(&app)), (0, 4_000));
}

#[test]
fn the_invoice_decides_the_amount() {
    let (server, _phone, app) = lnbits();
    let fixed = bill(1_000);
    let payee = app.read_payee(&fixed).unwrap();
    assert_eq!(payee.fixed_amount, Some(Msat::from_sats(1_000)));
    app.pay(&payee.ticket, Msat::from_sats(1), "wallet2").unwrap();
    assert_eq!(pocket(&app), 3_999, "typing 1 sat does not make a 1,000 sat invoice cheaper");

    let open = invoice(None, Says::Text("tip"), 600);
    let payee = app.read_payee(&open).unwrap();
    assert_eq!((payee.fixed_amount, payee.name.as_str()), (None, "tip"));
    assert!(matches!(app.pay(&payee.ticket, NONE, "wallet2"), Err(Error::OutOfRange { .. })));
    app.pay(&payee.ticket, Msat::from_sats(200), "wallet2").unwrap();
    assert_eq!(server.with(|s| s.rows.last().unwrap().amount), -200_000);
}

#[test]
fn refuses_what_the_pocket_cannot_cover() {
    let (server, _phone, app) = lnbits();
    let bill = bill(5_000);
    let ticket = app.read_payee(&bill).unwrap().ticket;
    assert_eq!(app.quote(&ticket, NONE, "wallet2").unwrap().short_by.sats(), 50);
    assert_eq!(app.pay(&ticket, NONE, "wallet2"), Err(Error::Insufficient { short_by: 50 }));
    assert_eq!(server.with(|s| s.sent(&bill)), 0);
    assert!(app.pay(&ticket, NONE, LOOSE).is_ok(), "the same ticket works from a richer pocket");
}

#[test]
fn another_account_does_not_pay_the_same_invoice() {
    let (server, _phone, app) = lnbits();
    server.with(|s| s.on_pay = OnPay::LoseRequest);
    let bill = bill(100);
    pay(&app, &bill, LOOSE).unwrap();
    let wallet = FakeWallet::new(5_000);
    app.connect_nwc(Secret::new(wallet.link())).unwrap();
    assert_eq!(pay(&app, &bill, LOOSE), Err(Error::AlreadyPaid));
    app.disconnect("wallet1").unwrap();
    assert_eq!(pay(&app, &bill, LOOSE), Err(Error::AlreadyPaid), "even after the first account is gone");
    assert!(wallet.with(|w| w.paid.is_empty()));
}

#[test]
fn a_pocket_does_not_pay_its_own_invoice_and_paying_another_pocket_is_a_move() {
    let (_server, _phone, app) = lnbits();
    let own = app.make_invoice("wallet2", 100).unwrap();
    assert_eq!(pay(&app, &own.bolt11, "wallet2"), Err(Error::NotPayable));
    pay(&app, &own.bolt11, LOOSE).unwrap();
    let s = app.refresh().unwrap();
    assert_eq!((s.pockets[0].balance.sats(), s.loose.sats()), (5_100, 9_900));
    let h = app.history(&this_month(None)).unwrap();
    assert_eq!((h.txs.len(), h.txs[0].kind, h.money_in, h.money_out), (1, TxKind::Move, NONE, NONE));
}

fn this_month(pocket: Option<&str>) -> HistoryFilter {
    // Months turn at 17:00 UTC the day before.
    let (mut year, mut month) = (2026, 1);
    while asanee_core::calendar::bangkok_month(year, month).unwrap().1 <= now() {
        (year, month) = if month == 12 { (year + 1, 1) } else { (year, month + 1) };
    }
    HistoryFilter { year, month, pocket: pocket.map(Into::into), kind: None }
}

#[test]
fn history_adds_up_by_month_and_pocket() {
    let (server, _phone, app) = lnbits();
    let edge = asanee_core::calendar::parse_utc("2026-01-31T17:00:00").unwrap();
    server.with(|s| {
        for (wallet, amount, at) in [("wallet2", 500_000, edge - 1), ("wallet2", 700_000, edge), ("wallet1", -200_000, edge)] {
            let bolt11 = bill(1);
            s.rows.push(common::lnbits::Row { wallet: wallet.into(), hash: hash_of(&bolt11), amount, fee: 0, status: "success", bolt11, memo: "old".into(), at });
        }
    });
    app.refresh().unwrap();
    app.refresh().unwrap();
    let month = |month, pocket: Option<&str>, kind| app.history(&HistoryFilter { year: 2026, month, pocket: pocket.map(Into::into), kind }).unwrap();
    let feb = month(2, None, None);
    assert_eq!((feb.txs.len(), feb.money_in.sats(), feb.money_out.sats()), (2, 700, 200));
    assert_eq!((feb.has_older, feb.has_newer), (true, false));
    let only_in = month(2, None, Some(TxKind::In));
    assert_eq!((only_in.txs.len(), only_in.money_out.sats()), (1, 200), "sums ignore the kind filter");
    let jan = month(1, Some("wallet2"), None);
    assert_eq!((jan.txs.len(), jan.money_in.sats(), jan.has_older, jan.has_newer), (1, 500, false, true));
    assert_eq!(month(2, Some("wallet2"), None).money_out, NONE);
}

// The same promises over NWC.

fn nwc() -> (FakeWallet, Phone, Engine, String) {
    let (wallet, phone) = (FakeWallet::new(10_000), Phone::new());
    let app = phone.open();
    app.connect_nwc(Secret::new(wallet.link())).unwrap();
    let draft = asanee_core::engine::PocketDraft { name: "Trip".into(), goal: 0, icon: "bag".into(), color: 0, address_name: None };
    let trip = app.create_pocket(draft).unwrap().id;
    app.move_sats(LOOSE, &trip, 4_000).unwrap();
    (wallet, phone, app, trip)
}

#[test]
fn nwc_silence_is_not_failure() {
    for (then, settles) in [("settled", true), ("failed", false)] {
        let (wallet, _phone, app, trip) = nwc();
        wallet.with(|w| w.on_pay = relay::OnPay::Silence { then });
        let payment = pay(&app, &bill(1_000), &trip).unwrap();
        assert_eq!((payment.outcome, pocket(&app)), (PayOutcome::Checking, 2_990));
        let resolved = app.recheck(payment.tx_id).unwrap();
        assert_eq!(matches!(resolved, PayOutcome::Paid { .. }), settles);
        let s = app.refresh().unwrap();
        assert_eq!((s.pockets[0].balance.sats(), s.loose.sats()), (if settles { 3_000 } else { 4_000 }, 6_000));
        assert_eq!(wallet.with(|w| w.paid.len()), 1);
    }
}

#[test]
fn nwc_money_in_flight_stays_with_its_pocket() {
    let (wallet, _phone, app, trip) = nwc();
    wallet.with(|w| w.on_pay = relay::OnPay::Silence { then: "pending" });
    pay(&app, &bill(1_000), &trip).unwrap();
    let s = app.refresh().unwrap();
    assert_eq!((s.checking.len(), s.pockets[0].balance.sats(), s.loose.sats()), (1, 2_990, 6_000));
}

#[test]
fn nwc_error_codes_and_dropped_sockets() {
    for (on_pay, definite) in [
        (relay::OnPay::Refuse { code: "PAYMENT_FAILED" }, true),
        (relay::OnPay::Refuse { code: "INSUFFICIENT_BALANCE" }, true),
        (relay::OnPay::Refuse { code: "INTERNAL" }, false),
        (relay::OnPay::Refuse { code: "SOMETHING_NEW" }, false),
        (relay::OnPay::Hangup, false),
        (relay::OnPay::Lost, false),
    ] {
        let (wallet, _phone, app, trip) = nwc();
        wallet.with(|w| w.on_pay = on_pay);
        let outcome = pay(&app, &bill(100), &trip).unwrap().outcome;
        assert_eq!(matches!(outcome, PayOutcome::Failed { .. }), definite, "{on_pay:?}");
        assert_eq!(outcome == PayOutcome::Checking, !definite, "{on_pay:?}");
    }
}

#[test]
fn a_timeout_reported_as_a_failure_is_looked_up() {
    for (then, expected) in [("settled", PayOutcome::Paid { fee: Msat::ZERO }), ("pending", PayOutcome::Checking)] {
        let (wallet, _phone, app, trip) = nwc();
        wallet.with(|w| w.on_pay = relay::OnPay::FailButList { then });
        assert_eq!(pay(&app, &bill(100), &trip).unwrap().outcome, expected, "{then}");
    }
    let (wallet, _phone, app, trip) = nwc();
    wallet.with(|w| w.on_pay = relay::OnPay::FailButList { then: "failed" });
    assert!(matches!(pay(&app, &bill(100), &trip).unwrap().outcome, PayOutcome::Failed { .. }));
}

#[test]
fn a_failure_the_wallet_takes_back_is_corrected() {
    let (wallet, _phone, app, trip) = nwc();
    wallet.with(|w| w.on_pay = relay::OnPay::Refuse { code: "PAYMENT_FAILED" });
    let bill = bill(1_000);
    let payment = pay(&app, &bill, &trip).unwrap();
    wallet.with(|w| {
        w.balance -= 1_000_000;
        w.rows.push(relay::Row { outgoing: true, hash: hash_of(&bill), amount: 1_000_000, fee: 0, state: "settled", invoice: bill.clone(), at: now() });
    });
    let s = app.refresh().unwrap();
    assert_eq!((s.pockets[0].balance.sats(), s.loose.sats()), (3_000, 6_000));
    assert!(matches!(app.recheck(payment.tx_id), Ok(PayOutcome::Paid { .. })));
}

#[test]
fn nwc_not_found_is_not_proof_until_no_route_can_hold_it() {
    let (wallet, phone, app, trip) = nwc();
    wallet.with(|w| (w.on_pay, w.hides_outgoing) = (relay::OnPay::Silence { then: "pending" }, true));
    let payment = pay(&app, &bill(1_000), &trip).unwrap();
    phone.pass(86_400);
    assert_eq!(app.recheck(payment.tx_id), Ok(PayOutcome::Checking), "a payee can hold a payment long after its invoice expired");
    phone.pass(15 * 86_400);
    assert!(matches!(app.recheck(payment.tx_id), Ok(PayOutcome::Failed { .. })));
}

#[test]
fn a_garbled_answer_to_a_payment_is_not_an_answer() {
    let (wallet, _phone, app, trip) = nwc();
    wallet.with(|w| w.garbles = true);
    assert_eq!(pay(&app, &bill(100), &trip).unwrap().outcome, PayOutcome::Checking);
}

#[test]
fn income_is_told_once_and_only_when_it_is_news() {
    let (server, phone, app) = lnbits();
    let row = |wallet: &str, hash: &str, sats: i64| Row {
        wallet: wallet.into(), hash: hash.into(), amount: sats * 1_000, fee: 0, status: "success", bolt11: String::new(), memo: String::new(), at: now(),
    };
    assert_eq!(app.refresh_for_news(), Ok(vec![]));
    server.with(|s| s.rows.push(row("wallet2", "seen", 100)));
    assert_eq!(app.refresh_for_news().unwrap().len(), 1);
    assert_eq!(app.look_for_income(), Ok(vec![]), "the app already told it");

    server.with(|s| s.rows.extend([row("wallet2", "a", 200), row("wallet1", "b", 300)]));
    pay(&app, &bill(1_000), "wallet2").unwrap();
    app.move_sats("wallet2", LOOSE, 50).unwrap();
    let mut told: Vec<_> = app.look_for_income().unwrap().into_iter().map(|i| (i.pocket, i.amount.sats())).collect();
    told.sort();
    assert_eq!(told, [(None, 300), (Some("Trip".into()), 200)], "neither a payment nor a move is income");
    assert_eq!(phone.open().look_for_income(), Ok(vec![]));
}

#[test]
fn the_past_of_an_account_is_not_news() {
    let (server, _phone, app) = lnbits();
    server.with(|s| s.rows.push(Row {
        wallet: "wallet2".into(), hash: "old".into(), amount: 5_000, fee: 0, status: "success", bolt11: String::new(), memo: String::new(), at: now(),
    }));
    assert_eq!(app.look_for_income(), Ok(vec![]));
}
