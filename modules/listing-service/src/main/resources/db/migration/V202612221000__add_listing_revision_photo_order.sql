-- The place of a photo in its revision, whether it is the cover, and whether a return named it as not accepted
-- (listing-publish US-2 AC-1, US-3 AC-1, BR-7). A photo without a place comes after those with one, by the time it was
-- added; a place counts from 1. The defaults say "no place, no cover, not named", which is true of every earlier row, so
-- there is no backfill. The running version names its columns when it writes, so it gets the defaults too.
-- Cost: ADD COLUMN without a default or with a constant one, and ADD CONSTRAINT ... NOT VALID, change only the catalog, so
-- the ACCESS EXCLUSIVE lock is held without a scan, and the file waits at most 5 s for it. The unique index of the cover
-- and the validation come in files of their own. Forward fix only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE listing_revision_photos
    ADD COLUMN position INTEGER,
    ADD COLUMN is_cover BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN not_accepted BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT ck_listing_revision_photos_position CHECK (position IS NULL OR position > 0) NOT VALID;
