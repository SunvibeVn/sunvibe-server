-- The reports of a listing by anonymous visitors (listing-detail E07-S2 spec 4.2, E07S2-D6, D18, D19; listing-detail
-- BR-11, US-8): the reason, an optional description, an optional contact with its consent, the hashes of the caller's
-- address and browser, and the time. Written only by the public report command, insert-only, never read in this slice.
-- Its content is private (listing BR-13): never in a log, an error, an answer or an event. A new empty table: every
-- constraint is created valid; its foreign key takes SHARE ROW EXCLUSIVE on the populated listings while it is created,
-- so the file waits at most 5 s for that lock. Forward fix only: a mistake is corrected by a new migration.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_reports (
    id                     VARCHAR(26)              PRIMARY KEY,
    listing_id             VARCHAR(26)              NOT NULL,
    live_revision_no       INTEGER,
    category               VARCHAR(30)              NOT NULL,
    description            VARCHAR(1000),
    contact_type           VARCHAR(10),
    contact_value          VARCHAR(254),
    consent_notice_version VARCHAR(40),
    consent_purpose        VARCHAR(40),
    consent_accepted_at    TIMESTAMP WITH TIME ZONE,
    user_agent_hash        VARCHAR(64),
    ip_hash                VARCHAR(64)              NOT NULL,
    source                 VARCHAR(20)              NOT NULL,
    created_at             TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_listing_reports_listing FOREIGN KEY (listing_id) REFERENCES listings (id) ON DELETE CASCADE,
    CONSTRAINT ck_listing_reports_live_revision CHECK (live_revision_no IS NULL OR live_revision_no > 0),
    CONSTRAINT ck_listing_reports_category CHECK (category IN ('WRONG_INFORMATION', 'ALREADY_RENTED', 'SUSPECTED_SCAM',
        'MONEY_REQUESTED', 'PRIVACY_EXPOSURE', 'OTHER')),
    CONSTRAINT ck_listing_reports_contact_pair CHECK ((contact_type IS NULL) = (contact_value IS NULL)),
    CONSTRAINT ck_listing_reports_contact_form CHECK (contact_type IS NULL
        OR (contact_type = 'PHONE' AND contact_value ~ '^\+84[1-9][0-9]{8}$')
        OR (contact_type = 'EMAIL' AND position('@' in contact_value) > 1)),
    CONSTRAINT ck_listing_reports_consent CHECK ((consent_notice_version IS NULL) = (contact_type IS NULL)
        AND (consent_purpose IS NULL) = (contact_type IS NULL)
        AND (consent_accepted_at IS NULL) = (contact_type IS NULL)),
    CONSTRAINT ck_listing_reports_user_agent_hash CHECK (user_agent_hash IS NULL OR consent_notice_version IS NOT NULL),
    CONSTRAINT ck_listing_reports_hashes CHECK (ip_hash ~ '^[0-9a-f]{64}$'
        AND (user_agent_hash IS NULL OR user_agent_hash ~ '^[0-9a-f]{64}$')),
    CONSTRAINT ck_listing_reports_description CHECK (category <> 'OTHER' OR description IS NOT NULL),
    CONSTRAINT ck_listing_reports_source CHECK (source IN ('PAGE'))
);
-- The repeat absorber's EXISTS (E07S2-D6) and the foreign key's lookup, the cascade's included.
CREATE INDEX idx_listing_reports_repeat ON listing_reports (listing_id, category, ip_hash, created_at);

COMMENT ON TABLE listing_reports IS
    'listing-detail E07-S2: one row per stored report of a listing by a visitor; its content is private (listing BR-13).';
