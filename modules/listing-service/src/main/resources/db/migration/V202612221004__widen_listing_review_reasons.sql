-- The two photo reasons of a return (listing-publish BR-7): PHOTO_NOT_ACCEPTED and PHOTO_OUTSIDE_CONSENT join the closed
-- list. The CHECK is replaced under its own name; every row it admitted passes the new one, and so does every row the
-- running version writes. All seven codes joined by commas are 118 characters, so change_reasons VARCHAR(120) holds them.
-- Cost: DROP CONSTRAINT and ADD CONSTRAINT ... NOT VALID change only the catalog, so the ACCESS EXCLUSIVE lock is held
-- without a scan, and the file waits at most 5 s for it; the next file validates the CHECK. Forward fix only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE listing_revision_reviews
    DROP CONSTRAINT ck_listing_revision_reviews_reasons,
    ADD CONSTRAINT ck_listing_revision_reviews_reasons
        CHECK ((outcome = 'NEEDS_CHANGES') = (change_reasons IS NOT NULL)
            AND (change_reasons IS NULL OR change_reasons ~
                '^(CONTENT_MISMATCH|PHOTO_NOT_ACCEPTED|PHOTO_OUTSIDE_CONSENT|TEXT_RULE_VIOLATION|MISSING_INFORMATION|TERMS_MISMATCH|OTHER)(,(CONTENT_MISMATCH|PHOTO_NOT_ACCEPTED|PHOTO_OUTSIDE_CONSENT|TEXT_RULE_VIOLATION|MISSING_INFORMATION|TERMS_MISMATCH|OTHER))*$'))
        NOT VALID;
