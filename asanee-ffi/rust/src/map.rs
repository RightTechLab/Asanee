//! Core types to UniFFI types. Money rounds here: balances down, prices and fees up.

use asanee_core::Error;
use asanee_core::engine;
use asanee_core::store;

use crate::*;

impl From<Error> for AsaneeError {
    fn from(e: Error) -> Self {
        match e {
            Error::Unreachable(host) => AsaneeError::Unreachable { host },
            Error::WrongPassword => AsaneeError::WrongPassword,
            Error::WrongCode => AsaneeError::WrongCode,
            Error::CodeExpired => AsaneeError::CodeExpired,
            Error::TwoFactorNotSetUp => AsaneeError::TwoFactorNotSetUp,
            Error::TokenRefused => AsaneeError::TokenRefused,
            Error::BadConnectionLink => AsaneeError::BadConnectionLink,
            Error::SessionExpired => AsaneeError::SessionExpired,
            Error::AddressTaken => AsaneeError::AddressTaken,
            Error::Insufficient { short_by } => AsaneeError::Insufficient { short_by },
            Error::OutOfRange { min, max } => AsaneeError::OutOfRange { min, max },
            Error::NotPayable => AsaneeError::NotPayable,
            Error::InvoiceExpired => AsaneeError::InvoiceExpired,
            Error::AlreadyPaid => AsaneeError::AlreadyPaid,
            Error::Unsupported(reason) => AsaneeError::Unsupported { reason: reason.into() },
            Error::Service(reason) => AsaneeError::Service { reason },
            Error::Payee(reason) => AsaneeError::Payee { reason },
            Error::ConnectedElsewhere(host) => AsaneeError::ConnectedElsewhere { host },
            Error::AwaitingPayment { until } => AsaneeError::AwaitingPayment { until },
            Error::Database(reason) => AsaneeError::Database { reason },
        }
    }
}

impl From<store::Account> for Account {
    fn from(a: store::Account) -> Self {
        let backend = match a.backend {
            store::Backend::Lnbits => Backend::Lnbits,
            store::Backend::Nwc => Backend::Nwc,
        };
        Account { id: a.id, name: a.name, backend, host: a.host, total: a.total.sats(), active: a.active }
    }
}

pub(crate) fn pocket(p: store::Pocket, domain: Option<&str>) -> Pocket {
    Pocket {
        address: p.address_name.zip(domain).map(|(name, domain)| format!("{name}@{domain}")),
        id: p.id,
        name: p.name,
        balance: p.balance.sats(),
        goal: p.goal,
        icon: p.icon,
        color: p.color,
    }
}

impl From<store::Snapshot> for Snapshot {
    fn from(s: store::Snapshot) -> Self {
        let address_domain = s.account.address_domain.clone();
        let pockets: Vec<Pocket> = s.pockets.into_iter().map(|p| pocket(p, address_domain.as_deref())).collect();
        let total = s.account.total.sats();
        Snapshot {
            total,
            // Not `s.loose` rounded: the parts of a sat in the pockets would break the sum.
            loose: total - pockets.iter().map(|p| p.balance).sum::<i64>(),
            pockets,
            checking: s.checking.into_iter().map(Into::into).collect(),
            refreshed_at: s.account.refreshed_at,
            session_expired: s.account.session_expired,
            address_domain,
            account: s.account.into(),
        }
    }
}

impl From<store::TxKind> for TxKind {
    fn from(k: store::TxKind) -> Self {
        match k {
            store::TxKind::In => TxKind::In,
            store::TxKind::Out => TxKind::Out,
            store::TxKind::Move => TxKind::Move,
        }
    }
}

impl From<store::Tx> for Tx {
    fn from(t: store::Tx) -> Self {
        Tx {
            id: t.id.to_string(),
            amount: if t.kind == store::TxKind::Out { t.amount.sats_up() } else { t.amount.sats() },
            kind: t.kind.into(),
            // Failed payments never leave the ledger, so what is not settled is unresolved.
            state: if t.state == store::TxState::Settled { TxState::Settled } else { TxState::Checking },
            pocket: t.pocket,
            to_pocket: t.to_pocket,
            title: t.title,
            fee: t.fee.sats_up(),
            at: t.at,
        }
    }
}

impl From<HistoryFilter> for store::HistoryFilter {
    fn from(f: HistoryFilter) -> Self {
        let kind = f.kind.map(|k| match k {
            TxKind::In => store::TxKind::In,
            TxKind::Out => store::TxKind::Out,
            TxKind::Move => store::TxKind::Move,
        });
        store::HistoryFilter { year: f.year, month: f.month, pocket: f.pocket, kind }
    }
}

impl From<store::History> for History {
    fn from(h: store::History) -> Self {
        History {
            txs: h.txs.into_iter().map(Into::into).collect(),
            money_in: h.money_in.sats(),
            money_out: h.money_out.sats_up(),
            has_older: h.has_older,
            has_newer: h.has_newer,
        }
    }
}

impl From<engine::LoginStep> for LoginStep {
    fn from(s: engine::LoginStep) -> Self {
        match s {
            engine::LoginStep::NeedsCode { ticket } => LoginStep::NeedsCode { ticket },
            engine::LoginStep::Ready { ticket } => LoginStep::Ready { ticket },
        }
    }
}

impl From<engine::ImportWallet> for ImportWallet {
    fn from(w: engine::ImportWallet) -> Self {
        ImportWallet { id: w.id, name: w.name, balance: w.balance.sats() }
    }
}

impl From<engine::ImportPreview> for ImportPreview {
    fn from(p: engine::ImportPreview) -> Self {
        ImportPreview { main: p.main.into(), others: p.others.into_iter().map(Into::into).collect() }
    }
}

impl From<PocketDraft> for engine::PocketDraft {
    fn from(d: PocketDraft) -> Self {
        engine::PocketDraft { name: d.name, goal: d.goal, icon: d.icon, color: d.color, address_name: d.address_name }
    }
}

impl From<engine::AddressCheck> for AddressCheck {
    fn from(c: engine::AddressCheck) -> Self {
        match c {
            engine::AddressCheck::Free => AddressCheck::Free,
            engine::AddressCheck::Taken => AddressCheck::Taken,
            engine::AddressCheck::Invalid => AddressCheck::Invalid,
            engine::AddressCheck::Unknown => AddressCheck::Unknown,
        }
    }
}

impl From<engine::Invoice> for Invoice {
    fn from(i: engine::Invoice) -> Self {
        Invoice { bolt11: i.bolt11, payment_hash: i.payment_hash, amount: i.amount.sats(), expires_at: i.expires_at }
    }
}

impl From<engine::Payee> for Payee {
    fn from(p: engine::Payee) -> Self {
        let kind = match p.kind {
            engine::PayeeKind::Invoice => PayeeKind::Invoice,
            engine::PayeeKind::Address => PayeeKind::Address,
            engine::PayeeKind::Lnurl => PayeeKind::Lnurl,
        };
        let fixed_amount = p.fixed_amount.map(|a| a.sats_up());
        // A fixed amount below a whole sat still has to fit its own range.
        let max = fixed_amount.unwrap_or(p.max.sats());
        Payee { ticket: p.ticket, kind, name: p.name, note: p.note, fixed_amount, min: p.min.sats_up(), max }
    }
}

impl From<engine::Quote> for Quote {
    fn from(q: engine::Quote) -> Self {
        Quote {
            amount: q.amount.sats_up(),
            max_fee: q.max_fee.sats_up(),
            short_by: q.short_by.sats_up(),
            left_after: q.left_after.sats(),
            twin_checking: q.twin_checking,
        }
    }
}

impl From<engine::PayOutcome> for PayOutcome {
    fn from(o: engine::PayOutcome) -> Self {
        match o {
            engine::PayOutcome::Paid { fee } => PayOutcome::Paid { fee: fee.sats_up() },
            engine::PayOutcome::Failed { reason } => PayOutcome::Failed { reason },
            engine::PayOutcome::Checking => PayOutcome::Checking,
        }
    }
}

impl From<engine::Payment> for Payment {
    fn from(p: engine::Payment) -> Self {
        Payment { tx_id: p.tx_id.to_string(), outcome: p.outcome.into() }
    }
}

impl From<engine::Prefs> for Prefs {
    fn from(p: engine::Prefs) -> Self {
        Prefs {
            lock_on_open: p.lock_on_open,
            ask_before_pay: p.ask_before_pay,
            hide_on_open: p.hide_on_open,
            baht_first: p.baht_first,
            notify: p.notify,
            theme: match p.theme { engine::Theme::System => Theme::System, engine::Theme::Light => Theme::Light, engine::Theme::Dark => Theme::Dark },
            language: match p.language { engine::Language::System => Language::System, engine::Language::Thai => Language::Thai, engine::Language::English => Language::English },
        }
    }
}

impl From<Prefs> for engine::Prefs {
    fn from(p: Prefs) -> Self {
        engine::Prefs {
            lock_on_open: p.lock_on_open,
            ask_before_pay: p.ask_before_pay,
            hide_on_open: p.hide_on_open,
            baht_first: p.baht_first,
            notify: p.notify,
            theme: match p.theme { Theme::System => engine::Theme::System, Theme::Light => engine::Theme::Light, Theme::Dark => engine::Theme::Dark },
            language: match p.language { Language::System => engine::Language::System, Language::Thai => engine::Language::Thai, Language::English => engine::Language::English },
        }
    }
}

impl From<engine::Income> for Income {
    fn from(i: engine::Income) -> Self {
        Income { pocket: i.pocket, amount: i.amount.sats() }
    }
}
