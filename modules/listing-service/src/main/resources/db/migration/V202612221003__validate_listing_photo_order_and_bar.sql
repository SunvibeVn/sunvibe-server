-- Validates the CHECK of a photo's place and the CHECK of its mark, which earlier files added NOT VALID (listing-publish
-- US-2 AC-1, BR-5; flyway.md, "A new CHECK ... on existing rows"). Every earlier row passes: its place and mark are null.
-- Cost: VALIDATE CONSTRAINT takes a SHARE UPDATE EXCLUSIVE lock, so reads and writes go on during its one scan of each
-- small table. The file waits at most 5 s for a lock. Forward fix only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE listing_revision_photos VALIDATE CONSTRAINT ck_listing_revision_photos_position;
ALTER TABLE listing_photos VALIDATE CONSTRAINT ck_listing_photos_barred;
