-- The photos whose public copy failed for good (listing-publish E06-S14 spec 3.4, 5.2; ADR-013 amendment, point 2): after a
-- missing or different private file, or after the last attempt. Such a photo is not shown and gets no attempt until an
-- operator clears its row (scripts/ops). It stands apart from the attempts and from listing_photos, whose state says what
-- the photo is and not whether it could be published. code is a fixed code, checked by its form only, so that a new code
-- needs no migration.
-- The key to the photo cascades, unlike that of listing_photo_copies: this row names no public object. The index serves
-- the foreign key and the read of a listing's failed photos through listing_photos.
-- A new, empty table: every constraint is created valid. The foreign key takes SHARE ROW EXCLUSIVE on listing_photos while
-- it is created, so the file waits at most 5 s for that lock. Expand-only. Forward fix only.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_photo_copy_failures (
    photo_id   VARCHAR(26)              NOT NULL,
    listing_id VARCHAR(26)              NOT NULL,
    code       VARCHAR(40)              NOT NULL,
    attempts   SMALLINT                 NOT NULL,
    failed_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT listing_photo_copy_failures_pkey PRIMARY KEY (photo_id),
    CONSTRAINT fk_listing_photo_copy_failures_photo FOREIGN KEY (photo_id, listing_id)
        REFERENCES listing_photos (id, listing_id) ON DELETE CASCADE,
    CONSTRAINT ck_listing_photo_copy_failures_code CHECK (code ~ '^[A-Z_]{1,40}$')
);

CREATE INDEX idx_listing_photo_copy_failures_photo ON listing_photo_copy_failures (photo_id, listing_id);

COMMENT ON TABLE listing_photo_copy_failures IS
    'listing-publish E06-S14: one row per listing photo that could not be copied to the public store; an operator clears it.';
