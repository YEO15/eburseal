-- issuance.sql — task 9: issuing a diploma (contract v5.2, section 1).
-- Applied ONCE by the database owner (setup-db.sh in production, the CI job in tests),
-- after schema.sql (which creates the diploma table).

-- One diploma per holder, title and year in an institution: a second request is a duplicate
-- (409 with Diploma-Id), not a second diploma. Enforced by the database too, so two requests
-- racing each other cannot both succeed. A revoked diploma does not count: an institution that
-- revoked a diploma issued by mistake can issue the corrected one.
CREATE UNIQUE INDEX diploma_one_per_holder_idx
    ON diploma (institution, holder_ref, title, issue_year)
    WHERE NOT revoked;

-- Every copy handed out (contract: Copy-Id, 64 random bits). The fingerprint of a copy will be
-- hidden in its page (task 4); this table says which diploma it belongs to and when it was made.
-- No personal data.
CREATE TABLE diploma_copy (
    copy_id     VARCHAR(16) PRIMARY KEY CHECK (copy_id ~ '^[0-9a-f]{16}$'),
    diploma_id  UUID        NOT NULL REFERENCES diploma (diploma_id),
    issued_at   TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX diploma_copy_diploma_idx ON diploma_copy (diploma_id);

-- Append-only: a copy handed out can never be erased or changed afterwards.
CREATE FUNCTION diploma_copy_is_append_only() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'diploma_copy is append-only: % refused', TG_OP;
END;
$$;
CREATE TRIGGER diploma_copy_no_update_delete
    BEFORE UPDATE OR DELETE ON diploma_copy
    FOR EACH ROW EXECUTE FUNCTION diploma_copy_is_append_only();
CREATE TRIGGER diploma_copy_no_truncate
    BEFORE TRUNCATE ON diploma_copy
    FOR EACH STATEMENT EXECUTE FUNCTION diploma_copy_is_append_only();

-- Least privilege: the application can add and read copies, nothing else.
REVOKE ALL ON diploma_copy FROM PUBLIC;
GRANT SELECT, INSERT ON diploma_copy TO eburseal_app;