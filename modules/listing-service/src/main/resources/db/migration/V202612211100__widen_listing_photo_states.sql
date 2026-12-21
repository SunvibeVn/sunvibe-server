-- The states of a photo that was checked (listing-publish E06-S12 spec 5.4; listing-publish US-3 AC-2, BR-5): READY,
-- REJECTED with its reason, or FAILED, each with the time it was finished. The two columns are null for every earlier row.
-- Three CHECKs are replaced under their own names: whether the bytes arrived is now asked of AWAITING_CONTENT, the one
-- status without them, so a finished photo keeps its receipt time and key. Three CHECKs are new: the reason is one of a
-- closed list, exactly a REJECTED photo has one, and exactly a finished photo has its finish time. Every row the running
-- version writes (AWAITING_CONTENT or RECEIVED) passes all six, before and after this file.
-- Cost: ADD COLUMN without a default and ADD CONSTRAINT ... NOT VALID change only the catalog, so the ACCESS EXCLUSIVE
-- lock is held without a scan, and the file waits at most 5 s for it; the next file validates the six. Forward fix only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE listing_photos
    ADD COLUMN rejection_reason VARCHAR(40),
    ADD COLUMN finished_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE listing_photos
    DROP CONSTRAINT ck_listing_photos_status,
    DROP CONSTRAINT ck_listing_photos_received_at,
    DROP CONSTRAINT ck_listing_photos_received_unclaimed;

ALTER TABLE listing_photos
    ADD CONSTRAINT ck_listing_photos_status
        CHECK (status IN ('AWAITING_CONTENT', 'RECEIVED', 'READY', 'REJECTED', 'FAILED')) NOT VALID,
    ADD CONSTRAINT ck_listing_photos_received_at
        CHECK ((status = 'AWAITING_CONTENT') = (received_at IS NULL)) NOT VALID,
    ADD CONSTRAINT ck_listing_photos_received_unclaimed
        CHECK (status = 'AWAITING_CONTENT' OR claim_token IS NULL) NOT VALID,
    ADD CONSTRAINT ck_listing_photos_rejection_reason
        CHECK (rejection_reason IS NULL OR rejection_reason IN ('UNSUPPORTED_FORMAT', 'UNREADABLE', 'ANIMATED',
            'MOTION_PHOTO', 'COMPOSITE_FILE', 'TOO_MANY_PIXELS', 'MALWARE_DETECTED', 'SCAN_LIMIT_EXCEEDED')) NOT VALID,
    ADD CONSTRAINT ck_listing_photos_rejection_of_status
        CHECK ((status = 'REJECTED') = (rejection_reason IS NOT NULL)) NOT VALID,
    ADD CONSTRAINT ck_listing_photos_finished_at
        CHECK ((status IN ('READY', 'REJECTED', 'FAILED')) = (finished_at IS NOT NULL)) NOT VALID;
