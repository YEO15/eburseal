-- EburSeal: history of diplomas (Hibernate Envers). Applied once by the database owner,
-- after schema.sql. Hibernate only VALIDATES these tables (hbm2ddl=validate).
-- Every insert or update of a diploma writes, in the same transaction:
--   * one row in revinfo: when, who (subject of the verified token), which request;
--   * a full copy of the diploma row in diploma_aud (revtype 0 = created, 1 = modified).
-- The history is append-only for everyone, like audit_event (C1-5).

CREATE TABLE revinfo (
    rev             BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    rev_timestamp   BIGINT       NOT NULL CHECK (rev_timestamp > 0),
    actor           VARCHAR(64)  NOT NULL CHECK (actor ~ '^[A-Za-z0-9._:/@-]{1,64}$'),
    correlation_id  UUID         NOT NULL
);

CREATE INDEX revinfo_correlation_idx ON revinfo (correlation_id);

-- No foreign key to diploma: the history must outlive the row it describes.
CREATE TABLE diploma_aud (
    diploma_id   UUID         NOT NULL,
    rev          BIGINT       NOT NULL REFERENCES revinfo (rev),
    revtype      SMALLINT     NOT NULL CHECK (revtype IN (0, 1)),   -- 2 (deleted) impossible: no DELETE on diploma
    institution  VARCHAR(40)  NOT NULL CHECK (institution ~ '^[a-z0-9-]{2,40}$'),
    holder_ref   VARCHAR(64)  NOT NULL CHECK (holder_ref ~ '^[0-9a-f]{64}$'),
    title        VARCHAR(120) NOT NULL,
    issue_year   INTEGER      NOT NULL CHECK (issue_year BETWEEN 1950 AND 2100),
    kid          VARCHAR(64)  NOT NULL,
    signature    VARCHAR(86)  NOT NULL CHECK (signature ~ '^[A-Za-z0-9_-]{86}$'),
    issued_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked      BOOLEAN      NOT NULL,
    PRIMARY KEY (diploma_id, rev)
);

-- Append-only, whatever the account (even the owner needs an explicit DISABLE TRIGGER).
CREATE FUNCTION history_is_append_only() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % refused', TG_TABLE_NAME, TG_OP;
END;
$$;

CREATE TRIGGER revinfo_no_update_delete
    BEFORE UPDATE OR DELETE ON revinfo
    FOR EACH ROW EXECUTE FUNCTION history_is_append_only();
CREATE TRIGGER revinfo_no_truncate
    BEFORE TRUNCATE ON revinfo
    FOR EACH STATEMENT EXECUTE FUNCTION history_is_append_only();
CREATE TRIGGER diploma_aud_no_update_delete
    BEFORE UPDATE OR DELETE ON diploma_aud
    FOR EACH ROW EXECUTE FUNCTION history_is_append_only();
CREATE TRIGGER diploma_aud_no_truncate
    BEFORE TRUNCATE ON diploma_aud
    FOR EACH STATEMENT EXECUTE FUNCTION history_is_append_only();

-- Least privilege: the application can add and read history, nothing else.
-- The identity column needs no sequence grant (PostgreSQL does not check it for identity).
REVOKE ALL ON revinfo, diploma_aud FROM PUBLIC;
GRANT SELECT, INSERT ON revinfo, diploma_aud TO eburseal_app;