-- Makes the web app drop its stored page of one listing, and checks the page of a hidden one (listing-detail E07-S4 spec
-- E07S4-D10; scripts/ops/README.md section 17). Writes the outbox row the application appends when this listing changes, due
-- at once, for the consumer listing-page, and prints its id. The code is accepted in lower case too, as an address holds
-- it. Refused (psql exits 3, nothing written) when no listing has the code.
-- psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v code=<TD-XXXX-XXXX> -f scripts/ops/listing-page-refresh-one.sql
\set ON_ERROR_STOP on
\if :{?code}
\else
  \set code ''
\endif

BEGIN;
SELECT count(*) = 1 AS known FROM listings WHERE code = upper(:'code' COLLATE "C")
\gset
\if :known
\else
  DO $$ BEGIN RAISE EXCEPTION 'refused: no listing has this code; nothing was written'; END $$;
\endif

-- The application's ids are positive, so a negative one is never taken
WITH moment AS MATERIALIZED (SELECT clock_timestamp() AS at)
INSERT INTO outbox_events (id, event_id, event_type, event_version, consumer, source_module, aggregate_type,
                           aggregate_id, payload, occurred_at, status, attempts, next_attempt_at)
SELECT -(extract(epoch FROM m.at) * 1000000)::bigint, -(extract(epoch FROM m.at) * 1000000)::bigint,
       'listing.listing-changed', 1, 'listing-page', 'listing', 'listing', l.id, jsonb_build_object('listingId', l.id),
       m.at, 'PENDING', 0, m.at
FROM moment m CROSS JOIN listings l
WHERE l.code = upper(:'code' COLLATE "C")
RETURNING id AS row_id, event_type, consumer;
COMMIT;
