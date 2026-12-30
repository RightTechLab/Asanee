//! Connecting accounts: the LNbits login, the import that follows it, and NWC links.

use super::{Engine, link_key, token_key, wallet_key};
use crate::http::authority;
use crate::lnbits::{Challenge, Lnbits, LoggedIn, RemoteWallet, server_url, token_id};
use crate::money::Msat;
use crate::nwc::Link;
use crate::secret::Secret;
use crate::store::{Account, Backend, LOOSE, Pocket};
use crate::{Error, Result, random_id};

/// The design's icon keys, dealt out to imported wallets in turn.
const ICONS: [&str; 12] = ["bag", "case", "home", "brolly", "gift", "cup", "heart", "book", "car", "leaf", "phone", "bowl"];
const COLORS: u32 = 8;

/// A login between the password and the import. The password lives here and nowhere else.
pub(super) struct Login {
    ticket: String,
    server: url::Url,
    password: Option<Secret>,
    stage: Stage,
}

enum Stage {
    NeedsCode(Challenge),
    Ready(Secret),
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum LoginStep {
    NeedsCode { ticket: String },
    Ready { ticket: String },
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ImportWallet {
    pub id: String,
    pub name: String,
    pub balance: Msat,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ImportPreview {
    pub main: ImportWallet,
    pub others: Vec<ImportWallet>,
}

impl Engine {
    fn server(&self, typed: &str) -> Result<Lnbits<'_>> {
        let base = server_url(typed).ok_or_else(|| Error::Unreachable(typed.trim().to_string()))?;
        Ok(Lnbits { http: &self.http, base })
    }

    pub fn check_server(&self, typed: &str) -> Result<String> {
        let api = self.server(typed)?;
        api.check()?;
        Ok(api.base.as_str().trim_end_matches('/').to_string())
    }

    pub fn login(&self, server: &str, username: &str, password: Secret) -> Result<LoginStep> {
        let api = self.server(server)?;
        let ticket = random_id();
        let (stage, step) = match api.login(username.trim(), &password)? {
            LoggedIn::Token(token) => (Stage::Ready(token), LoginStep::Ready { ticket: ticket.clone() }),
            LoggedIn::NeedsCode(challenge) => (Stage::NeedsCode(challenge), LoginStep::NeedsCode { ticket: ticket.clone() }),
        };
        *self.login.lock().unwrap() = Some(Login { ticket, server: api.base, password: Some(password), stage });
        Ok(step)
    }

    pub fn submit_code(&self, ticket: &str, code: &str) -> Result<()> {
        let mut current = self.login.lock().unwrap();
        let login = current.as_mut().filter(|l| l.ticket == ticket).ok_or(Error::CodeExpired)?;
        let Stage::NeedsCode(challenge) = &mut login.stage else { return Ok(()) };
        let api = Lnbits { http: &self.http, base: login.server.clone() };
        match api.verify_code(challenge, code) {
            Ok(token) => login.stage = Stage::Ready(token),
            Err(Error::CodeExpired) => {
                *current = None;
                return Err(Error::CodeExpired);
            }
            Err(e) => return Err(e),
        }
        Ok(())
    }

    pub fn use_token(&self, server: &str, token: Secret) -> Result<String> {
        let api = self.server(server)?;
        let token = Secret::new(token.expose().trim());
        // A line break would end the header the token is sent in.
        if token.expose().is_empty() || !token.expose().chars().all(|c| c.is_ascii_graphic()) {
            return Err(Error::TokenRefused);
        }
        api.wallets(&token).map_err(refused)?;
        let ticket = random_id();
        *self.login.lock().unwrap() = Some(Login { ticket: ticket.clone(), server: api.base, password: None, stage: Stage::Ready(token) });
        Ok(ticket)
    }

    /// The server, the session token and the password of a login that is through.
    fn ready(&self, ticket: &str) -> Result<(Lnbits<'_>, Secret, Option<Secret>)> {
        let current = self.login.lock().unwrap();
        let login = current.as_ref().filter(|l| l.ticket == ticket).ok_or(Error::CodeExpired)?;
        let Stage::Ready(token) = &login.stage else { return Err(Error::WrongCode) };
        Ok((Lnbits { http: &self.http, base: login.server.clone() }, token.clone(), login.password.clone()))
    }

    /// Ends the login, and with it the password. For a login that is through, or that the user gave up.
    pub fn end_login(&self, ticket: &str) {
        self.login.lock().unwrap().take_if(|l| l.ticket == ticket);
    }

    pub fn import_preview(&self, ticket: &str) -> Result<ImportPreview> {
        let (api, token, _) = self.ready(ticket)?;
        let mut wallets = api.wallets(&token).map_err(refused)?.into_iter().map(|w| ImportWallet { id: w.id, name: w.name, balance: w.balance });
        let main = wallets.next().ok_or(Error::Unsupported("the account has no wallet"))?;
        Ok(ImportPreview { main, others: wallets.collect() })
    }

    pub fn finish_import(&self, ticket: &str, chosen: &[String]) -> Result<Account> {
        let (api, session, password) = self.ready(ticket)?;
        let mut wallets = api.wallets(&session).map_err(refused)?.into_iter();
        let main = wallets.next().ok_or(Error::Unsupported("the account has no wallet"))?;
        // A wallet's id is only what its server claims. Taking over another server's account would send that server's
        // keys here.
        if let Ok(known) = self.store().account(&main.id)
            && (known.backend != Backend::Lnbits || known.url != api.base.as_str())
        {
            return Err(Error::ConnectedElsewhere(known.host));
        }
        let address_domain = address_domain(&api, &main, &session);
        let wallets: Vec<RemoteWallet> = wallets.filter(|w| chosen.contains(&w.id)).collect();
        let pockets: Vec<Pocket> = wallets
            .iter()
            .enumerate()
            .map(|(i, w)| Pocket {
                id: w.id.clone(),
                name: w.name.clone(),
                goal: 0,
                icon: ICONS[i % ICONS.len()].into(),
                color: i as u32 % COLORS,
                address_name: api.addresses(&w.key).ok().and_then(|a| a.into_iter().next()).map(|(_, name)| name),
                balance: w.balance,
            })
            .collect();
        let account = Account {
            id: main.id,
            name: main.name,
            backend: Backend::Lnbits,
            url: api.base.to_string(),
            host: authority(&api.base),
            address_domain,
            total: main.balance,
            refreshed_at: None,
            session_expired: false,
            active: true,
        };
        self.keep_token(&account, &lasting_token(&api, &session, password.as_ref()))?;
        self.secrets.put(&wallet_key(&account.id, LOOSE), &main.key);
        for w in &wallets {
            self.secrets.put(&wallet_key(&account.id, &w.id), &w.key);
        }
        self.store().connect(&account, &pockets)?;
        self.end_login(ticket);
        self.cancel_leftovers(&account, &api, &session, password.as_ref());
        self.store().account(&account.id)
    }

    /// Puts a token in place of the account's last one, which is left to [`Engine::cancel_leftovers`].
    fn keep_token(&self, account: &Account, token: &Secret) -> Result<()> {
        let new = token_id(token);
        let mut store = self.store();
        if let Some(old) = self.secrets.get(&token_key(&account.id)).and_then(|t| token_id(&t)).filter(|old| Some(old) != new.as_ref()) {
            store.add_leftover_token(&account.id, &account.url, &old)?;
        }
        // A token that was forgotten and pasted again is in use.
        if let Some(new) = new {
            store.forget_leftover_token(&account.id, &account.url, &new)?;
        }
        self.secrets.put(&token_key(&account.id), token);
        Ok(())
    }

    /// Cancels the tokens this phone no longer has, on the server that made them. LNbits asks for the password, so only a
    /// login can do it. What fails is left for the next one: the account works without it.
    fn cancel_leftovers(&self, account: &Account, api: &Lnbits, session: &Secret, password: Option<&Secret>) {
        let Some(password) = password else { return };
        let left = self.store().leftover_tokens(&account.id, &account.url).unwrap_or_default();
        if left.is_empty() || api.revoke_tokens(session, password, &left).is_err() {
            return;
        }
        let mut store = self.store();
        for id in left {
            let _ = store.forget_leftover_token(&account.id, &account.url, &id);
        }
    }

    /// The ticket must be a login to the same LNbits account.
    pub fn renew_session(&self, account: &str, ticket: &str) -> Result<()> {
        let account = self.store().account(account)?;
        let (api, session, password) = self.ready(ticket)?;
        let wallets = api.wallets(&session).map_err(refused)?;
        let main = wallets.iter().find(|w| w.id == account.id).filter(|_| account.url == api.base.as_str()).ok_or(Error::TokenRefused)?;
        let address_domain = address_domain(&api, main, &session);
        self.secrets.put(&wallet_key(&account.id, LOOSE), &main.key);
        let pockets = self.store().pockets(&account.id)?;
        for pocket in pockets {
            if let Some(w) = wallets.iter().find(|w| w.id == pocket.id) {
                self.secrets.put(&wallet_key(&account.id, &w.id), &w.key);
            }
        }
        self.keep_token(&account, &lasting_token(&api, &session, password.as_ref()))?;
        self.end_login(ticket);
        self.cancel_leftovers(&account, &api, &session, password.as_ref());
        let mut store = self.store();
        store.set_address_domain(&account.id, address_domain.as_deref())?;
        store.set_session_expired(&account.id, false)
    }

    pub fn connect_nwc(&self, link: Secret) -> Result<Account> {
        let (parsed, alias, total) = self.try_link(&link)?;
        let account = Account {
            id: parsed.id(),
            name: alias.unwrap_or_else(|| parsed.host()),
            backend: Backend::Nwc,
            url: String::new(),
            host: parsed.host(),
            address_domain: None,
            total,
            refreshed_at: None,
            session_expired: false,
            active: true,
        };
        self.secrets.put(&link_key(&account.id), &link);
        self.store().connect(&account, &[])?;
        self.store().account(&account.id)
    }

    pub fn renew_nwc(&self, account: &str, link: Secret) -> Result<()> {
        let account = self.store().account(account)?;
        if account.backend != Backend::Nwc {
            return Err(Error::Unsupported("not an NWC account"));
        }
        self.try_link(&link)?;
        self.secrets.put(&link_key(&account.id), &link);
        self.store().set_session_expired(&account.id, false)
    }

    fn try_link(&self, link: &Secret) -> Result<(Link, Option<String>, Msat)> {
        let parsed = Link::parse(link)?;
        let unauthorized = |e| if e == Error::SessionExpired { Error::BadConnectionLink } else { e };
        let mut session = parsed.open(self.http.deadlines)?;
        let alias = session.alias().map_err(unauthorized)?;
        let total = session.balance().map_err(unauthorized)?;
        Ok((parsed, alias, total))
    }
}

fn refused(e: Error) -> Error {
    if e == Error::SessionExpired { Error::TokenRefused } else { e }
}

/// The domain of new addresses, after turning the extension on when this login is allowed to.
fn address_domain(api: &Lnbits, main: &RemoteWallet, session: &Secret) -> Option<String> {
    let works = || api.addresses(&main.key).is_ok();
    (works() || (api.enable_addresses(session).is_ok() && works())).then(|| authority(&api.base))
}

/// Trades the login for a token that lasts and can do less. Without a password, or on a server
/// that refuses, the login's own token has to do.
fn lasting_token(api: &Lnbits, session: &Secret, password: Option<&Secret>) -> Secret {
    password.and_then(|p| api.mint_token(session, p).ok()).unwrap_or_else(|| session.clone())
}
