-- Validates the CHECK of a return's reasons, which the previous file replaced NOT VALID (listing-publish BR-7; flyway.md,
-- "A new CHECK ... on existing rows").
-- Cost: VALIDATE CONSTRAINT takes a SHARE UPDATE EXCLUSIVE lock, so reads and writes go on during its one scan; the table
-- holds one row per decision. The file waits at most 5 s for its lock. Forward fix only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE listing_revision_reviews VALIDATE CONSTRAINT ck_listing_revision_reviews_reasons;
