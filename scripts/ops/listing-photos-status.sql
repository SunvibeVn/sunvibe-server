-- listing-publish E06-S11, E06-S12 (SV-390, SV-393): the photos of the listings, before the release that brings them, before
-- and after their switches, and before a rollback. Read-only, counts only. Works before that release too: it then prints
-- the survey table its migration V202612211105 indexes, and that the photo tables are missing. Prints check|value|expected
-- (README section E).
-- Usage: psql "service=<name>" -X -f scripts/ops/listing-photos-status.sql
\set QUIET on
\set ON_ERROR_STOP on
\pset format unaligned
\pset tuples_only on
\pset fieldsep '|'

BEGIN TRANSACTION READ ONLY;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '60s';
-- A parallel plan prints the lines in another order on a large table
SET LOCAL max_parallel_workers_per_gather = 0;

SELECT 'survey_media_variants', count(*)::text, 'before V202612211105: STOP above 1000000 (spec 5.4)'
FROM survey_media_variants
UNION ALL SELECT 'survey_media_variants_size', pg_size_pretty(pg_total_relation_size('survey_media_variants')), 'keep it';

SELECT to_regclass('public.listing_photos') IS NOT NULL AS photos, to_regclass('public.listing_photo_jobs') IS NOT NULL AS jobs,
    to_regclass('public.listing_photo_variants') IS NOT NULL AS variants
\gset
\if :photos
SELECT 'photo_rows', count(*)::text, 'above 0: no server older than E06-S11' FROM listing_photos
UNION ALL SELECT 'finished_photos', count(*)::text, 'above 0: no server older than E06-S12' FROM listing_photos
    WHERE status IN ('READY', 'REJECTED', 'FAILED')
UNION ALL SELECT 'received_not_finished', count(*)::text, 'falls to 0; a rollback below E06-S12 loses these photos'
    FROM listing_photos WHERE status = 'RECEIVED'
UNION ALL SELECT 'waiting_over_50_minutes', count(*)::text, '0; the sweep ends them as FAILED' FROM listing_photos
    WHERE status = 'RECEIVED' AND received_at < now() - INTERVAL '50 minutes'
UNION ALL SELECT 'ready', count(*)::text, '-' FROM listing_photos WHERE status = 'READY'
UNION ALL SELECT 'failed', count(*)::text, 'read the logs when it grows' FROM listing_photos WHERE status = 'FAILED';
\if :variants
SELECT 'ready_without_three_copies', count(*)::text, 'STOP unless 0' FROM listing_photos p
    WHERE p.status = 'READY' AND (SELECT count(*) FROM listing_photo_variants v WHERE v.photo_id = p.id) <> 3;
\endif
\if :jobs
SELECT 'pending_jobs', count(*)::text, 'falls to 0' FROM listing_photo_jobs WHERE state = 'PENDING';
\else
SELECT 'listing_photo_jobs', 'missing', 'this release does not process photos (E06-S11)';
\endif
\else
SELECT 'listing_photo_tables', 'missing', 'this release has no listing photos';
\endif

ROLLBACK;
