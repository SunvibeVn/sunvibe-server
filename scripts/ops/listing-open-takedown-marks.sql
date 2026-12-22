-- listing-publish E06S9-D10 (SV-347): the open takedown marks, before a server rollback below E06-S9, whose older code approves
-- a marked listing without asking. Read-only; no note and no person. Every takedown neither reinstated nor handled counts,
-- whatever the state of its listing: a listing whose agreement ended reads as archived before the archive is stored, so a
-- filter on ARCHIVED misses marks.
-- One line per takedown and later listing of the same unit and transaction type:
--   earlier code|its state|taken down at|reason|unit id|later code|its state
-- Hold every review of a later listing that is not ARCHIVED. No later listing, or only ARCHIVED ones: hold the next
-- one somebody creates for that unit. (README section 7, "The archive and the takedown mark after a rollback".)
-- Usage: psql "service=<name>" -X -f scripts/ops/listing-open-takedown-marks.sql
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

SELECT o.code, o.state, t.taken_down_at, t.reason_group, o.unit_id, l.code, l.state
FROM listing_takedowns t
JOIN listings o ON o.id = t.listing_id
LEFT JOIN listings l ON l.unit_id = o.unit_id AND l.transaction_type = o.transaction_type
     AND (l.created_at, l.id) > (o.created_at, o.id)
WHERE t.reinstated_at IS NULL
  AND NOT EXISTS (SELECT 1 FROM listing_takedown_handlings h WHERE h.takedown_id = t.id)
ORDER BY o.unit_id, t.taken_down_at, t.id, l.created_at, l.id;

ROLLBACK;
