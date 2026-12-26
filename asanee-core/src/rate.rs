use std::sync::Mutex;
use std::time::{Duration, Instant};

use serde_json::Value;
use url::Url;

use crate::http::{Deadlines, Http, authority};
use crate::{Error, Result};

const RATE_TTL: Duration = Duration::from_secs(30);
/// Per feed, so three dead feeds take about 12 seconds, not 45.
const RATE_TIMEOUT: Duration = Duration::from_secs(4);

/// A public BTC/THB price feed. None needs an API key.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RateFeed {
    CoinGecko,
    Bitkub,
    BinanceTh,
}

impl RateFeed {
    /// In the order they are tried.
    pub const ALL: [(RateFeed, &'static str); 3] = [
        (RateFeed::CoinGecko, "https://api.coingecko.com/api/v3/simple/price?ids=bitcoin&vs_currencies=thb"),
        (RateFeed::Bitkub, "https://api.bitkub.com/api/v3/market/ticker?sym=btc_thb"),
        (RateFeed::BinanceTh, "https://api.binance.th/api/v1/ticker/price?symbol=BTCTHB"),
    ];

    fn read(self, body: &Value) -> Option<f64> {
        let field = match self {
            RateFeed::CoinGecko => body.pointer("/bitcoin/thb"),
            RateFeed::Bitkub => body.pointer("/0/last"),
            RateFeed::BinanceTh => body.get("price"),
        }?;
        field.as_f64().or_else(|| field.as_str()?.parse().ok()).filter(|r| r.is_finite() && *r > 0.0)
    }
}

/// The BTC/THB rate from the first feed that answers, reused for 30 seconds. An older rate is never
/// used: when every feed fails, so does this.
pub struct RateSource {
    http: Http,
    feeds: Vec<(RateFeed, String)>,
    last: Mutex<Option<(f64, Instant)>>,
}

impl RateSource {
    pub fn new(feeds: Vec<(RateFeed, String)>) -> RateSource {
        let deadlines = Deadlines { connect: RATE_TIMEOUT, request: RATE_TIMEOUT, pay: RATE_TIMEOUT };
        RateSource { http: Http::new(deadlines), feeds, last: Mutex::new(None) }
    }

    /// Baht per bitcoin. When every feed fails, the error is the last feed's.
    pub fn btc_thb(&self) -> Result<f64> {
        if let Some((rate, at)) = *self.last.lock().unwrap()
            && at.elapsed() < RATE_TTL
        {
            return Ok(rate);
        }
        let mut failed = Error::Unreachable(String::new());
        for (feed, url) in &self.feeds {
            let url = Url::parse(url).expect("feed URLs are fixed");
            match self.http.get_public(&url).map(|r| feed.read(&r.json)) {
                Ok(Some(rate)) => {
                    *self.last.lock().unwrap() = Some((rate, Instant::now()));
                    return Ok(rate);
                }
                Ok(None) => failed = Error::Unreachable(authority(&url)),
                Err(e) => failed = e,
            }
        }
        Err(failed)
    }
}
