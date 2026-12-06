-- institution-keys.sql — task 13: the keys of each institution, encrypted, in PostgreSQL.
-- Applied ONCE by the database owner (setup-db.sh in production, the CI job in tests), after
-- accounts.sql (table institution).
--
-- What is stored in clear: only what is public by nature (key id, institution, Ed25519 public
-- key). The private signing seed and the root of the watermark / fingerprint keys are stored
-- SEALED: AES-256-GCM under a key-encryption key that never touches the database (derived from
-- eburseal.keys.master, an Elytron encrypted secret). A copy of this table, a backup or a SQL
-- injection reveals no secret; each sealed value is bound to its row and column (GCM associated
-- data), so it cannot be moved to another institution or another use either.

CREATE TABLE institution_key (
    kid             VARCHAR(64)  PRIMARY KEY CHECK (kid ~ '^[a-z0-9-]{2,40}-[0-9]{8}(-[0-9]{1,3})?$'),
    institution_id  VARCHAR(40)  NOT NULL REFERENCES institution (institution_id),
    -- ACTIVE: signs new diplomas (one per institution); RETIRED: replaced by a newer key,
    -- still verifies the diplomas it signed (never deleted).
    status          VARCHAR(10)  NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'RETIRED')),
    public_key      BYTEA        NOT NULL CHECK (octet_length(public_key) = 32),
    -- 12-byte nonce + 32-byte secret + 16-byte GCM tag
    sealed_seed     BYTEA        NOT NULL CHECK (octet_length(sealed_seed) = 60),
    sealed_mark_key BYTEA        NOT NULL CHECK (octet_length(sealed_mark_key) = 60),
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    retired_at      TIMESTAMP WITH TIME ZONE,
    CONSTRAINT institution_key_retired_has_date CHECK ((status = 'RETIRED') = (retired_at IS NOT NULL))
);

-- At most one ACTIVE key per institution: no doubt about which key signs.
CREATE UNIQUE INDEX institution_key_one_active_idx ON institution_key (institution_id) WHERE status = 'ACTIVE';

-- Least privilege: the application reads keys, adds new ones (approval, rotation) and may only
-- retire a key. No DELETE (old diplomas must stay verifiable), no change of a key's material.
GRANT SELECT, INSERT ON institution_key TO eburseal_app;
GRANT UPDATE (status, retired_at) ON institution_key TO eburseal_app;
