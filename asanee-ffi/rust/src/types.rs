/// The pocket id of money that is in the account but in no pocket.
#[uniffi::export]
pub fn loose_id() -> String {
    "loose".into()
}

#[derive(Debug, Clone, PartialEq, thiserror::Error, uniffi::Error)]
pub enum AsaneeError {
    #[error("cannot reach {host}")]
    Unreachable { host: String },
    #[error("wrong username or password")]
    WrongPassword,
    #[error("wrong code")]
    WrongCode,
    /// The login took too long between the password and the code: start again from the password.
    #[error("the login expired")]
    CodeExpired,
    /// The server demands 2FA and this account has not set it up. The user does that on the LNbits site.
    #[error("two-factor login is not set up")]
    TwoFactorNotSetUp,
    #[error("the access token was refused")]
    TokenRefused,
    #[error("not a wallet connection link")]
    BadConnectionLink,
    /// The stored credential no longer works: the user must connect this account again.
    #[error("the connection expired")]
    SessionExpired,
    #[error("the address name is taken")]
    AddressTaken,
    #[error("the pocket is short by {short_by} sats")]
    Insufficient { short_by: i64 },
    #[error("the amount must be between {min} and {max} sats")]
    OutOfRange { min: i64, max: i64 },
    #[error("not something that can be paid")]
    NotPayable,
    #[error("the invoice has expired")]
    InvoiceExpired,
    /// Refused because a payment to the same invoice is unresolved or already settled.
    #[error("this invoice was already paid or is being checked")]
    AlreadyPaid,
    #[error("not supported: {reason}")]
    Unsupported { reason: String },
    #[error("{reason}")]
    Service { reason: String },
    /// What the payee's server said. Not the user's own service, so it must not be shown as that.
    #[error("the payee says: {reason}")]
    Payee { reason: String },
    /// Another server claims an account that is already here. It has to be disconnected first.
    #[error("already connected through {host}")]
    ConnectedElsewhere { host: String },
    /// The pocket has an invoice that can still be paid until this Unix time.
    #[error("an invoice is open until {until}")]
    AwaitingPayment { until: i64 },
    #[error("database: {reason}")]
    Database { reason: String },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Backend {
    Lnbits,
    Nwc,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Account {
    pub id: String,
    pub name: String,
    pub backend: Backend,
    /// The LNbits host or the NWC relay host.
    pub host: String,
    /// The last known total.
    pub total: i64,
    pub active: bool,
}

/// A login in progress. `ticket` names it in the calls that follow; it lives in memory only.
#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum LoginStep {
    NeedsCode { ticket: String },
    Ready { ticket: String },
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ImportWallet {
    pub id: String,
    pub name: String,
    pub balance: i64,
}

/// `main` becomes the account's loose money. `others` may each become a pocket.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ImportPreview {
    pub main: ImportWallet,
    pub others: Vec<ImportWallet>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Pocket {
    pub id: String,
    pub name: String,
    pub balance: i64,
    /// 0 when no goal is set.
    pub goal: i64,
    /// An icon key from the design: bag, case, home, brolly, gift, cup, heart, book, car, leaf, phone, bowl.
    pub icon: String,
    /// Index into the design's eight pocket colours.
    pub color: u32,
    /// `trip@example.com`. Always `None` on an NWC account.
    pub address: Option<String>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct PocketDraft {
    pub name: String,
    pub goal: i64,
    pub icon: String,
    pub color: u32,
    /// The part before `@`. `None` removes or skips the address. Must be `None` on an NWC account.
    pub address_name: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum AddressCheck {
    Free,
    Taken,
    /// Characters the server would refuse.
    Invalid,
    /// The server did not answer.
    Unknown,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum TxKind {
    In,
    Out,
    Move,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum TxState {
    Settled,
    /// Sent, and the outcome is not known yet. The money stays reserved.
    Checking,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Tx {
    pub id: String,
    pub kind: TxKind,
    pub state: TxState,
    /// The pocket the money left or arrived in, or the source of a move.
    pub pocket: String,
    /// The destination of a move.
    pub to_pocket: Option<String>,
    pub title: String,
    pub amount: i64,
    pub fee: i64,
    /// Unix seconds.
    pub at: i64,
}

/// `loose` plus every pocket's balance always equals `total`.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Snapshot {
    pub account: Account,
    /// The domain after `@` for new addresses. `None`: this account has no Lightning addresses.
    pub address_domain: Option<String>,
    pub total: i64,
    pub loose: i64,
    pub pockets: Vec<Pocket>,
    /// Payments whose outcome is unknown.
    pub checking: Vec<Tx>,
    /// Unix seconds of the last successful refresh; `None` before the first.
    pub refreshed_at: Option<i64>,
    pub session_expired: bool,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct HistoryFilter {
    pub year: i32,
    pub month: u32,
    pub pocket: Option<String>,
    pub kind: Option<TxKind>,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct History {
    /// Newest first, in Bangkok time months.
    pub txs: Vec<Tx>,
    /// Sums over the pocket filter, ignoring the kind filter. Moves count in neither.
    pub money_in: i64,
    pub money_out: i64,
    pub has_older: bool,
    pub has_newer: bool,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Invoice {
    pub bolt11: String,
    pub payment_hash: String,
    pub amount: i64,
    pub expires_at: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum PayeeKind {
    Invoice,
    Address,
    Lnurl,
}

/// What a scan or a paste turned out to be. `ticket` names it in `quote` and `pay`.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Payee {
    pub ticket: String,
    pub kind: PayeeKind,
    pub name: String,
    pub note: Option<String>,
    /// Set when the invoice fixes the amount.
    pub fixed_amount: Option<i64>,
    pub min: i64,
    pub max: i64,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Quote {
    pub amount: i64,
    pub max_fee: i64,
    /// 0 when the pocket covers the amount and the fee.
    pub short_by: i64,
    pub left_after: i64,
    /// Another payment for the same amount to the same payee is still being checked.
    pub twin_checking: bool,
}

#[derive(Debug, Clone, PartialEq, uniffi::Enum)]
pub enum PayOutcome {
    Paid { fee: i64 },
    /// Certain: no money left the pocket.
    Failed { reason: String },
    /// Not known yet. Never offer to pay again from this state.
    Checking,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Payment {
    pub tx_id: String,
    pub outcome: PayOutcome,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Prefs {
    pub lock_on_open: bool,
    pub ask_before_pay: bool,
    pub hide_on_open: bool,
    pub baht_first: bool,
    pub notify: bool,
    pub theme: Theme,
    pub language: Language,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Theme {
    /// The phone's own.
    System,
    Light,
    Dark,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Language {
    /// Thai on a Thai phone, English on any other.
    System,
    Thai,
    English,
}

/// Money that came in. `pocket` is its name, or null for the loose money.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Income {
    pub pocket: Option<String>,
    pub amount: i64,
}

/// `size * size` modules, row by row, without a quiet zone.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct Qr {
    pub size: u32,
    pub dark: Vec<bool>,
}
