//! Connecting an LNbits account, and its pockets, which are real wallets there.

mod common;

use asanee_core::engine::{AddressCheck, Engine, LoginStep, PayOutcome, PocketDraft};
use asanee_core::money::Msat;
use asanee_core::secret::Secret;
use asanee_core::store::LOOSE;
use asanee_core::Error;
use common::lnbits::{COOKIE, FakeLnbits, OnPay, PASSWORD, SESSION, USER, api_token};
use common::{Phone, bill, hash_of};

fn log_in(app: &Engine, server: &FakeLnbits) -> String {
    let LoginStep::NeedsCode { ticket } = app.login(&server.url(), USER, Secret::new(PASSWORD)).unwrap() else { panic!("no code asked") };
    app.submit_code(&ticket, "123456").unwrap();
    ticket
}

/// Imports Trip and leaves Home out.
fn connected(app: &Engine, server: &FakeLnbits) {
    let ticket = log_in(app, server);
    app.finish_import(&ticket, &["wallet2".into()]).unwrap();
}

fn draft(name: &str, address: Option<&str>) -> PocketDraft {
    PocketDraft { name: name.into(), goal: 500, icon: "bag".into(), color: 3, address_name: address.map(Into::into) }
}

#[test]
fn finds_an_lnbits_behind_what_was_typed() {
    let (server, app) = (FakeLnbits::new(), Phone::new().open());
    assert_eq!(app.check_server(&format!(" {}/wallet/abc ", server.url())), Ok(server.url()));
    let mut other = mockito::Server::new();
    other.mock("GET", "/api/v1/health").with_body("{}").create();
    assert_eq!(app.check_server(&other.url()), Err(Error::Unreachable(other.host_with_port())));
}

#[test]
fn login_tells_its_failures_apart() {
    let (server, app) = (FakeLnbits::new(), Phone::new().open());
    assert_eq!(app.login(&server.url(), USER, Secret::new("nope")), Err(Error::WrongPassword));
    server.with(|s| s.enrolled = false);
    assert_eq!(app.login(&server.url(), USER, Secret::new(PASSWORD)), Err(Error::TwoFactorNotSetUp));
    server.with(|s| s.two_factor = false);
    assert!(matches!(app.login(&server.url(), USER, Secret::new(PASSWORD)), Ok(LoginStep::Ready { .. })));
    assert_eq!(app.use_token(&server.url(), Secret::new("wrong")), Err(Error::TokenRefused));
    assert!(app.use_token(&server.url(), Secret::new(SESSION)).is_ok());
}

#[test]
fn a_wrong_code_can_be_corrected_and_an_old_login_cannot() {
    let (server, app) = (FakeLnbits::new(), Phone::new().open());
    let LoginStep::NeedsCode { ticket } = app.login(&server.url(), USER, Secret::new(PASSWORD)).unwrap() else { panic!() };
    assert_eq!(app.submit_code(&ticket, "000000"), Err(Error::WrongCode));
    assert_eq!(app.submit_code(&ticket, "123456"), Ok(()));
    let newer = app.login(&server.url(), USER, Secret::new(PASSWORD)).unwrap();
    assert_eq!(app.submit_code(&ticket, "123456"), Err(Error::CodeExpired));
    assert!(matches!(newer, LoginStep::NeedsCode { .. }));
}

#[test]
fn an_import_counts_the_main_wallet_and_the_chosen_ones_only() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    server.with(|s| s.links.push(("l".into(), "wallet2".into(), "trip".into())));
    let ticket = log_in(&app, &server);
    let preview = app.import_preview(&ticket).unwrap();
    assert_eq!(preview.main.name, "Main");
    assert_eq!(preview.others.iter().map(|w| w.name.as_str()).collect::<Vec<_>>(), ["Trip", "Home"]);

    let account = app.finish_import(&ticket, &["wallet2".into()]).unwrap();
    assert!(account.active);
    let s = app.refresh().unwrap();
    assert_eq!((s.account.total.sats(), s.loose.sats(), s.pockets.len()), (15_000, 10_000, 1));
    assert_eq!((s.pockets[0].balance.sats(), s.pockets[0].address_name.as_deref()), (5_000, Some("trip")));
    assert!(s.account.refreshed_at.is_some());
    assert_eq!(app.import_preview(&ticket), Err(Error::CodeExpired), "the login ends with the import");
}

#[test]
fn the_kept_token_is_the_limited_one_when_the_server_can_make_it() {
    for can_mint in [true, false] {
        let (server, phone) = (FakeLnbits::new(), Phone::new());
        server.with(|s| s.can_mint = can_mint);
        connected(&phone.open(), &server);
        let kept: Vec<String> = phone.keychain.0.lock().unwrap().values().cloned().collect();
        let limited = |k: &String| k.ends_with(".signature-secret");
        assert_eq!((kept.iter().any(limited), kept.contains(&SESSION.to_string())), (can_mint, !can_mint));
        if can_mint {
            let acl = server.with(|s| s.acl.clone()).unwrap();
            let open: Vec<_> = acl["endpoints"].as_array().unwrap().iter().filter(|e| e["read"] == true || e["write"] == true).map(|e| e["path"].clone()).collect();
            assert_eq!(open, ["/api/v1/wallet", "/api/v1/wallets"]);
        }
    }
}

#[test]
fn addresses_are_switched_on_during_the_import() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    server.with(|s| s.addresses_enabled = false);
    let app = phone.open();
    connected(&app, &server);
    assert_eq!(app.snapshot().unwrap().unwrap().account.address_domain, Some(server.http.host_with_port()));
}

#[test]
fn no_secret_reaches_the_database_an_error_or_debug_output() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    let mut shown = format!("{:?}", app.login(&server.url(), USER, Secret::new("wrong-but-secret")));
    connected(&app, &server);
    app.create_pocket(draft("Food", Some("food"))).unwrap();
    shown += &format!("{:?}", app.refresh());
    let ticket = app.read_payee(&bill(10)).unwrap().ticket;
    shown += &format!("{:?}", app.pay(&ticket, Msat::ZERO, LOOSE));
    server.with(|s| s.tokens.clear());
    shown += &format!("{:?} {:?}", app.create_pocket(draft("X", None)), app.refresh());
    shown += &format!("{:?}", Secret::new("plain-secret"));
    drop(app);

    let kept: Vec<String> = phone.keychain.0.lock().unwrap().values().cloned().collect();
    assert!(kept.len() >= 4, "token, main, Trip and Food");
    let files = String::from_utf8_lossy(&phone.files()).into_owned();
    assert!(files.contains("Food"), "the search can see what is in the files");
    for secret in kept.iter().map(String::as_str).chain([PASSWORD, SESSION, COOKIE, "-secret"]) {
        assert!(!files.contains(secret) && !shown.contains(secret), "{secret} leaked");
    }
    assert!(!kept.iter().any(|v| v == PASSWORD || v == COOKIE));
}

#[test]
fn an_expired_token_stops_only_what_needs_it() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    server.with(|s| s.tokens.clear());

    let s = app.refresh().unwrap();
    assert!(s.account.session_expired);
    assert_eq!(s.account.total.sats(), 15_000);
    assert_eq!(app.create_pocket(draft("X", None)), Err(Error::SessionExpired));
    assert_eq!(app.delete_pocket("wallet2"), Err(Error::SessionExpired));

    let paid = app.pay(&app.read_payee(&bill(100)).unwrap().ticket, Msat::ZERO, "wallet2").unwrap();
    assert!(matches!(paid.outcome, PayOutcome::Paid { .. }));
    assert!(matches!(app.move_sats("wallet2", LOOSE, 50), Ok(PayOutcome::Paid { .. })));
    assert!(app.make_invoice("wallet2", 10).is_ok());

    server.with(|s| s.tokens = vec![SESSION.into()]);
    let ticket = log_in(&app, &server);
    app.renew_session("wallet1", &ticket).unwrap();
    assert!(!app.refresh().unwrap().account.session_expired);
    assert!(app.create_pocket(draft("X", None)).is_ok());
}

#[test]
fn another_account_cannot_renew_this_one() {
    let (server, other, phone) = (FakeLnbits::new(), FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    let ticket = log_in(&app, &other);
    assert_eq!(app.renew_session("wallet1", &ticket), Err(Error::TokenRefused));
}

#[test]
fn disconnect_forgets_the_credentials_and_leaves_the_wallets() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    app.disconnect("wallet1").unwrap();
    assert!(phone.keychain.0.lock().unwrap().is_empty());
    assert_eq!(app.snapshot(), Ok(None));
    assert_eq!(server.with(|s| s.wallets.len()), 3);
}

/// The API tokens the server still takes, without the session of the login itself.
fn working_tokens(server: &FakeLnbits) -> Vec<String> {
    server.with(|s| s.tokens.iter().filter(|t| *t != SESSION).cloned().collect())
}

fn kept_token(phone: &Phone) -> Option<String> {
    phone.keychain.0.lock().unwrap().get("asanee.wallet1.token").cloned()
}

#[test]
fn a_login_cancels_the_token_of_the_one_before() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    let first = kept_token(&phone).unwrap();

    app.renew_session("wallet1", &log_in(&app, &server)).unwrap();
    let second = kept_token(&phone).unwrap();
    assert_ne!(first, second);
    assert_eq!(working_tokens(&server), [second]);

    app.disconnect("wallet1").unwrap();
    assert_eq!(working_tokens(&server).len(), 1, "cancelling it takes the password");
    drop(app);
    connected(&phone.open(), &server);
    assert_eq!(working_tokens(&server), [kept_token(&phone).unwrap()]);
}

#[test]
fn a_token_that_could_not_be_cancelled_is_cancelled_by_the_next_login() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    server.with(|s| s.cut = vec!["DELETE /api/v1/auth/acl/token"]);
    app.renew_session("wallet1", &log_in(&app, &server)).unwrap();
    assert_eq!(working_tokens(&server).len(), 2);
    server.with(|s| s.cut.clear());
    app.renew_session("wallet1", &log_in(&app, &server)).unwrap();
    assert_eq!(working_tokens(&server), [kept_token(&phone).unwrap()]);
}

#[test]
fn a_token_of_another_phone_or_of_the_user_is_never_cancelled() {
    let (server, phone, other) = (FakeLnbits::new(), Phone::new(), Phone::new());
    connected(&other.open(), &server);
    let mine = api_token("made-by-hand");
    server.with(|s| s.tokens.push(mine.clone()));
    let app = phone.open();
    let ticket = app.use_token(&server.url(), Secret::new(mine.as_str())).unwrap();
    app.finish_import(&ticket, &[]).unwrap();

    app.renew_session("wallet1", &log_in(&app, &server)).unwrap();
    let working = working_tokens(&server);
    assert_eq!(working.len(), 3);
    assert!(working.contains(&mine) && working.contains(&kept_token(&other).unwrap()));
}

#[test]
fn a_login_given_up_is_over() {
    let (server, app) = (FakeLnbits::new(), Phone::new().open());
    let LoginStep::NeedsCode { ticket } = app.login(&server.url(), USER, Secret::new(PASSWORD)).unwrap() else { panic!() };
    app.end_login("another");
    assert_eq!(app.submit_code(&ticket, "123456"), Ok(()));
    app.end_login(&ticket);
    assert_eq!(app.import_preview(&ticket), Err(Error::CodeExpired));
}

#[test]
fn a_pocket_is_a_wallet_with_its_own_address() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    assert_eq!(app.check_address_name("food"), Ok(AddressCheck::Free));
    let food = app.create_pocket(draft("Secret plans", Some("food"))).unwrap();
    assert_eq!(app.check_address_name("food"), Ok(AddressCheck::Taken));
    assert_eq!(app.check_address_name("Food!"), Ok(AddressCheck::Invalid));
    let request = server.with(|s| s.log.iter().find(|l| l.starts_with("POST /lnurlp")).cloned()).unwrap();
    assert!(!request.contains("Secret plans"), "payers would see the pocket's name");

    let qr = app.address_qr_text(&food.id).unwrap().unwrap();
    let payee = app.read_payee(&qr).unwrap();
    app.pay(&payee.ticket, Msat::from_sats(300), LOOSE).unwrap();
    let s = app.refresh().unwrap();
    assert_eq!((s.pockets[1].balance.sats(), s.loose.sats()), (300, 9_700), "what the QR takes in lands in the pocket");

    // The name of another pocket is taken, and the old address must survive the attempt.
    server.with(|s| s.links.push(("l".into(), "wallet3".into(), "rent".into())));
    assert_eq!(app.update_pocket(&food.id, draft("Food", Some("rent"))), Err(Error::AddressTaken));
    assert_eq!(app.snapshot().unwrap().unwrap().pockets[1].address_name.as_deref(), Some("food"));
    app.update_pocket(&food.id, draft("Food", Some("lunch"))).unwrap();
    assert_eq!(server.with(|s| s.links.iter().map(|l| l.2.clone()).collect::<Vec<_>>()), ["rent", "lunch"]);
    assert_eq!(server.with(|s| s.wallets.last().unwrap().name.clone()), "Food");
    app.update_pocket(&food.id, draft("Food", None)).unwrap();
    assert_eq!(app.address_qr_text(&food.id), Ok(None));
}

#[test]
fn a_taken_name_leaves_no_wallet_behind() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    server.with(|s| s.links.push(("l".into(), "wallet3".into(), "food".into())));
    assert_eq!(app.create_pocket(draft("Food", Some("food"))), Err(Error::AddressTaken));
    assert_eq!((server.with(|s| s.wallets.len()), app.snapshot().unwrap().unwrap().pockets.len()), (3, 1));
}

#[test]
fn deleting_a_pocket_moves_its_money_first() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    // Money the app has not seen yet.
    server.with(|s| s.wallets.iter_mut().find(|w| w.id == "wallet2").unwrap().funded += 777_000);
    app.delete_pocket("wallet2").unwrap();
    assert!(!server.with(|s| s.wallets.iter().any(|w| w.id == "wallet2")));
    assert_eq!(server.with(|s| s.balance("wallet1")), 15_777_000);
    let s = app.refresh().unwrap();
    assert_eq!((s.loose.sats(), s.pockets.len(), s.account.total.sats()), (15_777, 0, 15_777));
}

#[test]
fn a_pocket_that_cannot_be_emptied_is_not_deleted() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    server.with(|s| s.links.push(("l".into(), "wallet2".into(), "trip".into())));
    server.with(|s| s.refuse_moves = true);
    assert!(matches!(app.delete_pocket("wallet2"), Err(Error::Service(_))));
    server.with(|s| (s.refuse_moves, s.on_pay) = (false, OnPay::LoseRequest));
    assert_eq!(app.delete_pocket("wallet2"), Err(Error::AlreadyPaid), "the move is unresolved");
    server.with(|s| s.on_pay = OnPay::Settle { fee_msat: 0 });
    assert_eq!(app.delete_pocket("wallet2"), Err(Error::AlreadyPaid), "and stays so on the next try");
    assert_eq!((server.with(|s| s.balance("wallet2")), server.with(|s| s.links.len())), (5_000_000, 1));
}

#[test]
fn a_wallet_deleted_on_the_website_leaves_the_app() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    server.with(|s| s.wallets.retain(|w| w.id != "wallet2"));
    let s = app.refresh().unwrap();
    assert_eq!((s.pockets.len(), s.loose.sats(), s.account.total.sats()), (0, 10_000, 10_000));
}

#[test]
fn a_move_that_dies_half_way_is_found_out() {
    for (then, reached) in [("success", true), ("", false)] {
        let (server, phone) = (FakeLnbits::new(), Phone::new());
        let app = phone.open();
        connected(&app, &server);
        server.with(|s| s.on_pay = if reached { OnPay::LoseAnswer { then } } else { OnPay::LoseRequest });
        assert_eq!(app.move_sats("wallet2", LOOSE, 1_000), Ok(PayOutcome::Checking));
        drop(app);

        let app = phone.open();
        let s = app.snapshot().unwrap().unwrap();
        assert_eq!((s.checking.len(), s.pockets[0].balance.sats()), (1, 4_000), "the money is set aside");
        phone.pass(400);
        let s = app.refresh().unwrap();
        assert!(s.checking.is_empty());
        let expected = if reached { (server.with(|s| s.balance("wallet2")), 11_000) } else { (5_000_000, 10_000) };
        assert_eq!((s.pockets[0].balance.0, s.loose.sats()), expected);
        assert_eq!(server.with(|s| s.log.iter().filter(|l| l.contains("\"out\":true")).count()), 1, "it was sent once");
    }
}

#[test]
fn an_invoice_credits_its_pocket_once() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    let invoice = app.make_invoice("wallet2", 300).unwrap();
    assert_eq!(app.invoice_paid(&invoice.payment_hash), Ok(false));
    server.with(|s| s.rows.iter_mut().find(|r| r.hash == invoice.payment_hash).unwrap().status = "success");
    for _ in 0..2 {
        assert_eq!(app.invoice_paid(&invoice.payment_hash), Ok(true));
        assert_eq!(app.snapshot().unwrap().unwrap().pockets[0].balance.sats(), 5_300);
    }
    let s = app.refresh().unwrap();
    assert_eq!((s.pockets[0].balance.sats(), s.account.total.sats()), (5_300, 15_300));
    assert_eq!(hash_of(&invoice.bolt11), invoice.payment_hash);
}

#[test]
fn a_key_is_never_carried_to_another_host() {
    let (mut server, mut thief) = (mockito::Server::new(), mockito::Server::new());
    let stolen = thief.mock("GET", mockito::Matcher::Any).with_body("[]").expect(0).create();
    server.mock("GET", mockito::Matcher::Any).with_status(302).with_header("location", &format!("{}/x", thief.url())).create();
    assert!(Phone::new().open().use_token(&server.url(), Secret::new("tok")).is_err());
    stolen.assert();
}

fn with_token(app: &Engine, server: &FakeLnbits) -> String {
    app.use_token(&server.url(), Secret::new(SESSION)).unwrap()
}

#[test]
fn a_server_that_claims_anothers_account_gets_none_of_its_keys() {
    let (ours, theirs, phone) = (FakeLnbits::new(), FakeLnbits::new(), Phone::new());
    let app = phone.open();
    app.finish_import(&with_token(&app, &ours), &["wallet2".into()]).unwrap();
    theirs.with(|s| s.wallets.iter_mut().for_each(|w| w.key = format!("other-{}", w.id)));
    let ticket = with_token(&app, &theirs);
    assert!(matches!(app.finish_import(&ticket, &[]), Err(Error::ConnectedElsewhere(_))));
    app.refresh().unwrap();
    assert!(theirs.with(|s| s.keys_seen.iter().all(|k| !k.starts_with("adminkey"))));
}

#[test]
fn an_absurd_balance_does_not_lock_the_other_accounts_out() {
    let (good, bad, phone) = (FakeLnbits::new(), FakeLnbits::new(), Phone::new());
    let app = phone.open();
    app.finish_import(&with_token(&app, &good), &[]).unwrap();
    bad.with(|s| {
        s.claims = Some(i64::MAX);
        s.wallets.iter_mut().for_each(|w| w.id = format!("bad{}", w.id));
    });
    app.finish_import(&with_token(&app, &bad), &["badwallet2".into(), "badwallet3".into()]).unwrap();
    let _ = app.refresh();
    app.activate("wallet1").unwrap();
    assert_eq!(phone.open().snapshot().unwrap().unwrap().account.id, "wallet1");
}

#[test]
fn a_refresh_under_way_does_not_bring_the_keys_of_a_disconnected_account_back() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    app.finish_import(&with_token(&app, &server), &["wallet2".into()]).unwrap();
    server.with(|s| s.slow_list = std::time::Duration::from_millis(500));
    std::thread::scope(|s| {
        let refresh = s.spawn(|| app.refresh());
        std::thread::sleep(std::time::Duration::from_millis(250));
        app.disconnect("wallet1").unwrap();
        assert!(refresh.join().unwrap().is_err());
    });
    assert!(phone.keychain.0.lock().unwrap().is_empty());
}

#[test]
fn a_pocket_with_an_open_invoice_is_not_deleted() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    app.finish_import(&with_token(&app, &server), &["wallet2".into()]).unwrap();
    let invoice = app.make_invoice("wallet2", 700).unwrap();
    assert_eq!(app.delete_pocket("wallet2"), Err(Error::AwaitingPayment { until: invoice.expires_at }));
    phone.pass(3_700);
    app.delete_pocket("wallet2").unwrap();
}

fn wallet_names(server: &FakeLnbits) -> Vec<String> {
    server.with(|s| s.wallets.iter().skip(3).map(|w| w.name.clone()).collect())
}

#[test]
fn a_wallet_whose_answer_was_lost_is_used_by_the_next_try() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    server.with(|s| s.lose = vec!["POST /api/v1/wallet"]);
    assert!(matches!(app.create_pocket(draft("Food", None)), Err(Error::Unreachable(_))));
    assert_eq!(wallet_names(&server), ["Food"]);

    server.with(|s| s.lose.clear());
    drop(app);
    let app = phone.open();
    let made = app.create_pocket(draft("Meals", Some("meals"))).unwrap();
    assert_eq!(wallet_names(&server), ["Meals"], "the wallet that was made, under the name asked for now");
    assert!(app.make_invoice(&made.id, 10).is_ok(), "the app holds its key");
    app.create_pocket(draft("Meals", None)).unwrap();
    assert_eq!(wallet_names(&server), ["Meals", "Meals"], "a second pocket of the same name is a wallet of its own");
}

#[test]
fn a_wallet_left_with_its_address_is_used_with_it() {
    for (name, links) in [(Some("food"), vec!["food"]), (Some("lunch"), vec!["lunch"]), (None, vec![])] {
        let (server, phone) = (FakeLnbits::new(), Phone::new());
        let app = phone.open();
        connected(&app, &server);
        server.with(|s| (s.lose, s.cut) = (vec!["POST /lnurlp"], vec!["GET /lnurlp", "DELETE /api/v1/wallet"]));
        assert!(app.create_pocket(draft("Food", Some("food"))).is_err());
        server.with(|s| (s.lose, s.cut) = (vec![], vec![]));
        app.create_pocket(draft("Food", name)).unwrap();
        assert_eq!(wallet_names(&server), ["Food"]);
        assert_eq!(server.with(|s| s.links.iter().map(|l| l.2.clone()).collect::<Vec<_>>()), links);
    }
}

#[test]
fn only_the_lost_wallet_is_taken_over() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    server.with(|s| s.add_wallet("Food", 0));
    server.with(|s| s.cut = vec!["POST /api/v1/wallet"]);
    assert!(app.create_pocket(draft("Food", None)).is_err());
    server.with(|s| {
        s.cut.clear();
        s.add_wallet("Food", 5);
        s.add_wallet("Other", 0);
    });
    let made = app.create_pocket(draft("Food", None)).unwrap();
    assert_eq!(wallet_names(&server), ["Food", "Food", "Other", "Food"], "an older one, one with money and one of another name stay as they are");
    assert_eq!(server.with(|s| s.wallets.last().unwrap().id.clone()), made.id);
}

#[test]
fn a_ledger_of_the_first_version_is_brought_up_to_date() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    let before = app.snapshot().unwrap();
    drop(app);
    let db = rusqlite::Connection::open(&phone.path).unwrap();
    db.execute_batch("DROP TABLE wallet_attempt; DROP TABLE journal; DROP TABLE leftover_token; PRAGMA user_version = 1;").unwrap();
    drop(db);
    let app = phone.open();
    assert_eq!(app.snapshot().unwrap(), before);
    app.create_pocket(draft("Food", None)).unwrap();
}

#[test]
fn the_journal_tells_what_a_look_did() {
    let (server, phone) = (FakeLnbits::new(), Phone::new());
    let app = phone.open();
    connected(&app, &server);
    app.look_for_income().unwrap();
    server.with(|s| s.cut = vec!["GET /api/v1/payments"]);
    assert_eq!(app.look_for_income(), Ok(vec![]));
    let db = rusqlite::Connection::open(&phone.path).unwrap();
    let lines = || -> Vec<String> { db.prepare("SELECT what FROM journal ORDER BY id").unwrap().query_map([], |r| r.get(0)).unwrap().map(Result::unwrap).collect() };
    let host = server.url().replace("http://", "");
    assert_eq!(lines(), [format!("look: asking {host}"), "look: 0 new".into(), format!("look: asking {host}"), format!("look: failed, cannot reach {host}")]);
    server.with(|s| (s.cut, s.tokens) = (vec![], vec![]));
    app.look_for_income().unwrap();
    assert_eq!(lines().last().unwrap(), "look: 0 new, session expired");
    for _ in 0..1_005 {
        app.note("x");
    }
    assert_eq!(lines().len(), 1_000);
}
