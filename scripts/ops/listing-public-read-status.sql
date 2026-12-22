-- listing-publish E06-S7, E06-S7c (SV-339, SV-338): before LISTING_PUBLIC_READ_ENABLED is turned on, and after. Read-only;
-- counts, times and listing codes only. Prints check|value|expected, then at most 50 codes as hit|code|state (README
-- section D).
-- Usage: psql "service=<name>" -X -f scripts/ops/listing-public-read-status.sql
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

SELECT 'published_listings', count(*)::text, 'what staff put live' FROM listings WHERE state = 'PUBLISHED'
UNION ALL SELECT 'publication_rows', count(*)::text, 'what the public read may answer' FROM listing_publications
UNION ALL SELECT 'published_without_row', count(*)::text, '0; each answers 404 until its next put live or resume'
    FROM listings l WHERE l.state = 'PUBLISHED'
     AND NOT EXISTS (SELECT 1 FROM listing_publications p WHERE p.listing_id = l.id)
UNION ALL SELECT 'row_of_a_stopped_listing', count(*)::text, 'STOP unless 0'
    FROM listing_publications p JOIN listings l ON l.id = p.listing_id WHERE l.state <> 'PUBLISHED'
UNION ALL SELECT 'row_not_of_the_live_revision', count(*)::text, 'STOP unless 0 (section 7, the public read after a rollback)'
    FROM listing_publications p WHERE NOT EXISTS (SELECT 1 FROM listing_revisions r
     WHERE r.listing_id = p.listing_id AND r.status = 'LIVE' AND r.went_live_at = p.went_live_at)
UNION ALL SELECT 'listing_job_last_start', coalesce(max(lease_until)::text, 'never'),
    'within two minutes of now; a run that fails counts too, so read the log' FROM listing_evaluation_leases
UNION ALL SELECT 'last_visibility_change', coalesce(max(evaluated_at)::text, 'never'), '-' FROM listing_public_fingerprints
UNION ALL SELECT 'visible_by_the_job', count(*)::text, 'what the public sees, of the rows above'
    FROM listing_public_fingerprints f JOIN listing_publications p ON p.listing_id = f.listing_id WHERE f.visible
UNION ALL SELECT 'rows_the_job_has_not_seen', count(*)::text, '0 a minute after the start' FROM listing_publications p
    WHERE NOT EXISTS (SELECT 1 FROM listing_public_fingerprints f WHERE f.listing_id = p.listing_id)
UNION ALL SELECT 'dead_unit_advertising_rows', count(*)::text, 'STOP unless 0 (section 11)' FROM outbox_events
    WHERE status = 'DEAD' AND consumer = 'listing-unit-advertising'
UNION ALL SELECT 'reports', count(*)::text, 'rows kept so far' FROM listing_reports;

(SELECT 'published_without_row', l.code, l.state FROM listings l WHERE l.state = 'PUBLISHED'
     AND NOT EXISTS (SELECT 1 FROM listing_publications p WHERE p.listing_id = l.id) ORDER BY l.code LIMIT 50)
UNION ALL
(SELECT 'row_of_a_stopped_listing', l.code, l.state FROM listing_publications p JOIN listings l ON l.id = p.listing_id
     WHERE l.state <> 'PUBLISHED' ORDER BY l.code LIMIT 50)
UNION ALL
(SELECT 'row_not_of_the_live_revision', l.code, l.state FROM listing_publications p JOIN listings l ON l.id = p.listing_id
     WHERE NOT EXISTS (SELECT 1 FROM listing_revisions r WHERE r.listing_id = p.listing_id AND r.status = 'LIVE'
     AND r.went_live_at = p.went_live_at) ORDER BY l.code LIMIT 50);

ROLLBACK;
