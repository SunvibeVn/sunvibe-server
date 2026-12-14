-- The KT-1 date in the listing job's public fingerprint (listing-detail E07-S3 spec E07S3-D10; ADR-012 decision 6): the
-- Vietnam date of the latest visit with a PASSED checklist among the unit's USABLE intakes, set only while the listing is
-- visible. Expand-only: a nullable column with no default changes only the catalog, under the table's ACCESS EXCLUSIVE
-- lock for this file's short transaction, bounded by lock_timeout. A running older build neither reads nor writes it, and
-- a rollback to one keeps the column. Every row stored before it reads null, so the job's first run signals each visible
-- listing once (the signal is idempotent). Deleting every fingerprint row stays safe. Forward fix only.
SET LOCAL lock_timeout = '5s';
ALTER TABLE listing_public_fingerprints ADD COLUMN visited_on DATE;
COMMENT ON COLUMN listing_public_fingerprints.visited_on IS 'KT-1 date of the evaluated public answer (listing BR-11); null when not visible or no source holds';
