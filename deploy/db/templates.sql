-- templates.sql — task 21: each institution's diploma template, filled in by EburSeal.
-- Applied ONCE by the database owner (setup-db.sh in production, the CI job in tests),
-- after accounts.sql (which creates the institution table).
--
-- The template holds no personal data: names are written on the page at issuance and never stored.

CREATE TABLE diploma_template (
    institution_id VARCHAR(40) PRIMARY KEY REFERENCES institution (institution_id),
    -- The background, as a lossless PNG at 300 dpi (a PDF is rasterized at upload).
    background     BYTEA       NOT NULL CHECK (octet_length(background) BETWEEN 100 AND 41943040),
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
GRANT UPDATE (background, width, height, layout, updated_by, updated_at) ON diploma_template TO eburseal_app;
