-- EburSeal audit log (C1). Applied by the database owner, after schema.sql.
-- Append-only, tamper-evident:
--   * each row is sealed in an HMAC-SHA256 chain by the application (key in the Elytron
--     credential store, never in the database): a modified, inserted or deleted row breaks
--     the chain (GET /api/audit/integrity, and a check at every start);
--   * the application account may only INSERT and SELECT: it can neither modify nor erase
--     its own traces, even if the application is compromised.
-- Personal data: none in clear. client_ref is an HMAC pseudonym of the IP address, actor is
-- an account login or a pseudonym of an unknown login (never a typed password).

CREATE TABLE audit_event (
    seq            BIGINT       PRIMARY KEY CHECK (seq >= 1),
    occurred_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    event_type     VARCHAR(40)  NOT NULL CHECK (event_type ~ '^[A-Z_]{3,40}$'),
    outcome        VARCHAR(10)  NOT NULL CHECK (outcome IN ('SUCCESS', 'FAILURE', 'DENIED')),
    actor          VARCHAR(64)  NOT NULL CHECK (actor ~ '^[A-Za-z0-9._:/@-]{1,64}$'),
    client_ref     VARCHAR(64)  CHECK (client_ref ~ '^[0-9a-f]{64}$'),
    correlation_id UUID         NOT NULL,
    target         VARCHAR(64)  CHECK (target ~ '^[A-Za-z0-9._:/@-]{1,64}$'),
    prev_hmac      VARCHAR(64)  NOT NULL CHECK (prev_hmac ~ '^[0-9a-f]{64}$'),
    hmac           VARCHAR(64)  NOT NULL UNIQUE CHECK (hmac ~ '^[0-9a-f]{64}$')
);

CREATE INDEX audit_event_correlation_idx ON audit_event (correlation_id);

GRANT SELECT, INSERT ON audit_event TO eburseal_app;
