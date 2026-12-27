-- Ends one page signal that can never succeed, because its row itself is wrong (listing-detail E07-S4 spec E07S4-D16;
-- scripts/ops/README.md section 11, whose steps come first: the refresh of all pages, and its check). Deletes the row and
-- prints its id, event type, attempts and error code. Only a row of the consumer listing-page that failed at least once and
-- is still tried; for any other id psql exits 3 and nothing is deleted.
-- psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v row_id=<id> -f scripts/ops/listing-page-end-row.sql
\set ON_ERROR_STOP on
\if :{?row_id}
\else
  \set row_id 0
\endif

BEGIN;
WITH ended AS (
  DELETE FROM outbox_events
  WHERE status = 'PENDING' AND consumer = 'listing-page' AND last_error_code IS NOT NULL AND id = :'row_id'::bigint
  RETURNING id, event_type, attempts, last_error_code
)
SELECT count(*) = 1 AS was_ended, min(id) AS ended_id, min(event_type) AS ended_type, min(attempts) AS ended_attempts,
       min(last_error_code) AS ended_error_code
FROM ended
\gset
\if :was_ended
\else
  DO $$ BEGIN RAISE EXCEPTION 'refused: no page signal that failed and is still tried has this id; nothing was deleted'; END $$;
\endif
COMMIT;

SELECT :'ended_id' AS id, :'ended_type' AS event_type, :'ended_attempts' AS attempts,
       :'ended_error_code' AS last_error_code;
