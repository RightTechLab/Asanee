CREATE TABLE account (
    seq             INTEGER PRIMARY KEY AUTOINCREMENT,
    id              TEXT NOT NULL UNIQUE,
    name            TEXT NOT NULL,
    backend         TEXT NOT NULL CHECK (backend IN ('lnbits', 'nwc')),
    url             TEXT NOT NULL,
    host            TEXT NOT NULL,
    address_domain  TEXT,
    total           INTEGER NOT NULL,
    epoch           INTEGER NOT NULL DEFAULT 0,
    refreshed_at    INTEGER,
    session_expired INTEGER NOT NULL DEFAULT 0,
    active          INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE pocket (
    seq          INTEGER PRIMARY KEY AUTOINCREMENT,
    account      TEXT NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    id           TEXT NOT NULL,
    name         TEXT NOT NULL,
    goal         INTEGER NOT NULL,
    icon         TEXT NOT NULL,
    color        INTEGER NOT NULL,
    address_name TEXT,
    balance      INTEGER NOT NULL,
    UNIQUE (account, id)
);
CREATE TABLE tx (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    account      TEXT NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    kind         TEXT NOT NULL CHECK (kind IN ('in', 'out', 'move')),
    state        TEXT NOT NULL CHECK (state IN ('reserved', 'checking', 'settled', 'failed')),
    payment_hash TEXT,
    pocket       TEXT NOT NULL,
    to_pocket    TEXT,
    title        TEXT NOT NULL,
    payee        TEXT NOT NULL DEFAULT '',
    amount       INTEGER NOT NULL CHECK (amount >= 0),
    fee          INTEGER NOT NULL CHECK (fee >= 0),
    at           INTEGER NOT NULL,
    expires_at   INTEGER NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX tx_sent ON tx (account, payment_hash) WHERE kind <> 'in' AND state <> 'failed';
CREATE UNIQUE INDEX tx_received ON tx (account, payment_hash) WHERE kind = 'in';
CREATE INDEX tx_at ON tx (account, at);
CREATE TABLE invoice (
    account      TEXT NOT NULL REFERENCES account (id) ON DELETE CASCADE,
    payment_hash TEXT NOT NULL,
    pocket       TEXT NOT NULL,
    amount       INTEGER NOT NULL,
    expires_at   INTEGER NOT NULL,
    state        TEXT NOT NULL DEFAULT 'open' CHECK (state IN ('open', 'paid', 'closed')),
    PRIMARY KEY (account, payment_hash)
);
-- Payments of disconnected accounts, so that another account does not pay them again.
CREATE TABLE sent_before (payment_hash TEXT PRIMARY KEY);
CREATE TABLE pref (key TEXT PRIMARY KEY, value INTEGER NOT NULL);
