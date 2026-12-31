-- E2E fixture owner leads for a LOCAL development database (acquisition-owner-lead-queue-ui spec 4.4).
-- Not a Flyway migration: never copy it under db/migration and never run it against a shared or production database.
--
-- Needs the accounts of scripts/dev/seed-e2e-accounts.sql first (E2E Sale, E2E Trưởng nhóm, E2E Admin); it stops with
-- a clear message when they are missing. It writes no password and no secret.
-- It deletes the rows of the fixtures' photos and not their files: after a second run empty the API's local photo store
-- (scripts/dev/run-e2e-media-api starts with a fresh one), or the clean-up finds unknown files and pauses the uploads.
--
-- Fifteen leads of Đà Nẵng (province 48), each with its consent record and its SUBMITTED history entry:
--   no  lead id                      request code  status      who holds it / what it shows
--   L1  01JE2EHEAD0000000000000001   SV-E2EA-AA2A  NEW         nobody (unassigned), with coordinates
--   L2  01JE2EHEAD0000000000000002   SV-E2EA-AA2B  ASSIGNED    E2E Sale; ward An Hải, the ward E2E Sale looks after
--   L3  01JE2EHEAD0000000000000003   SV-E2EA-AA2C  CONTACTED   E2E Sale; next action time in the past
--   L4  01JE2EHEAD0000000000000004   SV-E2EA-AA2D  ON_HOLD     E2E Sale
--   L5  01JE2EHEAD0000000000000005   SV-E2EA-AA2E  ASSIGNED    E2E Trưởng nhóm (the SALE_LEADER seed)
--   L6  01JE2EHEAD0000000000000006   SV-E2EA-AA2F  REJECTED    nobody; closed with a reason
--   L7  01JE2EHEAD0000000000000007   SV-E2EA-AA2G  ASSIGNED    E2E Sale; same phone as L8
--   L8  01JE2EHEAD0000000000000008   SV-E2EA-AA2H  ASSIGNED    E2E Sale; same phone as L7, possible duplicate of L7
--   L9  01JE2EHEAD0000000000000009   SV-E2EA-AA2J  ASSIGNED    E2E Sale; without coordinates
--   L10 01JE2EHEAD0000000000000010   SV-E2EA-AA2K  NEW         nobody (unassigned), with coordinates
--   L11 01JE2EHEAD0000000000000011   SV-E2EA-AA2L  CONTACTED   E2E Sale; long-term rent with a pin, ready for a survey
--   L12 01JE2EHEAD0000000000000012   SV-E2EA-AA2M  ASSIGNED    E2E Sale; for sale, ready for a requirement change
--   L13 01JE2EHEAD0000000000000013   SV-E2EA-AA2N  SURVEY_SCHEDULED  E2E Sale; long-term rent with a pin, visited
--                                                             yesterday 09:00 (Vietnam time), ready for a checklist
--   L14 01JE2EHEAD0000000000000014   SV-E2EA-AA2P  SURVEY_SCHEDULED  E2E Sale; long-term rent of rooms, visited
--                                                             yesterday 09:00, for the survey photo flows (survey-media)
--   L15 01JE2EHEAD0000000000000015   SV-E2EA-AA2Q  SURVEY_SCHEDULED  E2E Sale; long-term rent, visited yesterday 09:00,
--                                                             for the review flow (survey-checklist submission)
-- Leads L2 to L5, L7 to L9 and L11 to L15 also have the ASSIGNED history entry made by E2E Trưởng nhóm. L3, L4, L6,
-- L11, L13, L14 and L15 have the STATUS_CHANGED entry that moved them to their status. Consent records are
-- 01JE2EHCNT00000000000000nn (nn = 01..15).
-- L13, L14 and L15 each have one survey: appointments 01JE2ESVAPPT00000000000013, ..14 and ..15, booked two
-- days ago and visited yesterday by E2E Sale (an own visit record, revision 1, the BOOKED and VISITED events), with
-- their SURVEY_BOOKED and SURVEY_VISITED history entries; their submissions hold a monthly asking price and the
-- available-from date of the lead (survey-checklist PD-7).
-- History ids are 20261018000001.., 20261018000101.., 20261018000201.., the territory change is 20261018000301, L13's
-- survey entries are 20261018000401 and 20261018000402, its revision 20261018000501 and its events 20261018000601 and
-- 20261018000602; L14's survey entries are 20261018000701 and 20261018000702, its revision 20261018000703 and its
-- events 20261018000704 and 20261018000705; L15's survey entries are 20261018000801 and 20261018000802, its revision
-- 20261018000803 and its events 20261018000804 and 20261018000805.
-- One ward is held: An Hải (20275, first by the Vietnamese collator when written), by E2E Sale, with its change
-- (acquisition-owner-lead-queue BR-10); every other ward an E2E seed account held is freed.
-- Times are relative to the moment of the run (a re-run moves them); versions follow what the application writes.
--
-- Idempotent: a re-run deletes the rows with the fixed ids above and inserts them again, whatever happened to them
-- since. Rows of these leads that other code added (history, access logs, idempotency keys, the duplicate links the
-- lead itself owns, requirement changes, survey appointments with their revisions, events, resumptions and access logs,
-- survey checklists with their groups, takeovers and saves, survey photos with their sets, jobs and variants, survey
-- security events, inventory intakes with the properties they created, brokerage agreements that name one of these
-- leads as a basis lead with their versions, history and access logs, the listings of those agreements with their
-- revisions and history, the landlord records that only these leads name) go with them, and so do the photo read budgets
-- and body slots of the E2E seed accounts. Wards held by an E2E seed account are freed first (an interrupted admin e2e
-- run); wards of other holders are left as they are. The change rows the application writes for An Hải stay as history.
-- It never changes any other lead, consent, user or territory. It refuses, before any change, when another lead
-- already uses one of the request codes, when a lead outside the fixture names one of these leads as its original
-- or owns a duplicate link to one, or when ward An Hải is held by someone who is not an E2E seed account.
--
-- Run after the accounts seed (bash; DATABASE_URL is a libpq URL, not the JDBC DB_URL):
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v target=local -f scripts/dev/seed-e2e-owner-leads.sql
-- It refuses a server that is not on this machine (psql host other than localhost, 127.0.0.1, ::1 or a Unix
-- socket) even with -v target=local. It ends by printing the row counts of the fixtures.

\set ON_ERROR_STOP on

-- The file is UTF-8 (names with diacritics); psql on Windows would use the console code page.
\encoding UTF8

-- Guard: refuse to run, before any change, unless -v target=local is given.
\if :{?target}
\else
\set target ''
\endif
SELECT :'target' = 'local' AS seed_target_is_local \gset
\if :seed_target_is_local
\else
DO $$
BEGIN
    RAISE EXCEPTION 'seed-e2e-owner-leads.sql refused: it runs only against a local database, pass -v target=local';
END
$$;
\endif

-- Guard: refuse to run, before any statement that carries a password or writes, against a server that is not on
-- this machine (a DATABASE_URL pointing at a shared database). HOST is psql's own variable: the host name or address
-- connected to, or the socket directory (starts with /) for a Unix socket.
SELECT :'HOST' IN ('localhost', '127.0.0.1', '::1') OR :'HOST' LIKE '/%' AS seed_host_is_local \gset
\if :seed_host_is_local
\else
DO $$
BEGIN
    RAISE EXCEPTION 'seed-e2e-owner-leads.sql refused: the server is not on this machine';
END
$$;
\endif

\set sale_id '01JE2EACCT0000000000000002'
\set leader_id '01JE2EACCT0000000000000003'
\set admin_id '01JE2EACCT0000000000000004'
\set territory_ward '20275'

-- The accounts seed must have run: the fixtures point at its users.
SELECT count(*) = 3 AS seed_users_present
FROM users
WHERE id IN (:'sale_id', :'leader_id', :'admin_id') AND deleted_at IS NULL \gset
\if :seed_users_present
\else
DO $$
BEGIN
    RAISE EXCEPTION 'seed-e2e-owner-leads.sql refused: run scripts/dev/seed-e2e-accounts.sql first (users 01JE2EACCT0000000000000002, 01JE2EACCT0000000000000003 and 01JE2EACCT0000000000000004 are missing)';
END
$$;
\endif

BEGIN;

-- The fixture leads: one row each, everything else is derived from it below.
CREATE TEMPORARY TABLE seed_leads (
    n INTEGER NOT NULL,
    id VARCHAR(26) NOT NULL,
    request_code VARCHAR(12) NOT NULL,
    status VARCHAR(30) NOT NULL,
    intent VARCHAR(20) NOT NULL,
    contact_name VARCHAR(100) NOT NULL,
    phone VARCHAR(16) NOT NULL,
    email VARCHAR(254),
    ward_code VARCHAR(10) NOT NULL,
    address_detail VARCHAR(255) NOT NULL,
    address_key VARCHAR(255) NOT NULL,
    latitude NUMERIC(9, 6),
    longitude NUMERIC(9, 6),
    property_type VARCHAR(20),
    price_amount NUMERIC(15, 0),
    price_unit VARCHAR(10),
    available_from DATE,
    notes VARCHAR(1000),
    callback VARCHAR(100),
    assigned_user_id VARCHAR(26),
    next_action_at TIMESTAMP WITH TIME ZONE,
    close_reason VARCHAR(500),
    version BIGINT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
) ON COMMIT DROP;

INSERT INTO seed_leads (n, id, request_code, status, intent, contact_name, phone, email, ward_code, address_detail,
                        address_key, latitude, longitude, property_type, price_amount, price_unit, available_from,
                        notes, callback, assigned_user_id, next_action_at, close_reason, version, created_at,
                        updated_at)
VALUES
    (1, '01JE2EHEAD0000000000000001', 'SV-E2EA-AA2A', 'NEW', 'LONG_TERM_RENT', 'Nguyễn Thị Lan', '+84912000001',
     'lan.e2e@example.com', '20242', '12 Bạch Đằng, căn A-1203', '12 bạch đằng, căn a-1203', 16.067800, 108.220800,
     'APARTMENT', 15000000, 'MONTH', DATE '2026-12-01', 'Có nội thất', 'Buổi tối', NULL, NULL, NULL, 0,
     now() - interval '6 days', now() - interval '6 days'),
    (2, '01JE2EHEAD0000000000000002', 'SV-E2EA-AA2B', 'ASSIGNED', 'SHORT_TERM_RENT', 'Trần Văn Minh',
     '+84912000002', NULL, '20275', '88 Võ Văn Kiệt', '88 võ văn kiệt', 16.081200, 108.245300, 'HOMESTAY',
     800000, 'NIGHT', NULL, NULL, NULL, :'sale_id', NULL, NULL, 1,
     now() - interval '5 days', now() - interval '5 days' + interval '1 hour'),
    (3, '01JE2EHEAD0000000000000003', 'SV-E2EA-AA2C', 'CONTACTED', 'LONG_TERM_RENT', 'Lê Thị Hạnh',
     '+84912000003', 'hanh.e2e@example.com', '20263', '5 Hoàng Sa', '5 hoàng sa', 16.098700, 108.241100,
     'CONDOTEL', 9000000, 'MONTH', DATE '2026-11-15', 'Gần biển', 'Sáng', :'sale_id',
     now() - interval '1 day', NULL, 2,
     now() - interval '4 days', now() - interval '3 days'),
    (4, '01JE2EHEAD0000000000000004', 'SV-E2EA-AA2D', 'ON_HOLD', 'SALE', 'Phạm Quốc Bảo', '+84912000004', NULL,
     '20285', '120 Lê Văn Hiến', '120 lê văn hiến', 15.987300, 108.263400, 'HOUSE', 4200000000, 'TOTAL', NULL,
     NULL, NULL, :'sale_id', NULL, NULL, 2,
     now() - interval '4 days', now() - interval '3 days'),
    (5, '01JE2EHEAD0000000000000005', 'SV-E2EA-AA2E', 'ASSIGNED', 'LONG_TERM_RENT', 'Võ Thị Thu', '+84912000005',
     NULL, '20209', '33 Lê Duẩn', '33 lê duẩn', 16.066500, 108.211200, 'WHOLE_BUILDING', 18000000, 'MONTH', NULL,
     NULL, 'Chiều', :'leader_id', NULL, NULL, 1,
     now() - interval '3 days', now() - interval '3 days' + interval '1 hour'),
    (6, '01JE2EHEAD0000000000000006', 'SV-E2EA-AA2F', 'REJECTED', 'SALE', 'Đặng Văn Hùng', '+84912000006', NULL,
     '20260', '9 Cách Mạng Tháng Tám', '9 cách mạng tháng tám', 16.021500, 108.208800, NULL, NULL, NULL, NULL,
     NULL, NULL, NULL, NULL, 'Chủ nhà không còn nhu cầu', 1,
     now() - interval '3 days', now() - interval '3 days' + interval '2 hours'),
    (7, '01JE2EHEAD0000000000000007', 'SV-E2EA-AA2G', 'ASSIGNED', 'LONG_TERM_RENT', 'Hoàng Thị Mai',
     '+84912000007', 'mai.e2e@example.com', '20314', '45 Nguyễn Văn Linh', '45 nguyễn văn linh', 16.012400,
     108.177600, 'APARTMENT', 11000000, 'MONTH', NULL, NULL, NULL, :'sale_id', NULL, NULL, 1,
     now() - interval '3 days', now() - interval '3 days' + interval '1 hour'),
    (8, '01JE2EHEAD0000000000000008', 'SV-E2EA-AA2H', 'ASSIGNED', 'LONG_TERM_RENT', 'Hoàng Thị Mai',
     '+84912000007', 'mai.e2e@example.com', '20314', '47 Nguyễn Văn Linh', '47 nguyễn văn linh', 16.012600,
     108.177900, 'APARTMENT', 8000000, 'MONTH', NULL, 'Căn thứ hai của cùng chủ nhà', NULL, :'sale_id', NULL, NULL,
     1, now() - interval '2 days', now() - interval '2 days' + interval '1 hour'),
    (9, '01JE2EHEAD0000000000000009', 'SV-E2EA-AA2J', 'ASSIGNED', 'SHORT_TERM_RENT', 'Bùi Văn Sơn',
     '+84912000009', NULL, '20332', 'Thôn Hòa Tiến', 'thôn hòa tiến', NULL, NULL, NULL, 600000, 'NIGHT', NULL,
     NULL, NULL, :'sale_id', NULL, NULL, 1,
     now() - interval '2 days', now() - interval '2 days' + interval '1 hour'),
    (10, '01JE2EHEAD0000000000000010', 'SV-E2EA-AA2K', 'NEW', 'SHORT_TERM_RENT', 'Ngô Thị Yến', '+84912000010',
     'yen.e2e@example.com', '20197', '70 Nguyễn Lương Bằng', '70 nguyễn lương bằng', 16.075300, 108.150400,
     'VILLA', 700000, 'NIGHT', NULL, NULL, NULL, NULL, NULL, NULL, 0,
     now() - interval '1 day', now() - interval '1 day'),
    (11, '01JE2EHEAD0000000000000011', 'SV-E2EA-AA2L', 'CONTACTED', 'LONG_TERM_RENT', 'Đỗ Thị Hoa',
     '+84912000011', NULL, '20242', '25 Trần Phú', '25 trần phú', 16.071500, 108.223900, 'APARTMENT', 10000000,
     'MONTH', NULL, NULL, NULL, :'sale_id', NULL, NULL, 2,
     now() - interval '2 days', now() - interval '1 day'),
    (12, '01JE2EHEAD0000000000000012', 'SV-E2EA-AA2M', 'ASSIGNED', 'SALE', 'Lý Văn Phúc', '+84912000012', NULL,
     '20257', '18 Núi Thành', '18 núi thành', 16.043200, 108.219500, 'HOUSE', 3500000000, 'TOTAL', NULL, NULL,
     NULL, :'sale_id', NULL, NULL, 1,
     now() - interval '1 day', now() - interval '1 day' + interval '1 hour'),
    (13, '01JE2EHEAD0000000000000013', 'SV-E2EA-AA2N', 'SURVEY_SCHEDULED', 'LONG_TERM_RENT', 'Phan Thị Ngọc',
     '+84912000013', 'ngoc.e2e@example.com', '20242', '40 Bạch Đằng', '40 bạch đằng', 16.072100, 108.224800,
     'HOUSE', 14000000, 'MONTH', (now() + interval '30 days')::date, 'Nhà nguyên căn', NULL, :'sale_id', NULL,
     NULL, 4, now() - interval '3 days', now() - interval '3 days'),
    (14, '01JE2EHEAD0000000000000014', 'SV-E2EA-AA2P', 'SURVEY_SCHEDULED', 'LONG_TERM_RENT', 'Trịnh Văn Khoa',
     '+84912000014', 'khoa.e2e@example.com', '20242', '58 Bạch Đằng', '58 bạch đằng', 16.073400, 108.225100,
     'HOUSE', 4500000, 'MONTH', (now() + interval '20 days')::date, 'Cho thuê từng phòng', NULL, :'sale_id', NULL,
     NULL, 4, now() - interval '3 days', now() - interval '3 days'),
    (15, '01JE2EHEAD0000000000000015', 'SV-E2EA-AA2Q', 'SURVEY_SCHEDULED', 'LONG_TERM_RENT', 'Đoàn Thị Hạnh',
     '+84912000015', 'hanh.e2e@example.com', '20242', '76 Bạch Đằng', '76 bạch đằng', 16.074600, 108.225400,
     'HOUSE', 12000000, 'MONTH', (now() + interval '25 days')::date, 'Nhà nguyên căn', NULL, :'sale_id', NULL,
     NULL, 4, now() - interval '3 days', now() - interval '3 days');

-- The wards and the province must be in the catalog (the property migrations seed them).
DO $$
BEGIN
    IF (SELECT count(*) FROM seed_leads s JOIN wards w ON w.code = s.ward_code AND w.province_code = '48') <> 15 THEN
        RAISE EXCEPTION 'seed-e2e-owner-leads.sql: a ward of Đà Nẵng is missing from the catalog; run the Flyway migrations first';
    END IF;
END
$$;

-- Refuse when another lead already uses one of the request codes, when a lead outside the fixture points at one of
-- the fixture leads as its original, or when the territory ward is held by a real person.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM owner_leads l JOIN seed_leads s ON s.request_code = l.request_code AND s.id <> l.id) THEN
        RAISE EXCEPTION 'seed-e2e-owner-leads.sql refused: another lead already uses one of the SV-E2EA request codes';
    END IF;
    IF EXISTS (SELECT 1 FROM owner_leads l JOIN seed_leads s ON s.id = l.duplicate_of_lead_id
               WHERE l.id NOT IN (SELECT id FROM seed_leads)) THEN
        RAISE EXCEPTION 'seed-e2e-owner-leads.sql refused: a lead outside the fixture is marked as a duplicate of a fixture lead';
    END IF;
    IF EXISTS (SELECT 1 FROM owner_lead_duplicate_candidates
               WHERE candidate_lead_id IN (SELECT id FROM seed_leads)
                 AND lead_id NOT IN (SELECT id FROM seed_leads)) THEN
        RAISE EXCEPTION 'seed-e2e-owner-leads.sql refused: a lead outside the fixture has a duplicate link to a fixture lead; delete that link or that lead first';
    END IF;
    IF EXISTS (SELECT 1 FROM sale_territories WHERE ward_code = '20275' AND user_id NOT LIKE '01JE2EACCT%') THEN
        RAISE EXCEPTION 'seed-e2e-owner-leads.sql refused: ward An Hải (20275) is held by an account that is not an E2E seed account; free it first';
    END IF;
END
$$;

-- What a brokerage-agreement run left on the fixture leads (brokerage-agreement E05-S2 spec S2-D16): every agreement
-- whose row or any of whose versions names a fixture lead as its basis lead, so the agreement E2E test can run again.
-- The agreement ids are captured first, then their rows go, children first. An agreement whose basis leads are all
-- outside the fixture is kept.
CREATE TEMP TABLE seed_agreement_rows ON COMMIT DROP AS
    SELECT id FROM brokerage_agreements WHERE basis_lead_id IN (SELECT id FROM seed_leads)
    UNION
    SELECT agreement_id FROM brokerage_agreement_versions WHERE basis_lead_id IN (SELECT id FROM seed_leads);
-- The listings of those agreements go first, their history and revisions before them (listing-publish E06-S1 plan
-- decision E06S1-P12): listing rows name an agreement by id only, so nothing else removes them.
-- Before all of them the public copies of their photos, and the image rows that name a copy (listing-publish E06-S14 spec
-- 5.2): the key from a copy to its photo has no cascade, so that no photo can go while its copy may still be public. The
-- files themselves are the local store's; its sweep removes what has no record.
DELETE FROM listing_publication_photos WHERE listing_id IN
    (SELECT id FROM listings WHERE agreement_id IN (SELECT id FROM seed_agreement_rows));
DELETE FROM listing_photo_copies WHERE listing_id IN
    (SELECT id FROM listings WHERE agreement_id IN (SELECT id FROM seed_agreement_rows));
DELETE FROM listing_history WHERE listing_id IN
    (SELECT id FROM listings WHERE agreement_id IN (SELECT id FROM seed_agreement_rows));
DELETE FROM listing_revisions WHERE listing_id IN
    (SELECT id FROM listings WHERE agreement_id IN (SELECT id FROM seed_agreement_rows));
DELETE FROM listings WHERE agreement_id IN (SELECT id FROM seed_agreement_rows);
DELETE FROM brokerage_agreement_access_logs WHERE agreement_id IN (SELECT id FROM seed_agreement_rows);
DELETE FROM brokerage_agreement_events WHERE agreement_id IN (SELECT id FROM seed_agreement_rows);
DELETE FROM brokerage_agreement_versions WHERE agreement_id IN (SELECT id FROM seed_agreement_rows);
DELETE FROM brokerage_agreements WHERE id IN (SELECT id FROM seed_agreement_rows);

-- What an inventory-intake run left on the fixture leads (property-create intake plan Task A17): the properties it
-- created go too, because a leftover would open a case on the next CREATE. The rows of the result are captured first,
-- then the intake rows go, children first; a COMPLETED row must name a proof, so it is abandoned before its proof goes.
CREATE TEMP TABLE seed_intake_rows ON COMMIT DROP AS
    SELECT id, result_property_id FROM inventory_intakes WHERE lead_id IN (SELECT id FROM seed_leads);
-- The landlord records that evidence, ownership rows or history of these leads name (property-create paper-owner spec
-- 12.2), captured before those rows go.
CREATE TEMP TABLE seed_landlord_rows ON COMMIT DROP AS
    SELECT party_id AS id FROM inventory_owner_proofs
        WHERE party_id IS NOT NULL AND intake_id IN (SELECT id FROM seed_intake_rows)
    UNION
    SELECT party_id FROM property_ownerships
        WHERE party_id IS NOT NULL AND property_id IN (SELECT result_property_id FROM seed_intake_rows)
    UNION
    SELECT party_id FROM landlord_party_history WHERE lead_id IN (SELECT id FROM seed_leads);
CREATE TEMP TABLE seed_case_rows ON COMMIT DROP AS
    SELECT id FROM inventory_duplicate_cases
    WHERE intake_id IN (SELECT id FROM seed_intake_rows) OR candidate_intake_id IN (SELECT id FROM seed_intake_rows)
       OR candidate_property_id IN (SELECT result_property_id FROM seed_intake_rows);
DELETE FROM inventory_case_owner_answers
    WHERE case_id IN (SELECT id FROM seed_case_rows)
       OR waiting_proof_id IN (SELECT id FROM inventory_owner_proofs
                               WHERE intake_id IN (SELECT id FROM seed_intake_rows));
DELETE FROM inventory_intake_events WHERE intake_id IN (SELECT id FROM seed_intake_rows);
DELETE FROM inventory_suspensions WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM inventory_duplicate_cases WHERE id IN (SELECT id FROM seed_case_rows);
DELETE FROM inventory_unit_mappings WHERE intake_id IN (SELECT id FROM seed_intake_rows);
DELETE FROM inventory_access_logs WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM inventory_owner_withdrawals WHERE intake_id IN (SELECT id FROM seed_intake_rows);
UPDATE inventory_intakes SET status = 'ABANDONED', proof_id = NULL WHERE id IN (SELECT id FROM seed_intake_rows);
DELETE FROM inventory_old_confirmation_answers
    WHERE proof_id IN (SELECT id FROM inventory_owner_proofs WHERE intake_id IN (SELECT id FROM seed_intake_rows));
DELETE FROM inventory_owner_proofs WHERE intake_id IN (SELECT id FROM seed_intake_rows);
DELETE FROM inventory_owner_requests WHERE intake_id IN (SELECT id FROM seed_intake_rows);
DELETE FROM inventory_intakes WHERE id IN (SELECT id FROM seed_intake_rows);
DELETE FROM units WHERE property_id IN (SELECT result_property_id FROM seed_intake_rows);
DELETE FROM property_ownerships WHERE property_id IN (SELECT result_property_id FROM seed_intake_rows);
DELETE FROM properties WHERE id IN (SELECT result_property_id FROM seed_intake_rows);
-- Last, the landlord records that nothing else names any more; one that another lead uses stays with its history.
DELETE FROM seed_landlord_rows s
    WHERE EXISTS (SELECT 1 FROM inventory_owner_proofs p WHERE p.party_id = s.id)
       OR EXISTS (SELECT 1 FROM property_ownerships o WHERE o.party_id = s.id)
       OR EXISTS (SELECT 1 FROM inventory_case_owner_answers a
                  WHERE s.id IN (a.waiting_party_id, a.other_party_id, a.target_party_id))
       OR EXISTS (SELECT 1 FROM landlord_party_history h
                  WHERE h.party_id = s.id AND h.lead_id NOT IN (SELECT id FROM seed_leads));
DELETE FROM landlord_party_history WHERE party_id IN (SELECT id FROM seed_landlord_rows);
DELETE FROM landlord_parties WHERE id IN (SELECT id FROM seed_landlord_rows);

-- Delete the fixture rows (and only them), children first: the survey rows of the fixture leads, their requirement
-- changes, then the lead rows.
DELETE FROM survey_security_events WHERE lead_id IN (SELECT id FROM seed_leads);
-- survey-checklist submission: the insert-only review rows of the fixture leads' revisions, first, as they point at
-- the photos and the checklists.
DELETE FROM survey_checklist_requalifications
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_checklist_evidence_rejections
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_checklist_decisions
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_checklist_evidence
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_checklist_submissions
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_checklist_media_selections
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
-- survey-media (spec 6.4): the photo read budgets and body slots of the E2E seed accounts, then the jobs, variants,
-- photos and media sets of the fixture leads' checklists, before the checklists.
DELETE FROM survey_media_read_budgets WHERE user_id LIKE '01JE2EACCT%';
DELETE FROM survey_media_body_slots WHERE user_id LIKE '01JE2EACCT%';
DELETE FROM survey_media_jobs
WHERE media_id IN (SELECT m.id FROM survey_media m JOIN survey_checklists c ON c.id = m.checklist_id
                   WHERE c.lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_media_variants
WHERE media_id IN (SELECT m.id FROM survey_media m JOIN survey_checklists c ON c.id = m.checklist_id
                   WHERE c.lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_media
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_media_sets
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_checklist_saves
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_checklist_takeovers
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_checklist_groups
WHERE checklist_id IN (SELECT id FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_checklists WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM survey_access_logs WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM survey_resumptions WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM survey_appointment_events
WHERE appointment_id IN (SELECT id FROM survey_appointments WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_appointment_revisions
WHERE appointment_id IN (SELECT id FROM survey_appointments WHERE lead_id IN (SELECT id FROM seed_leads));
DELETE FROM survey_appointments WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM owner_lead_intent_changes WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM owner_lead_access_logs WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM owner_lead_activities WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM owner_lead_duplicate_candidates
WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM owner_intake_idempotency_keys WHERE lead_id IN (SELECT id FROM seed_leads);
DELETE FROM owner_leads WHERE id IN (SELECT id FROM seed_leads);
DELETE FROM consent_records WHERE id IN (SELECT '01JE2EHCNT' || substr(id, 11) FROM seed_leads);
-- Territories: An Hải (checked above to be held by nobody or an E2E account), and any other ward an E2E seed account
-- holds (left by an interrupted admin e2e run) is freed; wards of other holders are left as they are.
DELETE FROM sale_territories
WHERE ward_code = :'territory_ward' OR user_id LIKE '01JE2EACCT%';
-- Only the fixed change row goes: the change rows the application writes for An Hải stay as history.
DELETE FROM sale_territory_changes WHERE id = 20261018000301;

-- Consent: one record per lead, the current notice, accepted when the lead was sent (no IP or user agent hash).
INSERT INTO consent_records (id, notice_version, purpose, channel, ip_hash, user_agent_hash, accepted_at)
SELECT '01JE2EHCNT' || substr(id, 11), 'owner-intake-2026-10', 'OWNER_INTAKE_CONTACT', 'WEB', NULL, NULL, created_at
FROM seed_leads;

-- The leads. The snapshot is the form as the owner sent it (same fields as the public intake request).
INSERT INTO owner_leads (id, request_code, status, intent, source, contact_name, phone_normalized, email,
                         province_code, province_name, ward_code, ward_name, address_detail, address_key,
                         latitude, longitude, property_type, asking_price_amount, asking_price_unit, available_from,
                         notes, preferred_callback_time, consent_record_id, submission_snapshot, assigned_user_id,
                         next_action_at, duplicate_of_lead_id, close_reason, created_at, updated_at, version)
SELECT s.id, s.request_code, s.status, s.intent, 'WEB', s.contact_name, s.phone, s.email,
       p.code, p.name, w.code, w.name, s.address_detail, s.address_key,
       s.latitude, s.longitude, s.property_type, s.price_amount, s.price_unit, s.available_from,
       s.notes, s.callback, '01JE2EHCNT' || substr(s.id, 11),
       json_build_object(
           'contactName', s.contact_name,
           'phone', '0' || substr(s.phone, 4),
           'email', s.email,
           'intent', s.intent,
           'provinceCode', p.code,
           'wardCode', w.code,
           'addressDetail', s.address_detail,
           'latitude', s.latitude,
           'longitude', s.longitude,
           'propertyType', s.property_type,
           'askingPrice', CASE WHEN s.price_amount IS NULL THEN NULL
                               ELSE json_build_object('amount', s.price_amount, 'currency', 'VND',
                                                      'unit', s.price_unit) END,
           'availableFrom', s.available_from,
           'notes', s.notes,
           'preferredCallbackTime', s.callback,
           'consent', json_build_object('accepted', true, 'noticeVersion', 'owner-intake-2026-10'))::text,
       s.assigned_user_id, s.next_action_at, NULL, s.close_reason, s.created_at, s.updated_at, s.version
FROM seed_leads s
JOIN wards w ON w.code = s.ward_code
JOIN provinces p ON p.code = w.province_code;

-- Possible duplicate: L8 repeats the phone of the open lead L7, as the intake records it (the newer lead points at
-- the older open one).
INSERT INTO owner_lead_duplicate_candidates (lead_id, candidate_lead_id, detected_at)
SELECT l8.id, l7.id, l8.created_at
FROM seed_leads l8
JOIN seed_leads l7 ON l7.n = 7
WHERE l8.n = 8;

-- History: SUBMITTED for every lead (no actor), ASSIGNED by the leader for the assigned ones, and the status change
-- that moved L3, L4, L6, L11, L13, L14 and L15 to their status.
INSERT INTO owner_lead_activities (id, lead_id, type, actor_user_id, from_status, to_status, from_assignee_id,
                                   to_assignee_id, note, next_action_at, occurred_at)
SELECT 20261018000000 + n, id, 'SUBMITTED', NULL, NULL, NULL, NULL, NULL, NULL, NULL, created_at
FROM seed_leads;

INSERT INTO owner_lead_activities (id, lead_id, type, actor_user_id, from_status, to_status, from_assignee_id,
                                   to_assignee_id, note, next_action_at, occurred_at)
SELECT 20261018000100 + n, id, 'ASSIGNED', :'leader_id', 'NEW', 'ASSIGNED', NULL, assigned_user_id, NULL, NULL,
       created_at + interval '1 hour'
FROM seed_leads
WHERE n IN (2, 3, 4, 5, 7, 8, 9, 11, 12, 13, 14, 15);

INSERT INTO owner_lead_activities (id, lead_id, type, actor_user_id, from_status, to_status, from_assignee_id,
                                   to_assignee_id, note, next_action_at, occurred_at)
VALUES (20261018000203, '01JE2EHEAD0000000000000003', 'STATUS_CHANGED', :'sale_id', 'ASSIGNED', 'CONTACTED', NULL,
        NULL, 'Đã gọi lần đầu, hẹn gọi lại.', now() - interval '1 day', now() - interval '3 days'),
       (20261018000204, '01JE2EHEAD0000000000000004', 'STATUS_CHANGED', :'sale_id', 'ASSIGNED', 'ON_HOLD', NULL,
        NULL, 'Chủ nhà chưa sẵn sàng, tạm hoãn.', NULL, now() - interval '3 days'),
       (20261018000206, '01JE2EHEAD0000000000000006', 'STATUS_CHANGED', :'leader_id', 'NEW', 'REJECTED', NULL,
        NULL, NULL, NULL, now() - interval '3 days' + interval '2 hours'),
       (20261018000211, '01JE2EHEAD0000000000000011', 'STATUS_CHANGED', :'sale_id', 'ASSIGNED', 'CONTACTED', NULL,
        NULL, 'Chủ nhà đồng ý cho khảo sát.', NULL, now() - interval '1 day'),
       (20261018000213, '01JE2EHEAD0000000000000013', 'STATUS_CHANGED', :'sale_id', 'ASSIGNED', 'CONTACTED', NULL,
        NULL, 'Chủ nhà hẹn khảo sát.', NULL, now() - interval '3 days' + interval '2 hours'),
       (20261018000214, '01JE2EHEAD0000000000000014', 'STATUS_CHANGED', :'sale_id', 'ASSIGNED', 'CONTACTED', NULL,
        NULL, 'Chủ nhà hẹn khảo sát các phòng.', NULL, now() - interval '3 days' + interval '2 hours'),
       (20261018000215, '01JE2EHEAD0000000000000015', 'STATUS_CHANGED', :'sale_id', 'ASSIGNED', 'CONTACTED', NULL,
        NULL, 'Chủ nhà hẹn khảo sát.', NULL, now() - interval '3 days' + interval '2 hours');

-- The surveys of L13, L14 and L15, as the application writes them: booked by E2E Sale two days ago at the lead's place
-- (the History moves the lead to SURVEY_SCHEDULED), arrived at yesterday 09:00 Vietnam time and recorded as an own
-- visit at 10:00 (the History keeps the status). Times are relative to the run; each lead's last change is its visit
-- record.
CREATE TEMPORARY TABLE seed_visit ON COMMIT DROP AS
SELECT v.id::VARCHAR(26) AS id,
       v.lead_id::VARCHAR(26) AS lead_id,
       v.revision_id, v.booked_event_id, v.visited_event_id, v.booked_activity_id, v.visited_activity_id,
       now() - interval '2 days' AS booked_at,
       ((date_trunc('day', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') - interval '15 hours')
           AT TIME ZONE 'Asia/Ho_Chi_Minh') AS arrived_at,
       ((date_trunc('day', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') - interval '14 hours')
           AT TIME ZONE 'Asia/Ho_Chi_Minh') AS recorded_at
FROM (VALUES ('01JE2ESVAPPT00000000000013', '01JE2EHEAD0000000000000013', 20261018000501, 20261018000601,
              20261018000602, 20261018000401, 20261018000402),
             ('01JE2ESVAPPT00000000000014', '01JE2EHEAD0000000000000014', 20261018000703, 20261018000704,
              20261018000705, 20261018000701, 20261018000702),
             ('01JE2ESVAPPT00000000000015', '01JE2EHEAD0000000000000015', 20261018000803, 20261018000804,
              20261018000805, 20261018000801, 20261018000802))
     AS v(id, lead_id, revision_id, booked_event_id, visited_event_id, booked_activity_id, visited_activity_id);

UPDATE owner_leads l SET updated_at = v.recorded_at
FROM seed_visit v
WHERE l.id = v.lead_id;

INSERT INTO survey_appointments (id, lead_id, appointment_no, kind, previous_visit_id, resurvey_reason, intent,
                                 intent_cycle, status, start_at, duration_minutes, meeting_address,
                                 meeting_province_code, meeting_province_name, meeting_ward_code, meeting_ward_name,
                                 meeting_latitude, meeting_longitude, access_note, on_site_contact_name,
                                 on_site_contact_role, current_revision_no, lead_address_detail, lead_province_code,
                                 lead_province_name, lead_ward_code, lead_ward_name, lead_latitude, lead_longitude,
                                 location_reason, surveyor_user_id, confirmation_state, confirmation_cause,
                                 ever_confirmed, confirmation_changed_by, confirmation_changed_at, confirmation_note,
                                 visit_record_kind, performed_by, arrived_at, visit_revision_no, visit_note,
                                 visit_recorded_by, visit_recorded_at, proxy_reason, basis_confirmed_on, basis_text,
                                 cancel_reason, cancel_description, cancelled_by, cancelled_at, created_by, created_at,
                                 updated_at, version)
SELECT v.id, l.id, 1, 'FIRST', NULL, NULL, l.intent, l.intent_cycle, 'VISITED', v.arrived_at, 60, l.address_detail,
       l.province_code, l.province_name, l.ward_code, l.ward_name, l.latitude, l.longitude, NULL, NULL, NULL, 1,
       l.address_detail, l.province_code, l.province_name, l.ward_code, l.ward_name, l.latitude, l.longitude, NULL,
       :'sale_id', 'UNCONFIRMED', 'NEW', false, :'sale_id', v.booked_at, NULL, 'OWN', :'sale_id', v.arrived_at, 1,
       'Đã gặp chủ nhà, xem toàn bộ căn nhà.', :'sale_id', v.recorded_at, NULL, NULL, NULL, NULL, NULL, NULL, NULL,
       :'sale_id', v.booked_at, v.recorded_at, 1
FROM seed_visit v
JOIN owner_leads l ON l.id = v.lead_id;

INSERT INTO survey_appointment_revisions (id, appointment_id, revision_no, valid_from, start_at, duration_minutes,
                                          meeting_address, meeting_province_code, meeting_province_name,
                                          meeting_ward_code, meeting_ward_name, meeting_latitude, meeting_longitude,
                                          access_note, on_site_contact_name, on_site_contact_role, reason,
                                          actor_user_id)
SELECT v.revision_id, a.id, 1, a.created_at, a.start_at, a.duration_minutes, a.meeting_address,
       a.meeting_province_code, a.meeting_province_name, a.meeting_ward_code, a.meeting_ward_name, a.meeting_latitude,
       a.meeting_longitude, NULL, NULL, NULL, NULL, :'sale_id'
FROM survey_appointments a
JOIN seed_visit v ON v.id = a.id;

INSERT INTO survey_appointment_events (id, appointment_id, type, actor_user_id, occurred_at, revision_no,
                                       from_surveyor_id, to_surveyor_id, confirmation_cause, note)
SELECT booked_event_id, id, 'BOOKED', :'sale_id', booked_at, 1, NULL, :'sale_id', 'NEW', NULL FROM seed_visit;

INSERT INTO survey_appointment_events (id, appointment_id, type, actor_user_id, occurred_at, revision_no,
                                       from_surveyor_id, to_surveyor_id, confirmation_cause, note)
SELECT visited_event_id, id, 'VISITED', :'sale_id', recorded_at, 1, NULL, NULL, NULL, NULL FROM seed_visit;

INSERT INTO owner_lead_activities (id, lead_id, type, actor_user_id, from_status, to_status, from_assignee_id,
                                   to_assignee_id, note, next_action_at, occurred_at, reference_id, reference_no)
SELECT booked_activity_id, lead_id, 'SURVEY_BOOKED', :'sale_id', 'CONTACTED', 'SURVEY_SCHEDULED', NULL, NULL, NULL,
       NULL, booked_at, id, 1
FROM seed_visit;

INSERT INTO owner_lead_activities (id, lead_id, type, actor_user_id, from_status, to_status, from_assignee_id,
                                   to_assignee_id, note, next_action_at, occurred_at, reference_id, reference_no)
SELECT visited_activity_id, lead_id, 'SURVEY_VISITED', :'sale_id', NULL, NULL, NULL, NULL, NULL, NULL, recorded_at,
       id, 1
FROM seed_visit;

-- The one territory: E2E Sale looks after An Hải, assigned by E2E Admin (only an ADMIN assigns wards), with its change.
INSERT INTO sale_territories (ward_code, user_id, assigned_by, assigned_at)
VALUES (:'territory_ward', :'sale_id', :'admin_id', now() - interval '7 days');

INSERT INTO sale_territory_changes (id, ward_code, old_user_id, new_user_id, actor_user_id, occurred_at)
VALUES (20261018000301, :'territory_ward', NULL, :'sale_id', :'admin_id', now() - interval '7 days');

-- Counts of the fixture rows, taken inside the transaction while the id list still exists.
SELECT (SELECT count(*) FROM owner_leads WHERE id IN (SELECT id FROM seed_leads)) AS leads,
       (SELECT count(*) FROM consent_records
        WHERE id IN (SELECT consent_record_id FROM owner_leads WHERE id IN (SELECT id FROM seed_leads))) AS consents,
       (SELECT count(*) FROM owner_lead_activities WHERE lead_id IN (SELECT id FROM seed_leads)) AS activities,
       (SELECT count(*) FROM owner_lead_duplicate_candidates
        WHERE lead_id IN (SELECT id FROM seed_leads)) AS candidates,
       (SELECT count(*) FROM sale_territories
        WHERE ward_code = :'territory_ward' AND user_id = :'sale_id') AS territories,
       (SELECT count(*) FROM sale_territory_changes WHERE id = 20261018000301) AS territory_changes,
       (SELECT count(*) FROM survey_appointments WHERE lead_id IN (SELECT id FROM seed_leads)) AS appointments \gset

COMMIT;

\echo seed-e2e-owner-leads: leads=:leads consents=:consents activities=:activities candidates=:candidates territories=:territories territory_changes=:territory_changes appointments=:appointments
