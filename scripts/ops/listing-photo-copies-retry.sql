-- Has the photos that could not be copied to the public store tried again, once their cause is mended (listing-publish
-- E06-S14 spec 5.11, E06S14-D16; scripts/ops/README.md section E2, "Failed photos"): one photo, or every photo of a cause.
-- Takes their failures away and writes, for each listing concerned, one outbox row of its change event, due at once, for the
-- consumer listing-photo-copies alone. That consumer records a new attempt for each photo the listing still shows; a photo
-- that may not be used again gets none. Prints how many photos and listings it was.
-- Refused (psql exits 3, nothing written): no value or both, a photo or a cause without a failure, and a row that another
-- transaction holds for longer than 3 s, the limit a command of the application has too (section 16): run it again then.
-- psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v photo=<photo id> -f scripts/ops/listing-photo-copies-retry.sql
-- psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v cause=<CODE> -f scripts/ops/listing-photo-copies-retry.sql
\set ON_ERROR_STOP on
\if :{?photo}
\else
  \set photo ''
\endif
\if :{?cause}
\else
  \set cause ''
\endif

SELECT (:'photo' <> '') <> (:'cause' <> '') AS one_value
\gset
\if :one_value
\else
  DO $$ BEGIN RAISE EXCEPTION 'refused: give a photo or a cause, one of the two; nothing was written'; END $$;
\endif

BEGIN;
SET LOCAL lock_timeout = '3s';
SET LOCAL statement_timeout = '10s';
-- The application's ids are positive, so a negative one is never taken. Several listings share one moment, and a row needs an
-- id and an event id of its own, so each listing's place among them is taken off as well
WITH moment AS MATERIALIZED (SELECT clock_timestamp() AS at),
cleared AS (
  DELETE FROM listing_photo_copy_failures WHERE photo_id = :'photo' OR code = :'cause'
  RETURNING listing_id
),
concerned AS (
  SELECT listing_id, ROW_NUMBER() OVER (ORDER BY listing_id) AS place FROM (SELECT DISTINCT listing_id FROM cleared) c
),
written AS (
  INSERT INTO outbox_events (id, event_id, event_type, event_version, consumer, source_module, aggregate_type,
                             aggregate_id, payload, occurred_at, status, attempts, next_attempt_at)
  SELECT -(extract(epoch FROM m.at) * 1000000)::bigint - c.place, -(extract(epoch FROM m.at) * 1000000)::bigint - c.place,
         'listing.listing-changed', 1, 'listing-photo-copies', 'listing', 'listing', c.listing_id,
         jsonb_build_object('listingId', c.listing_id), m.at, 'PENDING', 0, m.at
  FROM moment m CROSS JOIN concerned c
  RETURNING id
)
SELECT (SELECT count(*) FROM cleared) AS photos, (SELECT count(*) FROM written) AS listings,
       EXISTS (SELECT 1 FROM cleared) AS found
\gset
\if :found
\else
  DO $$ BEGIN RAISE EXCEPTION 'refused: no failed photo has this id or cause; nothing was written'; END $$;
\endif
COMMIT;

SELECT :'photos' AS photos, :'listings' AS listings;
