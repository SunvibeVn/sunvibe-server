-- survey-media spec 7.4, 9.4 (SV-069): the health of the survey photos after their switches change, and the gate before a
-- rollback below the photo slice. Read-only, counts and times only. Prints check|value|expected (README section B1).
-- Usage: psql "service=<name>" -X -f scripts/ops/survey-media-status.sql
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

SELECT 'intake', coalesce(pause_reason, 'open'), 'open once every part answers' FROM survey_media_health WHERE id = 1
UNION ALL SELECT 'last_probe_ok_at', coalesce(last_probe_ok_at::text, 'never'), 'minutes ago' FROM survey_media_health WHERE id = 1
UNION ALL SELECT 'last_sweep_ok_at', coalesce(last_sweep_ok_at::text, 'never'), 'minutes ago' FROM survey_media_health WHERE id = 1
UNION ALL SELECT 'open_incidents', count(*)::text, '0' FROM survey_media_incidents WHERE resolved_at IS NULL
UNION ALL SELECT 'pending_jobs', count(*)::text, 'falls to 0' FROM survey_media_jobs WHERE state = 'PENDING'
UNION ALL SELECT 'photos_on_their_way', count(*)::text, 'falls to 0' FROM survey_media
    WHERE status IN ('AWAITING_CONTENT', 'RECEIVING', 'PROCESSING')
UNION ALL SELECT 'photos_ready', count(*)::text, '-' FROM survey_media WHERE status = 'READY'
UNION ALL SELECT 'photos_failed', count(*)::text, 'read the logs when it grows' FROM survey_media WHERE status = 'FAILED'
UNION ALL SELECT 'photos_received_ever', count(*)::text, 'above 0: fix forward only' FROM survey_media
    WHERE content_received_at IS NOT NULL
UNION ALL SELECT 'photo_history_rows', count(*)::text, 'above 0: fix forward only' FROM owner_lead_activities
    WHERE type LIKE 'CHECKLIST\_MEDIA\_%';

ROLLBACK;
