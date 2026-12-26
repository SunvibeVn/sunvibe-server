-- Lists the rows of the transactional outbox that failed at least once and are still tried (listing-detail E07-S4 spec
-- E07S4-D16; scripts/ops/README.md section 11), of every consumer: ids, event type, consumer, attempts, error code and
-- times only, never the payload or the aggregate id. Read-only.
-- psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f scripts/ops/outbox-retrying-list.sql
SELECT id, event_type, consumer, attempts, last_error_code, occurred_at, next_attempt_at AS due_at
FROM outbox_events
WHERE status = 'PENDING' AND last_error_code IS NOT NULL
ORDER BY id;
