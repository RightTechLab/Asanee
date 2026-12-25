/// What can go wrong, as the UI tells it apart. `Service` carries the service's own words; nothing
/// here ever carries a credential.
#[derive(Debug, Clone, PartialEq, thiserror::Error)]
pub enum Error {
    #[error("cannot reach {0}")]
    Unreachable(String),
    #[error("wrong username or password")]
    WrongPassword,
    #[error("wrong code")]
    WrongCode,
    #[error("the login expired")]
    CodeExpired,
    #[error("two-factor login is not set up")]
    TwoFactorNotSetUp,
    #[error("the access token was refused")]
    TokenRefused,
    #[error("not a wallet connection link")]
    BadConnectionLink,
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
    #[error("a payment is being checked or was already made")]
    AlreadyPaid,
    #[error("not supported: {0}")]
    Unsupported(&'static str),
    #[error("{0}")]
    Service(String),
    /// The words of whoever is being paid, never to be mistaken for the user's own service.
    #[error("the payee says: {0}")]
    Payee(String),
    #[error("this account is already connected through {0}")]
    ConnectedElsewhere(String),
    /// Unix seconds.
    #[error("an unpaid invoice of this pocket is valid until {until}")]
    AwaitingPayment { until: i64 },
    #[error("database: {0}")]
    Database(String),
}

pub type Result<T> = std::result::Result<T, Error>;

impl From<rusqlite::Error> for Error {
    fn from(e: rusqlite::Error) -> Error {
        Error::Database(e.to_string())
    }
}
