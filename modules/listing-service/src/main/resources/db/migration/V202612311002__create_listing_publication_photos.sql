-- The photos of a listing's publication (listing-publish E06-S14 spec 5.2; ADR-012 decision 1, ADR-013 decision 4): one row
-- per live copy, with what the public may learn of it: its random name, place, cover, caption, the day it was taken and the
-- pixel sizes of its two files. Neither the space label nor the photo's id is here; who needs them joins the copy by
-- image_id and the photo by the copy's photo_id.
-- A row exists only for a copy that is LIVE: whoever moves a copy out of LIVE deletes its row in the same transaction. It is
-- part of the publication, so it goes with it (ON DELETE CASCADE); the record of the copy stays, because the files are still
-- public until they are removed. position is the photo's place among the received photos of the live revision, 1 to 20, and
-- a gap in the places is a photo that is not shown.
-- The primary key serves the read of a listing and the first foreign key, uq_listing_publication_photos_image the second.
-- A new, empty table: every constraint is created valid. The foreign keys take SHARE ROW EXCLUSIVE on listing_publications
-- and on listing_photo_copies while they are created, so the file waits at most 5 s for a lock. Expand-only: an older build
-- that deletes a publication deletes these rows by the cascade. Forward fix only.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_publication_photos (
    listing_id       VARCHAR(26) NOT NULL,
    image_id         CHAR(32)    NOT NULL,
    position         SMALLINT    NOT NULL,
    is_cover         BOOLEAN     NOT NULL,
    caption          VARCHAR(100),
    captured_on      DATE        NOT NULL,
    preview_width    INTEGER     NOT NULL,
    preview_height   INTEGER     NOT NULL,
    thumbnail_width  INTEGER     NOT NULL,
    thumbnail_height INTEGER     NOT NULL,
    CONSTRAINT listing_publication_photos_pkey PRIMARY KEY (listing_id, position),
    CONSTRAINT uq_listing_publication_photos_image UNIQUE (image_id),
    CONSTRAINT fk_listing_publication_photos_publication FOREIGN KEY (listing_id)
        REFERENCES listing_publications (listing_id) ON DELETE CASCADE,
    CONSTRAINT fk_listing_publication_photos_copy FOREIGN KEY (image_id) REFERENCES listing_photo_copies (image_id),
    CONSTRAINT ck_listing_publication_photos_position CHECK (position BETWEEN 1 AND 20),
    CONSTRAINT ck_listing_publication_photos_caption CHECK (caption <> ''),
    CONSTRAINT ck_listing_publication_photos_preview CHECK (
        preview_width BETWEEN 1 AND 1600 AND preview_height BETWEEN 1 AND 1600),
    CONSTRAINT ck_listing_publication_photos_thumbnail CHECK (
        thumbnail_width BETWEEN 1 AND 400 AND thumbnail_height BETWEEN 1 AND 400)
);

CREATE UNIQUE INDEX uq_listing_publication_photos_cover ON listing_publication_photos (listing_id) WHERE is_cover;

COMMENT ON TABLE listing_publication_photos IS
    'Photos of a listing''s publication, one row per live public copy (listing-publish E06-S14, BR-14).';
