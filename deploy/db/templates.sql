-- templates.sql — task 21: each institution's diploma template, filled in by EburSeal.
-- Applied ONCE by the database owner (setup-db.sh in production, the CI job in tests),
-- after accounts.sql (which creates the institution table).
--
-- The template holds no personal data: names are written on the page at issuance and never stored.

CREATE TABLE diploma_template (
    institution_id VARCHAR(40) PRIMARY KEY REFERENCES institution (institution_id),
    -- The background, as a lossless PNG at 300 dpi (a PDF is rasterized at upload).
    background     BYTEA       NOT NULL CHECK (octet_length(background) BETWEEN 100 AND 41943040),
    -- SHA-256 of the background: names the exact version a diploma was filled in from.
    background_sha256 BYTEA    NOT NULL CHECK (octet_length(background_sha256) = 32),
    width          INTEGER     NOT NULL CHECK (width BETWEEN 256 AND 10000),
    height         INTEGER     NOT NULL CHECK (height BETWEEN 256 AND 10000),
    -- Where each field goes (TemplateLayout, strict JSON, read again at each use).
    layout         TEXT        NOT NULL CHECK (octet_length(layout) <= 4096),
    updated_by     VARCHAR(64) NOT NULL CHECK (updated_by ~ '^[A-Za-z0-9._@-]{1,64}$'),
    updated_at     TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT template_pixels_bounded CHECK (width::bigint * height <= 40000000)
);

-- Least privilege: one template per institution, replaced in place, never deleted by the application.
GRANT SELECT, INSERT ON diploma_template TO eburseal_app;
GRANT UPDATE (background, background_sha256, width, height, layout, updated_by, updated_at)
    ON diploma_template TO eburseal_app;

-- History of every version, written in the same transaction as the change: who changed what, when,
-- and the fingerprint of the background (the backgrounds themselves are not kept twice).
-- Append-only, whatever the account, like the diploma history (history.sql, applied before).
CREATE TABLE template_version (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    institution_id    VARCHAR(40) NOT NULL REFERENCES institution (institution_id),
    change            VARCHAR(10) NOT NULL CHECK (change IN ('BACKGROUND', 'LAYOUT')),
    background_sha256 BYTEA       NOT NULL CHECK (octet_length(background_sha256) = 32),
    layout            TEXT        NOT NULL CHECK (octet_length(layout) <= 4096),
    changed_by        VARCHAR(64) NOT NULL CHECK (changed_by ~ '^[A-Za-z0-9._@-]{1,64}$'),
    changed_at        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now()
);
CREATE INDEX template_version_institution_idx ON template_version (institution_id, id);
CREATE TRIGGER template_version_no_update_delete BEFORE UPDATE OR DELETE ON template_version
    FOR EACH ROW EXECUTE FUNCTION history_is_append_only();
CREATE TRIGGER template_version_no_truncate BEFORE TRUNCATE ON template_version
    FOR EACH STATEMENT EXECUTE FUNCTION history_is_append_only();
GRANT SELECT, INSERT ON template_version TO eburseal_app;
