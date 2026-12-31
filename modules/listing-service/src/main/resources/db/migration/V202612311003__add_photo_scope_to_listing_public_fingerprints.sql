-- Which photos the evaluated public answer could show, in the listing job's public fingerprint (listing-publish E06-S14 spec
-- 5.2, 5.6; ADR-012 decision 6): the agreement's photo permission covered an interior, or an exterior, photo of the live
-- revision while publication of photos was on. When either changes, the job signals the listing, so its copies are made or
-- removed although no command ran.
-- Expand-only: a constant default changes only the catalog, under the table's ACCESS EXCLUSIVE lock for this file's short
-- transaction, bounded by lock_timeout. A row stored before it, or by an older build, reads false: no photo was shown then.
-- Deleting every fingerprint row stays safe. Forward fix only.
SET LOCAL lock_timeout = '5s';
ALTER TABLE listing_public_fingerprints
    ADD COLUMN interior_photos BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN exterior_photos BOOLEAN NOT NULL DEFAULT FALSE;
COMMENT ON COLUMN listing_public_fingerprints.interior_photos IS 'The evaluated answer could show photos of the interior (listing-publish BR-5)';
COMMENT ON COLUMN listing_public_fingerprints.exterior_photos IS 'The evaluated answer could show photos of the exterior (listing-publish BR-5)';
