-- The photos of a listing (listing-publish E06-S11 spec 5.4, E06S11-D11; US-3 AC-1, AC-2, BR-5): who took a photo and
-- when, the space it shows, its caption, the uploader's three statements, and how far its upload has come. Creates a
-- new, empty table. uploaded_by and photographer_id name users of auth-service and are plain ids (ADR-003, ADR-009).
-- A photo's row and its stored bytes are kept when it leaves a revision (BR-5 retention); no application path deletes a
-- listing, so the cascade only serves test fixtures and the local seed. The caption is private until it is approved and
-- reaches no log. ck_listing_photos_status has its own name so that a later slice can widen the vocabulary.
-- uq_listing_photos_upload_key makes a create idempotent per uploader; uq_listing_photos_listing is the target of the
-- membership's composite foreign key; the two indexes serve the foreign key and the uploader's hourly count.
-- Every constraint is created valid on the empty table; the foreign key takes SHARE ROW EXCLUSIVE on the populated
-- listings while it is created, so the file waits at most 5 s for that lock. Forward fix only.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_photos (
    id                    VARCHAR(26)              NOT NULL,
    listing_id            VARCHAR(26)              NOT NULL,
    uploaded_by           VARCHAR(26)              NOT NULL,
    upload_key            CHAR(26)                 NOT NULL,
    photographer_id       VARCHAR(26)              NOT NULL,
    captured_on           DATE                     NOT NULL,
    space_label           VARCHAR(20)              NOT NULL,
    caption               VARCHAR(100),
    taken_at_unit         BOOLEAN                  NOT NULL,
    unit_unoccupied       BOOLEAN                  NOT NULL,
    taken_while_permitted BOOLEAN                  NOT NULL,
    size_bytes            BIGINT                   NOT NULL,
    content_sha256        CHAR(64)                 NOT NULL,
    status                VARCHAR(20)              NOT NULL,
    created_at            TIMESTAMP WITH TIME ZONE NOT NULL,
    upload_deadline       TIMESTAMP WITH TIME ZONE NOT NULL,
    claim_token           CHAR(26),
    claimed_until         TIMESTAMP WITH TIME ZONE,
    received_at           TIMESTAMP WITH TIME ZONE,
    quarantine_key        VARCHAR(80),
    CONSTRAINT listing_photos_pkey PRIMARY KEY (id),
    CONSTRAINT fk_listing_photos_listing FOREIGN KEY (listing_id) REFERENCES listings (id) ON DELETE CASCADE,
    CONSTRAINT uq_listing_photos_upload_key UNIQUE (uploaded_by, upload_key),
    CONSTRAINT uq_listing_photos_listing UNIQUE (id, listing_id),
    CONSTRAINT ck_listing_photos_space_label CHECK (space_label IN ('LIVING_ROOM', 'BEDROOM', 'KITCHEN', 'BATHROOM',
        'BALCONY', 'COMMON_AREA', 'EXTERIOR', 'OTHER')),
    CONSTRAINT ck_listing_photos_caption CHECK (caption IS NULL OR caption <> ''),
    CONSTRAINT ck_listing_photos_taken_at_unit CHECK (taken_at_unit = true),
    CONSTRAINT ck_listing_photos_unit_unoccupied CHECK (unit_unoccupied = true),
    CONSTRAINT ck_listing_photos_taken_while_permitted CHECK (taken_while_permitted = true),
    CONSTRAINT ck_listing_photos_size CHECK (size_bytes BETWEEN 1 AND 20971520),
    CONSTRAINT ck_listing_photos_content_sha256 CHECK (content_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_listing_photos_status CHECK (status IN ('AWAITING_CONTENT', 'RECEIVED')),
    CONSTRAINT ck_listing_photos_claim_pair CHECK ((claim_token IS NULL) = (claimed_until IS NULL)),
    CONSTRAINT ck_listing_photos_received_at CHECK ((status = 'RECEIVED') = (received_at IS NOT NULL)),
    CONSTRAINT ck_listing_photos_quarantine_key CHECK ((received_at IS NULL) = (quarantine_key IS NULL)),
    CONSTRAINT ck_listing_photos_received_unclaimed CHECK (status <> 'RECEIVED' OR claim_token IS NULL)
);

CREATE INDEX idx_listing_photos_listing ON listing_photos (listing_id);
CREATE INDEX idx_listing_photos_uploader ON listing_photos (uploaded_by, created_at);

COMMENT ON TABLE listing_photos IS
    'listing-publish E06-S11: one row per photo recorded for a listing; the bytes are in the listing quarantine.';
