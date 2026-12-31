-- The public copies of the listing photos (listing-publish E06-S14 spec 5.11; scripts/ops/README.md section E2): how many
-- there are in each state, the oldest that is not gone yet, and the photos that could not be copied, by cause. Asked after
-- publication is turned on or off, after a restore and before a rollback (section 7). Read-only; counts, one time and fixed
-- codes only. Prints check|value|expected.
-- Usage: psql "service=<name>" -X -f scripts/ops/listing-photo-copies-status.sql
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

SELECT 'copies_copying', count(*)::text, 'at work or waiting for the next attempt' FROM listing_photo_copies
    WHERE state = 'COPYING'
UNION ALL SELECT 'copies_live', count(*)::text, 'public now' FROM listing_photo_copies WHERE state = 'LIVE'
UNION ALL SELECT 'copies_removing', count(*)::text, 'falls to 0' FROM listing_photo_copies WHERE state = 'REMOVING'
UNION ALL SELECT 'copies_gone', count(*)::text, '-' FROM listing_photo_copies WHERE state = 'GONE'
UNION ALL SELECT 'copies_not_gone', count(*)::text,
    'falls to 0 once publication is off; above 0: no older server (section 7) and no start without the public store'
    FROM listing_photo_copies WHERE state <> 'GONE'
UNION ALL SELECT 'oldest_not_gone', coalesce((SELECT created_at::text || ' ' || state FROM listing_photo_copies
    WHERE state <> 'GONE' ORDER BY created_at, image_id LIMIT 1), 'none'), 'when it was recorded, and its state'
UNION ALL SELECT 'failed_photos', count(*)::text, '0; section E2, "Failed photos"' FROM listing_photo_copy_failures;

SELECT 'failed_photos_' || code, count(*)::text, 'mend the cause, then listing-photo-copies-retry.sql'
    FROM listing_photo_copy_failures GROUP BY code ORDER BY code;

ROLLBACK;
