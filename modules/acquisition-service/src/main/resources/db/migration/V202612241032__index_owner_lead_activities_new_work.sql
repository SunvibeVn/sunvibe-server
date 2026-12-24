-- The History entries that can be new work, by time (acquisition-owner-lead-queue-ui day-start spec, section 8): a run every
-- 15 minutes reads the entries since the last one. A query has to spell the five types as literals to be sure to
-- use the index.
-- Alone in its file: a plain CREATE INDEX holds a SHARE lock on owner_lead_activities for its build, so writes wait and
-- reads go on. The table is expected to hold far fewer than 100,000 rows when this file runs (not counted), so the build
-- is short. The file waits at most 5 s for its lock.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_owner_lead_activities_new_work ON owner_lead_activities (occurred_at)
    WHERE type IN ('SUBMITTED', 'AUTO_ASSIGNED', 'ASSIGNED', 'REASSIGNED', 'CHECKLIST_SUBMITTED');
