-- The call-back time a History entry ended (acquisition-owner-lead-queue-ui day-start spec, DS-D4). Empty when the entry
-- ended none, as every row written before this file.
-- A nullable column without a default: PostgreSQL changes metadata only, whatever the size of the table, and an older
-- server version ignores the column. The file waits at most 5 s for its lock.
SET LOCAL lock_timeout = '5s';

ALTER TABLE owner_lead_activities ADD COLUMN completed_next_action_at TIMESTAMP WITH TIME ZONE;
