//! The only HTTP code. Every request has a deadline, and the errors say whether the request can have
//! reached the server, because a payment that may have been sent must never count as failed.

use std::time::Duration;

use serde_json::Value;
use url::{Host, Url};

use crate::Error;

/// How long the app waits for a service.
#[derive(Clone, Copy, Debug)]
pub struct Deadlines {
    pub connect: Duration,
    pub request: Duration,
    /// A server may hold the answer to a payment while the payment looks for a route.
    pub pay: Duration,
}

impl Default for Deadlines {
    fn default() -> Deadlines {
        Deadlines { connect: Duration::from_secs(5), request: Duration::from_secs(15), pay: Duration::from_secs(60) }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum HttpError {
    /// No connection was made, so the server has not seen the request.
    NotSent { host: String },
    /// The server may have acted on the request.
    NoAnswer { host: String },
}

impl From<HttpError> for Error {
    fn from(e: HttpError) -> Error {
        let (HttpError::NotSent { host } | HttpError::NoAnswer { host }) = e;
        Error::Unreachable(host)
    }
}

pub struct Reply {
    pub status: u16,
    /// `Null` when the body is not JSON.
    pub json: Value,
    pub cookies: Vec<String>,
    location: Option<String>,
}

pub struct Http {
    /// Keeps connections. Only for GET, which is safe to repeat when a kept connection turns out dead.
    reads: ureq::Agent,
    /// A new connection each time, so a connection error proves that nothing was sent.
    writes: ureq::Agent,
    pub deadlines: Deadlines,
}

impl Http {
    pub fn new(deadlines: Deadlines) -> Http {
        // No redirects: ureq would carry the X-Api-Key header along to the other host.
        let agent = || ureq::AgentBuilder::new().redirects(0).timeout_connect(deadlines.connect);
        Http { reads: agent().build(), writes: agent().max_idle_connections(0).build(), deadlines }
    }

    pub fn send(&self, method: &str, url: &Url, headers: &[(&str, &str)], body: Option<&Value>, deadline: Duration) -> Result<Reply, HttpError> {
        let host = authority(url);
        let agent = if method == "GET" { &self.reads } else { &self.writes };
        let mut request = agent.request_url(method, url).timeout(deadline).set("Accept", "application/json");
        for (name, value) in headers {
            request = request.set(name, value);
        }
        let sent = match body {
            Some(json) => request.send_json(json),
            None => request.call(),
        };
        let response = match sent {
            Ok(r) | Err(ureq::Error::Status(_, r)) => r,
            Err(ureq::Error::Transport(t)) => {
                let unsent = matches!(t.kind(), ureq::ErrorKind::ConnectionFailed | ureq::ErrorKind::Dns);
                return Err(if unsent { HttpError::NotSent { host } } else { HttpError::NoAnswer { host } });
            }
        };
        let status = response.status();
        let cookies = response.all("set-cookie").into_iter().map(str::to_string).collect();
        let location = response.header("location").map(str::to_string);
        let text = response.into_string().map_err(|_| HttpError::NoAnswer { host })?;
        Ok(Reply { status, json: serde_json::from_str(&text).unwrap_or(Value::Null), cookies, location })
    }

    /// A GET without credentials, which may follow redirects.
    pub fn get_public(&self, url: &Url) -> crate::Result<Reply> {
        let mut url = url.clone();
        for _ in 0..4 {
            let reply = self.send("GET", &url, &[], None, self.deadlines.request)?;
            let Some(next) = reply.location.as_ref().filter(|_| (300..400).contains(&reply.status)) else {
                return Ok(reply);
            };
            url = url.join(next).ok().filter(|u| is_secure(u, "https")).ok_or(Error::NotPayable)?;
        }
        Err(Error::Unreachable(authority(&url)))
    }
}

/// `scheme` is the TLS one, `https` or `wss`. Without TLS only this machine is allowed, for tests.
pub fn is_secure(url: &Url, scheme: &str) -> bool {
    let this_machine = match url.host() {
        Some(Host::Domain(d)) => d == "localhost",
        Some(Host::Ipv4(ip)) => ip.is_loopback(),
        Some(Host::Ipv6(ip)) => ip.is_loopback(),
        None => false,
    };
    url.scheme() == scheme || (this_machine && Some(url.scheme()) == scheme.strip_suffix('s'))
}

/// The host, with the port when it is not the usual one.
pub fn authority(url: &Url) -> String {
    let host = url.host_str().unwrap_or_default();
    url.port().map_or_else(|| host.to_string(), |port| format!("{host}:{port}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn plain_text_is_only_for_this_machine() {
        let secure = |u: &str, s: &str| is_secure(&Url::parse(u).unwrap(), s);
        assert!(secure("https://a.example", "https") && secure("http://127.0.0.1:80", "https") && secure("ws://[::1]:7000", "wss"));
        for evil in ["http://a.example", "http://localhost.evil.example", "http://localhost:80@evil.example", "ftp://127.0.0.1"] {
            assert!(!secure(evil, "https"), "{evil}");
        }
        assert!(!secure("ws://relay.example", "wss"));
    }
}
