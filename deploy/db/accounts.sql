-- accounts.sql — task 14: accounts and institutions in PostgreSQL (replaces users.txt).
-- Applied ONCE by the database owner (setup-db.sh in production, the CI job in tests), after
-- schema.sql (which creates the eburseal_app role).
--
-- Every rule below is enforced by the database itself, whatever the account: even a
-- compromised application cannot create an account that breaks them.

-- An institution that may have staff accounts (and, from task 15, its own keys).
CREATE TABLE institution (
    institution_id VARCHAR(40)  PRIMARY KEY CHECK (institution_id ~ '^[a-z0-9-]{2,40}$'),
    name           VARCHAR(120) NOT NULL CHECK (char_length(name) BETWEEN 2 AND 120),
    -- PENDING: membership requested, not approved yet (task 15);
    -- SUSPENDED: its staff can no longer log in; its past diplomas stay verifiable.
    status         VARCHAR(10)  NOT NULL DEFAULT 'ACTIVE'
                   CHECK (status IN ('PENDING', 'ACTIVE', 'SUSPENDED')),
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);

CREATE TABLE account (
    login          VARCHAR(64)  PRIMARY KEY CHECK (login ~ '^[A-Za-z0-9._@-]{1,64}$'),
    role           VARCHAR(20)  NOT NULL
                   CHECK (role IN ('UTILISATEUR', 'ADMINISTRATEUR', 'AUDITEUR', 'ISSUER', 'INSTITUTION_ADMIN')),
    institution_id VARCHAR(40)  REFERENCES institution (institution_id),
    -- Argon2id(SHA3-224(password)) in PHC format: never a password, never another algorithm.
    password_hash  VARCHAR(200) NOT NULL
                   CHECK (password_hash ~ '^\$argon2id\$v=19\$m=[0-9]+,t=[0-9]+,p=[0-9]+\$[A-Za-z0-9+/]+\$[A-Za-z0-9+/]+$'),
    -- DISABLED instead of DELETE: the audit log keeps referring to the login.
    status         VARCHAR(10)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'DISABLED')),
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    -- Institution staff belong to exactly one institution; platform roles to none.
    CONSTRAINT account_institution_matches_role
        CHECK ((role IN ('ISSUER', 'INSTITUTION_ADMIN')) = (institution_id IS NOT NULL)),
    -- Decoy logins (intrusion detection, AuthResource.DECOY_LOGINS) can never be real accounts.
    CONSTRAINT account_login_not_decoy
        CHECK (lower(login) NOT IN ('admin', 'administrator', 'root', 'test', 'eburseal'))
);

-- "Alice" and "alice" cannot both exist (look-alike accounts).
CREATE UNIQUE INDEX account_login_ci_idx ON account (lower(login));
CREATE INDEX account_institution_idx ON account (institution_id);

-- Least privilege: the application reads accounts, creates them (tasks 15 and 16), and may
-- only change a status or a password hash. No DELETE, no change of login, role or institution.
GRANT SELECT, INSERT ON institution, account TO eburseal_app;
GRANT UPDATE (status, name) ON institution TO eburseal_app;
GRANT UPDATE (status, password_hash) ON account TO eburseal_app;
