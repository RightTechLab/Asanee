-- Access tokens this phone forgot that may still work on their server, which cancels one only for the password. Holds the
-- ids LNbits lists them by, never the tokens. Outlives the account: that is what it is for.
CREATE TABLE leftover_token (
    account TEXT NOT NULL,
    url     TEXT NOT NULL,
    id      TEXT NOT NULL,
    PRIMARY KEY (account, url, id)
);
