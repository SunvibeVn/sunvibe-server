-- Validates the six CHECKs of listing_photos the previous file added NOT VALID (listing-publish E06-S12 spec 5.4;
-- flyway.md, "A new CHECK ... on existing rows").
-- Cost: VALIDATE CONSTRAINT takes a SHARE UPDATE EXCLUSIVE lock, so reads and writes go on while it scans; the table is
-- empty wherever photo uploads are off, which is every deployed environment, so each scan takes milliseconds. The file
-- waits at most 5 s for its lock. Forward fix only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE listing_photos VALIDATE CONSTRAINT ck_listing_photos_status;
ALTER TABLE listing_photos VALIDATE CONSTRAINT ck_listing_photos_received_at;
ALTER TABLE listing_photos VALIDATE CONSTRAINT ck_listing_photos_received_unclaimed;
ALTER TABLE listing_photos VALIDATE CONSTRAINT ck_listing_photos_rejection_reason;
ALTER TABLE listing_photos VALIDATE CONSTRAINT ck_listing_photos_rejection_of_status;
ALTER TABLE listing_photos VALIDATE CONSTRAINT ck_listing_photos_finished_at;
