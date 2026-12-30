-- property-create paper-owner spec 13.2, 13.3 (SV-353): what the paper path of an owner has left on this database, before
-- any rollback and before the path is turned on, and what the daily clean-up has to have done. Read-only, counts only.
-- Prints check|value|expected (README C2 to C4).
-- Usage: psql "service=<name>" -X -f scripts/ops/landlord-path-status.sql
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

-- The landlord record that owns a home today (the API's day is Vietnam's): exactly one OWNER row is valid, and it names the
-- record. Two rows of the same record are no owner either, as for the API
WITH landlords AS (
    SELECT o.property_id, min(o.party_id) AS party_id
    FROM property_ownerships o
    WHERE o.relation_type = 'OWNER' AND o.valid_from <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
      AND (o.valid_to IS NULL OR o.valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)
    GROUP BY o.property_id
    HAVING count(*) = 1 AND min(o.party_id) IS NOT NULL),
-- Evidence that still holds a typed name or phone, and when it ended: the earliest of its withdrawal, its void and the stop
-- of everything that came next after it was recorded, which is the entry of the history with the number party_stops + 1
typed_evidence AS (
    SELECT p.id, least(p.withdrawn_at, p.voided_at, CASE WHEN p.party_stops < r.stops THEN (
               SELECT h.occurred_at FROM landlord_party_history h
               WHERE h.party_id = p.party_id AND h.type = 'STOPPED'
               ORDER BY h.occurred_at, h.id OFFSET p.party_stops LIMIT 1) END) AS ended_at
    FROM inventory_owner_proofs p
    JOIN landlord_parties r ON r.id = p.party_id
    WHERE num_nonnulls(p.name_on_document, p.typed_phone) > 0)
-- The four rollback lines: an older server does not know these rows
SELECT 'landlord_records', count(*)::text, 'before a rollback: 0, else roll forward' FROM landlord_parties
UNION ALL SELECT 'paper_proofs', count(*)::text, 'before a rollback: 0, else roll forward'
    FROM inventory_owner_proofs WHERE party_id IS NOT NULL
UNION ALL SELECT 'properties_without_user_owner', count(*)::text, 'before a rollback: 0, else roll forward'
    FROM properties WHERE owner_id IS NULL
UNION ALL SELECT 'withdrawal_notices_unsent', count(*)::text, 'before a rollback: 0, else roll forward'
    FROM auth_email_notifications WHERE kind = 'OWNER_WITHDRAWAL_RECORDED'
-- An acceptance is cancelled only while no result names it
UNION ALL SELECT 'completed_on_paper_not_accepted', count(*)::text, 'STOP unless 0'
    FROM inventory_intakes i
    JOIN inventory_owner_proofs p ON p.id = i.proof_id
    WHERE i.status = 'COMPLETED' AND p.party_id IS NOT NULL
      AND (p.owner_check <> 'DONE' OR p.cancelled_at IS NOT NULL)
UNION ALL SELECT 'properties_without_a_known_owner', count(*)::text, 'STOP unless 0'
    FROM properties h
    WHERE h.owner_id IS NULL AND NOT EXISTS (SELECT 1 FROM landlords l WHERE l.property_id = h.id)
UNION ALL SELECT 'completed_with_another_owner', count(*)::text, 'STOP unless 0'
    FROM inventory_intakes i
    JOIN inventory_owner_proofs p ON p.id = i.proof_id
    WHERE i.status = 'COMPLETED' AND p.party_id IS NOT NULL
      AND NOT EXISTS (SELECT 1 FROM properties h JOIN landlords l ON l.property_id = h.id
                      WHERE h.id = i.result_property_id AND h.owner_id IS NULL AND l.party_id = p.party_id)
UNION ALL SELECT 'evidence_in_force_on_discarded_record', count(*)::text, 'STOP unless 0'
    FROM inventory_owner_proofs p
    JOIN landlord_parties r ON r.id = p.party_id
    WHERE r.discarded_at IS NOT NULL AND p.withdrawn_at IS NULL AND p.voided_at IS NULL
UNION ALL SELECT 'evidence_with_more_stops_than_its_record', count(*)::text, 'STOP unless 0'
    FROM inventory_owner_proofs p
    JOIN landlord_parties r ON r.id = p.party_id
    WHERE p.party_stops > r.stops
-- The roles are those of RoleName.STAFF
UNION ALL SELECT 'deleted_staff_accounts_with_a_role', count(*)::text, '0, see C4'
    FROM users u
    WHERE u.deleted_at IS NOT NULL
      AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.id = ur.role_id
                  WHERE ur.user_id = u.id
                    AND r.name IN ('SALE', 'SALE_LEADER', 'SALES_MANAGER', 'LISTING_REVIEWER', 'ADMIN', 'SUPER_ADMIN',
                                   'EMPLOYEE', 'MANAGER', 'LEADER'))
UNION ALL SELECT 'landlord_phone_held_and_pending', count(*)::text, 'STOP unless 0'
    FROM landlord_parties held
    JOIN landlord_parties waiting ON waiting.pending_phone = held.phone AND waiting.id <> held.id
    WHERE held.discarded_at IS NULL AND waiting.discarded_at IS NULL
-- What the server never writes and a constraint may refuse: counted here, because adding it fails on such a row
UNION ALL SELECT 'forgotten_with_a_value', count(*)::text, 'STOP unless 0'
    FROM landlord_parties
    WHERE forgotten_at IS NOT NULL AND num_nonnulls(full_name, phone, pending_name, pending_phone) > 0
UNION ALL SELECT 'corrected_not_voided', count(*)::text, 'STOP unless 0'
    FROM inventory_owner_proofs WHERE corrected_at IS NOT NULL AND voided_at IS NULL
UNION ALL SELECT 'typed_value_alone', count(*)::text, 'STOP unless 0'
    FROM inventory_owner_proofs WHERE num_nonnulls(name_on_document, typed_phone) = 1
-- A recheck takes the verification from every home that the record owns today
UNION ALL SELECT 'verified_owner_of_a_record_in_recheck', count(*)::text, 'STOP unless 0'
    FROM property_ownerships o
    JOIN landlord_parties r ON r.id = o.party_id
    WHERE r.recheck_since IS NOT NULL AND o.relation_type = 'OWNER' AND o.verification_state = 'VERIFIED'
      AND o.valid_from <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
      AND (o.valid_to IS NULL OR o.valid_to >= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)
-- When evidence ended by a stop is read from this history
UNION ALL SELECT 'stops_without_their_history_row', count(*)::text, 'STOP unless 0'
    FROM landlord_parties r
    WHERE r.stops <> (SELECT count(*) FROM landlord_party_history h WHERE h.party_id = r.id AND h.type = 'STOPPED')
-- What the daily clean-up discards and erases
UNION ALL SELECT 'unused_records_not_discarded', count(*)::text, '0 a day later, else the clean-up has not run'
    FROM landlord_parties r
    WHERE r.checked_at IS NULL AND r.recheck_since IS NULL AND r.discarded_at IS NULL
      AND NOT EXISTS (SELECT 1 FROM inventory_owner_proofs p
                      WHERE p.party_id = r.id
                        AND (p.withdrawn_at IS NULL AND p.voided_at IS NULL
                             OR p.owner_check = 'DONE' AND p.cancelled_at IS NULL))
UNION ALL SELECT 'contact_kept_over_31_days', ((SELECT count(*) FROM landlord_parties
                                                WHERE discarded_at < now() - interval '31 days'
                                                  AND num_nonnulls(full_name, phone, pending_name, pending_phone) > 0)
                                               + (SELECT count(*) FROM typed_evidence
                                                  WHERE ended_at < now() - interval '31 days'))::text,
    '0, else the clean-up has not run'
UNION ALL SELECT 'live_evidence_without_its_phone', count(*)::text, 'STOP unless 0'
    FROM inventory_owner_proofs p
    JOIN landlord_parties r ON r.id = p.party_id
    WHERE p.owner_check = 'REQUIRED' AND p.withdrawn_at IS NULL AND p.voided_at IS NULL AND p.party_stops = r.stops
      AND p.typed_cleared_at IS NOT NULL
-- An owner who declined the request of an account said no as well (PL-32)
UNION ALL SELECT 'accepted_call_before_a_decline', count(*)::text, '0, else PL-32 is decided again'
    FROM inventory_owner_proofs p
    WHERE p.party_id IS NOT NULL AND p.owner_check = 'DONE' AND p.cancelled_at IS NULL
      AND EXISTS (SELECT 1 FROM inventory_owner_requests q
                  JOIN inventory_intakes i ON i.id = q.intake_id
                  WHERE i.lead_id = p.lead_id AND q.declined_at > p.confirmed_at)
-- An account without a say any more got a 404 when it withdrew (PL-49); 45 days, so that a monthly run misses none
UNION ALL SELECT 'leads_tried_after_a_yes_45_days', count(DISTINCT i.lead_id)::text,
    'known number; above 0 run leads-tried-after-a-yes.sql'
    FROM inventory_intake_events e
    JOIN inventory_intakes i ON i.id = e.intake_id
    WHERE e.action = 'OWNER_WITHDRAWAL_NOT_COUNTED' AND e.occurred_at >= now() - interval '45 days'
UNION ALL SELECT 'constraints_not_validated', count(*)::text, 'STOP unless 0'
    FROM pg_constraint
    WHERE NOT convalidated AND conrelid IN ('landlord_parties'::regclass, 'inventory_owner_proofs'::regclass,
                                            'property_ownerships'::regclass, 'properties'::regclass)
-- The sizes to know before a file that builds an index or validates a constraint
UNION ALL SELECT 'rows_properties', count(*)::text, 'known number, below 100000' FROM properties
UNION ALL SELECT 'rows_property_ownerships', count(*)::text, 'known number, below 100000' FROM property_ownerships
UNION ALL SELECT 'rows_inventory_owner_proofs', count(*)::text, 'known number, below 100000' FROM inventory_owner_proofs
UNION ALL SELECT 'rows_inventory_access_logs', count(*)::text, 'known number, below 100000' FROM inventory_access_logs;

-- What landlords answered about old confirmations (PL-49) in the month before this one, by Vietnam's calendar: a run each
-- month reads every month once and whole. Left out on a database that does not have the table yet
SELECT to_regclass('inventory_old_confirmation_answers') IS NOT NULL AS has_answers \gset
\if :has_answers
WITH bounds AS (
    SELECT (this_month - interval '1 month') AT TIME ZONE 'Asia/Ho_Chi_Minh' AS first,
           this_month AT TIME ZONE 'Asia/Ho_Chi_Minh' AS last
    FROM (SELECT date_trunc('month', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') AS this_month) today),
answers AS (
    SELECT a.answer FROM inventory_old_confirmation_answers a, bounds b
    WHERE a.recorded_at >= b.first AND a.recorded_at < b.last)
SELECT 'old_confirmation_answers_by_month_agreed', count(*)::text, 'known number of last month, few'
    FROM answers WHERE answer = 'AGREED'
UNION ALL SELECT 'old_confirmation_answers_by_month_not_agreed', count(*)::text, 'known number of last month, few'
    FROM answers WHERE answer = 'NOT_AGREED'
UNION ALL SELECT 'old_confirmation_answers_by_month_in_doubt', count(*)::text, 'known number of last month, few'
    FROM answers WHERE answer = 'IN_DOUBT';
\endif

ROLLBACK;
