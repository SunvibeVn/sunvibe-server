-- listing-detail E07-S4 spec E07S4-D7: when the public data of a shown listing last changed, the "last changed" time of
-- the sitemap. Each write of the row (put live, resume, reinstatement) stores the time of its command; a valid
-- confirmation with another date, and the listing job when a listing is shown again or its visit date changes, may move it
-- forward.
-- Expand only and metadata only: no default, no rewrite, no index (nothing filters or sorts by it), bounded by
-- lock_timeout. No backfill: a row written before this file, or by a release before it (during the deploy, after a
-- rollback), holds NULL, which a reader takes as the row's went_live_at. Forward fix: a new file.
SET LOCAL lock_timeout = '5s';

ALTER TABLE listing_publications ADD COLUMN public_changed_at TIMESTAMPTZ;

COMMENT ON TABLE listing_publications IS
    'The public data of each listing''s live revision (listing-publish E06-S7, ADR-012 decision 1), written with each put '
    'live, resume and reinstatement. A valid confirmation and the listing job may move public_changed_at and nothing else '
    'of it (listing-detail E07-S4). Public columns are listing-publish BR-14''s; listing_id, unit_id, agreement_id, '
    'terms_digest and row_version are internal and never in an answer.';
