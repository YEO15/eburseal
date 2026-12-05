-- onboarding.sql — task 15: membership of an institution and activation of its first account.
-- Applied ONCE by the database owner (setup-db.sh in production, the CI job in tests), after
-- accounts.sql.
--
-- An institution's first account is never created with a password chosen by the platform
-- administrator: the administrator gets a one-time activation link, sends it through the
-- institution's official channel, and the person sets the password themselves. Only the
-- SHA-256 of the activation token is stored: a copy of this table does not allow to activate.

CREATE TABLE account_activation (
    login          VARCHAR(64)  PRIMARY KEY CHECK (login ~ '^[A-Za-z0-9._@-]{1,64}$'),
    role           VARCHAR(20)  NOT NULL CHECK (role IN ('INSTITUTION_ADMIN', 'ISSUER')),
    institution_id VARCHAR(40)  NOT NULL REFERENCES institution (institution_id),
    token_hash     BYTEA        NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    created_by     VARCHAR(64)  NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    expires_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT activation_login_not_decoy
        CHECK (lower(login) NOT IN ('admin', 'administrator', 'root', 'test', 'eburseal')),
    CONSTRAINT activation_expiry_bounded
        CHECK (expires_at > created_at AND expires_at <= created_at + interval '7 days')
);
CREATE UNIQUE INDEX account_activation_login_ci_idx ON account_activation (lower(login));

-- The application creates a pending activation and removes it once used or expired; it never
-- changes one (no UPDATE): a new link means a new row.
GRANT SELECT, INSERT, DELETE ON account_activation TO eburseal_app;
