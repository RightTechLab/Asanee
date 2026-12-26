//! The ledger against a plain model of where the money is, over random operations.

mod common;

use std::collections::HashMap;

use asanee_core::Error;
use asanee_core::money::Msat;
use asanee_core::remote::Balances;
use asanee_core::store::{Account, Backend, IssuedInvoice, LOOSE, NewPayment, Pocket, Store};
use proptest::prelude::*;

const PLACES: [&str; 4] = [LOOSE, "a", "b", "c"];

#[derive(Clone, Debug)]
enum Op {
    Move { from: usize, to: usize, amount: i64 },
    Pay { from: usize, amount: i64, max_fee: i64 },
    /// Ends the n-th unresolved payment, twice.
    Settle { n: usize, fee_share: i64 },
    Fail { n: usize },
    Crash,
    Receive { to: usize, amount: i64 },
    /// Spent (or received) by another app on the same wallet, then noticed.
    Elsewhere { change: i64 },
}

fn op() -> impl Strategy<Value = Op> {
    let (place, amount) = (0..PLACES.len(), 1..3_000_000i64);
    prop_oneof![
        (place.clone(), place.clone(), amount.clone()).prop_map(|(from, to, amount)| Op::Move { from, to, amount }),
        (place.clone(), amount.clone(), 0..20_000i64).prop_map(|(from, amount, max_fee)| Op::Pay { from, amount, max_fee }),
        (0..4usize, 0..=100i64).prop_map(|(n, fee_share)| Op::Settle { n, fee_share }),
        (0..4usize).prop_map(|n| Op::Fail { n }),
        Just(Op::Crash),
        (place, amount).prop_map(|(to, amount)| Op::Receive { to, amount }),
        (-2_000_000..2_000_000i64).prop_map(|change| Op::Elsewhere { change }),
    ]
}

struct Unresolved {
    id: i64,
    from: usize,
    amount: i64,
    max_fee: i64,
}

proptest! {
    #![proptest_config(ProptestConfig { cases: 96, ..ProptestConfig::default() })]

    #[test]
    fn loose_and_pockets_always_make_the_total(ops in prop::collection::vec(op(), 1..40)) {
        let phone = common::Phone::new();
        let mut store = Store::open(&phone.path).unwrap();
        let account = Account { id: "n".into(), name: "n".into(), backend: Backend::Nwc, url: String::new(), host: "h".into(), address_domain: None,
            total: Msat(5_000_000), refreshed_at: None, session_expired: false, active: true };
        let pocket = |id: &str| Pocket { id: id.into(), name: id.into(), goal: 0, icon: "bag".into(), color: 0, address_name: None, balance: Msat::ZERO };
        store.connect(&account, &[pocket("a"), pocket("b"), pocket("c")]).unwrap();

        // Where the money really is, and what the service would report.
        let mut held: HashMap<usize, i64> = HashMap::from([(0, 5_000_000), (1, 0), (2, 0), (3, 0)]);
        let mut open: Vec<Unresolved> = vec![];
        for (step, op) in ops.into_iter().enumerate() {
            let reserved = |open: &[Unresolved], p: Option<usize>| open.iter().filter(|u| p.is_none_or(|p| p == u.from)).map(|u| u.amount + u.max_fee).sum::<i64>();
            let free = |held: &HashMap<usize, i64>, open: &[Unresolved], p: usize| {
                (held[&p] - reserved(open, Some(p))).min(held.values().sum::<i64>() - reserved(open, None))
            };
            match op {
                Op::Move { from, to, amount } if from != to => {
                    let fits = amount <= free(&held, &open, from);
                    prop_assert_eq!(store.move_in_ledger("n", PLACES[from], PLACES[to], Msat(amount), 0).is_ok(), fits);
                    if fits {
                        *held.get_mut(&from).unwrap() -= amount;
                        *held.get_mut(&to).unwrap() += amount;
                    }
                }
                Op::Move { .. } => {}
                Op::Pay { from, amount, max_fee } => {
                    let fits = amount + max_fee <= free(&held, &open, from);
                    let hash = format!("out{step}");
                    let new = NewPayment { payment_hash: &hash, from: PLACES[from], to: None, title: "", payee: "", amount: Msat(amount), max_fee: Msat(max_fee), expires_at: 0 };
                    let reserved = store.reserve("n", &new, 0);
                    prop_assert_eq!(reserved.is_ok(), fits);
                    if let Ok(id) = reserved {
                        prop_assert_eq!(store.reserve("n", &new, 0), Err(Error::AlreadyPaid));
                        store.keep_checking(id).unwrap();
                        open.push(Unresolved { id, from, amount, max_fee });
                    }
                }
                Op::Settle { n, fee_share } if n < open.len() => {
                    let u = open.remove(n);
                    let fee = u.max_fee * fee_share / 100;
                    store.settle(u.id, Msat(fee)).unwrap();
                    store.settle(u.id, Msat(fee)).unwrap();
                    store.fail(u.id).unwrap();
                    *held.get_mut(&u.from).unwrap() -= u.amount + fee;
                }
                Op::Fail { n } if n < open.len() => store.fail(open.remove(n).id).unwrap(),
                Op::Settle { .. } | Op::Fail { .. } => {}
                Op::Crash => {
                    drop(store);
                    store = Store::open(&phone.path).unwrap();
                }
                Op::Receive { to, amount } => {
                    let invoice = IssuedInvoice { payment_hash: format!("in{step}"), pocket: PLACES[to].into(), amount: Msat(amount), expires_at: 0, paid: false };
                    store.add_invoice("n", &invoice).unwrap();
                    store.credit("n", &invoice, 0).unwrap();
                    store.credit("n", &invoice, 0).unwrap();
                    *held.get_mut(&to).unwrap() += amount;
                }
                Op::Elsewhere { change } => {
                    *held.get_mut(&0).unwrap() += change;
                    let total = held.values().sum::<i64>();
                    let epoch = store.epoch("n").unwrap();
                    prop_assert!(store.apply("n", epoch, &[], &Balances::Total(Msat(total)), &[], 0).unwrap());
                }
            }
            let s = store.snapshot("n").unwrap();
            let shown: Vec<i64> = std::iter::once(s.loose).chain(s.pockets.iter().map(|p| p.balance)).map(|m| m.0).collect();
            let expected: Vec<i64> = (0..PLACES.len()).map(|p| held[&p] - reserved(&open, Some(p))).collect();
            prop_assert_eq!(&shown, &expected);
            prop_assert_eq!(s.account.total.0, shown.iter().sum::<i64>());
        }
    }
}

#[test]
fn balances_asked_for_before_a_payment_are_not_taken_over() {
    let phone = common::Phone::new();
    let mut store = Store::open(&phone.path).unwrap();
    let account = Account { id: "n".into(), name: "n".into(), backend: Backend::Nwc, url: String::new(), host: "h".into(), address_domain: None,
        total: Msat(1_000_000), refreshed_at: None, session_expired: false, active: true };
    store.connect(&account, &[]).unwrap();
    let asked = store.epoch("n").unwrap();
    let new = NewPayment { payment_hash: "h", from: LOOSE, to: None, title: "", payee: "", amount: Msat(400_000), max_fee: Msat::ZERO, expires_at: 0 };
    let id = store.reserve("n", &new, 0).unwrap();
    store.settle(id, Msat::ZERO).unwrap();
    assert_eq!(store.apply("n", asked, &[], &Balances::Total(Msat(1_000_000)), &[], 0), Ok(false));
    assert_eq!(store.snapshot("n").unwrap().account.total, Msat(600_000));
}
