-- The last public fingerprint the listing job saw of each listing (listing-publish E06-S7c spec E06S7c-D4, D11; ADR-012
-- decision 6): whether the listing was visible and its data version (listings.row_version). Derived, internal data:
-- read only by the listing job's comparison, written only by the job's chunk with a guarded write, deleted by listing's
-- consumer of E05's event and by the listing's deletion (the cascade). Never a source of visibility; ids and times only.
-- A new, empty table: every constraint is created valid; its foreign key takes a SHARE ROW EXCLUSIVE lock on listings for
-- this file's short transaction, bounded by lock_timeout. The primary key indexes the foreign key. Forward fix only: a
-- fix is a new file. Deleting every row is always safe: the next run signals each listing with a publication row once.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_public_fingerprints (
    listing_id VARCHAR(26) NOT NULL,
    visible BOOLEAN NOT NULL,
    listing_row_version BIGINT NOT NULL,
    evaluated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT listing_public_fingerprints_pkey PRIMARY KEY (listing_id),
    CONSTRAINT fk_listing_public_fingerprints_listing FOREIGN KEY (listing_id) REFERENCES listings (id) ON DELETE CASCADE,
    CONSTRAINT ck_listing_public_fingerprints_row_version CHECK (listing_row_version >= 0)
);

COMMENT ON TABLE listing_public_fingerprints IS
    'The listing job''s last public fingerprint of each listing (listing-publish E06-S7c spec E06S7c-D4): visible and '
    'the listing''s data version. Derived data, read only by the job''s comparison, never a source of visibility; '
    'deleting every row is safe.';
