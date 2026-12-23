-- Which photos a revision holds (listing-publish E06-S11 spec 5.4, E06S11-D6, D11; US-2 AC-1, US-3 AC-4). Creates a new,
-- empty table. A photo taken out of a Draft keeps its row with the time and the remover (BR-5 retention). removed_by
-- names a user of auth-service and is a plain id. The composite foreign key to listing_photos lets a photo join only
-- revisions of its own listing; the one to listing_revisions points at the unique index uq_listing_revisions_number.
-- The primary key serves the revision's reads and the first foreign key, idx_listing_revision_photos_photo the second.
-- Every constraint is created valid on the empty table; the foreign keys take SHARE ROW EXCLUSIVE on the populated
-- listing_revisions and on listing_photos while they are created, so the file waits at most 5 s for a lock. Forward fix
-- only.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_revision_photos (
    listing_id  VARCHAR(26)              NOT NULL,
    revision_no INTEGER                  NOT NULL,
    photo_id    VARCHAR(26)              NOT NULL,
    added_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    removed_at  TIMESTAMP WITH TIME ZONE,
    removed_by  VARCHAR(26),
    CONSTRAINT listing_revision_photos_pkey PRIMARY KEY (listing_id, revision_no, photo_id),
    CONSTRAINT fk_listing_revision_photos_revision FOREIGN KEY (listing_id, revision_no)
        REFERENCES listing_revisions (listing_id, revision_no) ON DELETE CASCADE,
    CONSTRAINT fk_listing_revision_photos_photo FOREIGN KEY (photo_id, listing_id)
        REFERENCES listing_photos (id, listing_id) ON DELETE CASCADE,
    CONSTRAINT ck_listing_revision_photos_removed CHECK ((removed_at IS NULL) = (removed_by IS NULL))
);

CREATE INDEX idx_listing_revision_photos_photo ON listing_revision_photos (photo_id);

COMMENT ON TABLE listing_revision_photos IS
    'listing-publish E06-S11: one row per photo a listing revision holds or held; removed_at marks one taken out.';
