-- EburSeal database schema (B2).
-- Applied once by the database owner, NEVER by the application:
-- the application account has no right to create, alter or drop anything.

CREATE TABLE diploma (
    diploma_id   UUID         PRIMARY KEY,
    institution  VARCHAR(40)  NOT NULL CHECK (institution ~ '^[a-z0-9-]{2,40}$'),
    holder_ref   VARCHAR(64)  NOT NULL CHECK (holder_ref ~ '^[0-9a-f]{64}$'),
    title        VARCHAR(120) NOT NULL,
    issue_year   INTEGER      NOT NULL CHECK (issue_year BETWEEN 1950 AND 2100),
    kid          VARCHAR(64)  NOT NULL,
    signature    VARCHAR(86)  NOT NULL CHECK (signature ~ '^[A-Za-z0-9_-]{86}$'),
    issued_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked      BOOLEAN      NOT NULL DEFAULT FALSE
);

-- Every read is filtered by institution (anti-IDOR): index it.
CREATE INDEX diploma_institution_idx ON diploma (institution);

-- A revocation is final: "revoked" may go from false to true, never back.
-- Enforced by the database itself, whatever the account (even a compromised application).
CREATE FUNCTION diploma_revocation_is_final() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.revoked AND NOT NEW.revoked THEN
        RAISE EXCEPTION 'a revoked diploma cannot be restored';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER diploma_revocation_is_final
    BEFORE UPDATE OF revoked ON diploma
    FOR EACH ROW EXECUTE FUNCTION diploma_revocation_is_final();

-- Least privilege: the application can read and add diplomas, and only change "revoked".
-- No DELETE (a diploma is never erased, only revoked), no DDL.
-- The account password is set separately, never in this file:
--   production: psql, then \password eburseal_app (prompted, never on a command line);
--   CI: random masked value sent through stdin.
CREATE ROLE eburseal_app LOGIN;
GRANT SELECT, INSERT ON diploma TO eburseal_app;
GRANT UPDATE (revoked) ON diploma TO eburseal_app;