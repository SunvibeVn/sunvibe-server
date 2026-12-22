-- The mark of a photo whose file may not be used again (listing-publish BR-5, BR-7): when it was set and by whom. The
-- first mark stays. barred_by names a user of auth-service and is a plain id. Both are null for every earlier row.
-- Cost: ADD COLUMN without a default and ADD CONSTRAINT ... NOT VALID change only the catalog, so the ACCESS EXCLUSIVE
-- lock is held without a scan, and the file waits at most 5 s for it; the next file validates the CHECK. Forward fix only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE listing_photos
    ADD COLUMN barred_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN barred_by VARCHAR(26),
    ADD CONSTRAINT ck_listing_photos_barred CHECK ((barred_at IS NULL) = (barred_by IS NULL)) NOT VALID;
