-- EburSeal: revocation of a diploma (task 11, contract v5.2 section 5). Applied once by the
-- database owner, after schema.sql, history.sql and issuance.sql.
--
-- revoked_at: when the diploma was revoked; set together with "revoked", never before, never after.
-- The database itself enforces it, whatever the account (even a compromised application):
--   * revoked and revoked_at go together (CHECK);
--   * a revocation is final: "revoked" never goes back to false and revoked_at never changes.

ALTER TABLE diploma ADD COLUMN revoked_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE diploma ADD CONSTRAINT diploma_revoked_at_check
    CHECK (revoked = (revoked_at IS NOT NULL));

-- Envers copies every column of the row into the history (validated by Hibernate).
ALTER TABLE diploma_aud ADD COLUMN revoked_at TIMESTAMP WITH TIME ZONE;

-- Replaces the rule of schema.sql: it now also protects the date of the revocation.
CREATE OR REPLACE FUNCTION diploma_revocation_is_final() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.revoked AND (NOT NEW.revoked OR NEW.revoked_at IS DISTINCT FROM OLD.revoked_at) THEN
        RAISE EXCEPTION 'a revoked diploma cannot be restored or re-dated';
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER diploma_revocation_is_final ON diploma;
CREATE TRIGGER diploma_revocation_is_final
    BEFORE UPDATE OF revoked, revoked_at ON diploma
    FOR EACH ROW EXECUTE FUNCTION diploma_revocation_is_final();

-- Least privilege: the application may now change "revoked" and its date, nothing else.
GRANT UPDATE (revoked_at) ON diploma TO eburseal_app;