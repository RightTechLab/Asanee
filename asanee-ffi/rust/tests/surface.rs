//! The exported surface, driven the way Kotlin drives it.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use asanee_ffi::{Asanee, AsaneeError, Backend, HistoryFilter, PocketDraft, SecretStore, TxKind, TxState, loose_id};
use mockito::{Matcher, Server};
use serde_json::json;

#[derive(Default)]
struct Keychain(Mutex<HashMap<String, String>>);

impl SecretStore for Keychain {
    fn put(&self, key: String, value: String) {
        self.0.lock().unwrap().insert(key, value);
    }
    fn get(&self, key: String) -> Option<String> {
        self.0.lock().unwrap().get(&key).cloned()
    }
    fn remove(&self, key: String) {
        self.0.lock().unwrap().remove(&key);
    }
}

fn open(name: &str) -> (Arc<Asanee>, Arc<Keychain>) {
    let path = std::env::temp_dir().join(format!("asanee-ffi-{}-{name}.db", std::process::id()));
    for suffix in ["", "-wal", "-shm"] {
        let _ = std::fs::remove_file(format!("{}{suffix}", path.display()));
    }
    let keychain = Arc::new(Keychain::default());
    (Asanee::open(path.to_string_lossy().into(), keychain.clone()).unwrap(), keychain)
}

#[test]
fn whole_sats_still_add_up_when_wallets_hold_parts_of_one() {
    let mut server = Server::new();
    let wallet = |id: &str, day: u32, msat: i64| json!({"id": id, "name": id, "adminkey": format!("key-{id}"), "created_at": format!("2026-01-0{day}"), "balance_msat": msat});
    let wallets = json!([wallet("main", 1, 10_400), wallet("trip", 2, 5_900), wallet("home", 3, 2_900)]);
    server.mock("GET", "/api/v1/wallets").match_header("authorization", "Bearer tok").with_body(wallets.to_string()).create();
    server.mock("GET", "/lnurlp/api/v1/links").with_body(r#"[{"id":"1","username":"trip"}]"#).create();
    let paid = json!([{"payment_hash": "aa", "amount": -1_500, "fee": -100, "status": "success", "memo": "tea", "time": "2026-02-10T00:00:00"}]);
    server.mock("GET", "/api/v1/payments").match_query(Matcher::Any).match_header("x-api-key", "key-trip").with_body(paid.to_string()).create();
    server.mock("GET", "/api/v1/payments").match_query(Matcher::Any).match_header("x-api-key", Matcher::Regex("main|home".into())).with_body("[]").create();

    let (app, keychain) = open("sum");
    let ticket = app.use_token(server.url(), "tok".into()).unwrap();
    let account = app.finish_import(ticket, vec!["trip".into(), "home".into()]).unwrap();
    assert_eq!((account.backend, account.active), (Backend::Lnbits, true));
    assert_eq!(app.refresh(), Ok(vec![]), "the past is no news");
    let s = app.snapshot().unwrap().unwrap();
    assert_eq!((s.total, s.loose, s.pockets[0].balance, s.pockets[1].balance), (19, 12, 5, 2));
    assert_eq!(s.account.total, s.total);
    assert_eq!(s.pockets[0].address, Some(format!("trip@{}", server.host_with_port())));

    let h = app.history(HistoryFilter { year: 2026, month: 2, pocket: Some("trip".into()), kind: Some(TxKind::Out) }).unwrap();
    assert_eq!((h.txs[0].amount, h.txs[0].fee, h.txs[0].state, h.txs[0].title.as_str()), (2, 1, TxState::Settled, "tea"));

    app.disconnect(account.id).unwrap();
    assert!(keychain.0.lock().unwrap().is_empty() && app.accounts().unwrap().is_empty());
}

#[test]
fn without_an_account_there_is_nothing_to_show_or_do() {
    let (app, _) = open("empty");
    assert_eq!((app.snapshot(), app.accounts()), (Ok(None), Ok(vec![])));
    let draft = PocketDraft { name: "x".into(), goal: 0, icon: "bag".into(), color: 0, address_name: None };
    assert!(matches!(app.create_pocket(draft), Err(AsaneeError::Unsupported { .. })));
    assert!(matches!(app.move_sats(loose_id(), "x".into(), 1), Err(AsaneeError::Unsupported { .. })));
    assert_eq!(app.connect_nwc("nonsense".into()), Err(AsaneeError::BadConnectionLink));
    assert_eq!(app.read_payee("nonsense".into()), Err(AsaneeError::NotPayable));
}
