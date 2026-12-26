-- Makes the web app drop every stored listing page and the stored sitemap (listing-detail E07-S4 spec E07S4-D10;
-- scripts/ops/README.md section 17). Writes one outbox row of the event listing.pages-refresh, due at once, for the consumer
-- listing-page, and prints its id: the pages are gone once that row is DONE.
-- psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f scripts/ops/listing-page-refresh-all.sql
\set ON_ERROR_STOP on

-- The application's ids are positive, so a negative one is never taken
WITH moment AS MATERIALIZED (SELECT clock_timestamp() AS at)
INSERT INTO outbox_events (id, event_id, event_type, event_version, consumer, source_module, aggregate_type,
                           aggregate_id, payload, occurred_at, status, attempts, next_attempt_at)
SELECT -(extract(epoch FROM m.at) * 1000000)::bigint, -(extract(epoch FROM m.at) * 1000000)::bigint,
       'listing.pages-refresh', 1, 'listing-page', 'listing', 'listing_pages', 'all', '{}'::jsonb, m.at, 'PENDING', 0, m.at
FROM moment m
RETURNING id AS row_id, event_type, consumer;
