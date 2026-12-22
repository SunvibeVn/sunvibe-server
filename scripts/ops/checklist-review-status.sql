-- survey-checklist submission spec 7.4 (SV-090): before APP_SURVEY_CHECKLIST_SUBMISSIONENABLED is turned on, and before a
-- rollback. Read-only, counts only. Prints check|value|expected (README section B2).
-- Usage: psql "service=<name>" -X -f scripts/ops/checklist-review-status.sql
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

SELECT 'review_migrations_missing', (8 - count(*))::text, 'STOP unless 0' FROM flyway_schema_history
    WHERE success AND version IN ('202611041530', '202611041531', '202611041532', '202611041533', '202611041534',
                                  '202611051940', '202611051941', '202611051942')
UNION ALL SELECT 'unvalidated_constraints', count(*)::text, 'STOP unless 0' FROM pg_constraint
    WHERE conrelid IN ('survey_checklists'::regclass, 'owner_lead_activities'::regclass) AND NOT convalidated
UNION ALL SELECT 'photo_intake_paused', count(*)::text, 'STOP unless 0: a submission needs photo uploads'
    FROM survey_media_health WHERE intake_paused_since IS NOT NULL
-- The floor: one of these above 0, and no server older than the review slice may start again
UNION ALL SELECT 'submitted_checklists', count(*)::text, 'above 0: fix forward only' FROM survey_checklists
    WHERE status <> 'DRAFT'
UNION ALL SELECT 'qualified_leads', count(*)::text, 'above 0: fix forward only' FROM owner_leads WHERE status = 'QUALIFIED'
UNION ALL SELECT 'requalification_marks', count(*)::text, 'above 0: fix forward only' FROM survey_checklist_requalifications
UNION ALL SELECT 'waiting_for_review', count(*)::text, 'the reviewers'' queue' FROM survey_checklists
    WHERE status = 'SUBMITTED';

-- The measurement SV-090 asks for: script|milliseconds
SELECT script, execution_time FROM flyway_schema_history
WHERE version BETWEEN '202611041530' AND '202611041534' OR version BETWEEN '202611051940' AND '202611051942'
ORDER BY version;

ROLLBACK;
