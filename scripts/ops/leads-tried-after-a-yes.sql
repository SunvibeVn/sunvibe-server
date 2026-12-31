-- property-create paper-owner spec 13.3 (PL-49): the leads on which an account without a say any more tried to withdraw in the
-- last 45 days, for the one ADMIN who opens the check of each. Read-only; no name, no phone and no user id.
-- Prints lead id|last try|last answer about old confirmations|when it was stored, in Vietnam's time, the latest try first.
-- Run it when landlord-path-status.sql counts leads_tried_after_a_yes_45_days above 0 (README C4 says what becomes of the list).
-- Usage: psql "service=<name>" -X -f scripts/ops/leads-tried-after-a-yes.sql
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

SELECT tried.lead_id, to_char(tried.last_try AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYYY-MM-DD HH24:MI'), said.answer,
       to_char(said.recorded_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYYY-MM-DD HH24:MI')
FROM (SELECT i.lead_id, max(e.occurred_at) AS last_try
      FROM inventory_intake_events e
      JOIN inventory_intakes i ON i.id = e.intake_id
      WHERE e.action = 'OWNER_WITHDRAWAL_NOT_COUNTED' AND e.occurred_at >= now() - interval '45 days'
      GROUP BY i.lead_id) tried
LEFT JOIN LATERAL (SELECT a.answer, a.recorded_at FROM inventory_old_confirmation_answers a
                   WHERE a.lead_id = tried.lead_id
                   ORDER BY a.recorded_at DESC, a.id DESC LIMIT 1) said ON true
ORDER BY tried.last_try DESC, tried.lead_id;

ROLLBACK;
