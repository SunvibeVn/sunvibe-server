-- The three processed JPEG copies of a READY listing photo (listing-publish E06-S12 spec 5.4; ADR-013 decision 2):
-- insert-only, one row per kind, written with the photo's outcome. The object key is not stored, since it follows from
-- the photo, the attempt and the kind. The size bounds and the form of the processor version (the processing image's
-- digest, or dev-<libvips version>) are those of survey_media_variants.
-- idx_listing_photo_variants_sha256 serves the duplicate check of listing-publish BR-5, which looks a file's hash up among
-- the copies too: a downloaded copy is the photo as well.
-- A new, empty table: every constraint is created valid. The foreign key takes SHARE ROW EXCLUSIVE on listing_photos
-- while it is created, so the file waits at most 5 s for that lock; the primary key serves its lookups. No application
-- path deletes a photo's row, so the cascade only serves test fixtures and the local seed. Forward fix only.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_photo_variants (
    photo_id          VARCHAR(26)              NOT NULL,
    variant           VARCHAR(10)              NOT NULL,
    attempt           INTEGER                  NOT NULL,
    sha256            CHAR(64)                 NOT NULL,
    size_bytes        BIGINT                   NOT NULL,
    width             INTEGER                  NOT NULL,
    height            INTEGER                  NOT NULL,
    processor_version VARCHAR(100)             NOT NULL,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT listing_photo_variants_pkey PRIMARY KEY (photo_id, variant),
    CONSTRAINT fk_listing_photo_variants_photo FOREIGN KEY (photo_id) REFERENCES listing_photos (id) ON DELETE CASCADE,
    CONSTRAINT ck_listing_photo_variants_variant CHECK (variant IN ('FULL', 'PREVIEW', 'THUMBNAIL')),
    CONSTRAINT ck_listing_photo_variants_attempt CHECK (attempt >= 1),
    CONSTRAINT ck_listing_photo_variants_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    -- FULL at most 12 MiB, PREVIEW 2 MiB, THUMBNAIL 256 KiB
    CONSTRAINT ck_listing_photo_variants_size_bytes CHECK (size_bytes > 0 AND size_bytes <= CASE variant
        WHEN 'FULL' THEN 12582912 WHEN 'PREVIEW' THEN 2097152 ELSE 262144 END),
    CONSTRAINT ck_listing_photo_variants_width CHECK (width > 0),
    CONSTRAINT ck_listing_photo_variants_height CHECK (height > 0),
    CONSTRAINT ck_listing_photo_variants_processor_version CHECK (
        processor_version ~ '^[A-Za-z0-9][A-Za-z0-9._:@/+-]{0,99}$')
);

CREATE INDEX idx_listing_photo_variants_sha256 ON listing_photo_variants (sha256);

COMMENT ON TABLE listing_photo_variants IS
    'listing-publish E06-S12: the processed private copies of a listing photo, one row per kind; bytes in the store.';
