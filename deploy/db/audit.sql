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

-- C1-5: append-only enforced by the database itself, whatever the account. Even the table
-- owner cannot UPDATE, DELETE or TRUNCATE an entry without first disabling these triggers
-- (an explicit, privileged act); and if someone does, the HMAC chain still reveals it.
CREATE FUNCTION audit_event_is_append_only() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'audit_event is append-only: % refused', TG_OP;
END;
$$;

CREATE TRIGGER audit_event_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION audit_event_is_append_only();

CREATE TRIGGER audit_event_no_truncate
    BEFORE TRUNCATE ON audit_event
    FOR EACH STATEMENT EXECUTE FUNCTION audit_event_is_append_only();

-- Least privilege: nothing for anybody by default, then read and append only for the
-- application (no UPDATE, no DELETE, no TRUNCATE, no DDL).
REVOKE ALL ON audit_event FROM PUBLIC;
GRANT SELECT, INSERT ON audit_event TO eburseal_app;
