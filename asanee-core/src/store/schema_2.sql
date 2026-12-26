-- The LNbits wallet being made for a pocket. A row that stays behind means its answer was lost: the wallet may exist.
CREATE TABLE wallet_attempt (
    account TEXT PRIMARY KEY REFERENCES account (id) ON DELETE CASCADE,
    name    TEXT NOT NULL,
    -- The wallets there were before it, by id, separated by spaces.
    known   TEXT NOT NULL
);
-- What the search for income did while nobody was looking. Never holds a credential or an amount.
CREATE TABLE journal (
    id   INTEGER PRIMARY KEY AUTOINCREMENT,
    at   INTEGER NOT NULL,
    what TEXT NOT NULL
);
