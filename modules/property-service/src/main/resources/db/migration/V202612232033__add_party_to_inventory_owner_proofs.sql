-- property-create paper-owner spec 8.3 file 4 (4.3, 4.4, 8.4). Evidence on paper beside the confirmation of an account.
-- An account proof keeps its five columns, which chk_inventory_owner_proofs_owner now asks for in place of NOT NULL; a
-- paper proof names a landlord record in party_id and leaves the account columns empty. On a paper proof confirmed_at
-- is the time of the call or the meeting and statement_version the version of the check questions, both null until it
-- is accepted. party_stops is the number of stops the record had when the proof was made. name_on_document and
-- typed_phone are what the recorder typed: cleared when the proof is accepted, or later with typed_cleared_at; on a
-- correction nobody types a phone and typed_phone is the record's. recorded_by_user_id and cancelled_by_user_id name
-- staff accounts of auth-service (no FK across modules). The rows of today satisfy every constraint; the next file
-- validates them.
-- Lock: ACCESS EXCLUSIVE on inventory_owner_proofs and SHARE ROW EXCLUSIVE on landlord_parties; catalogue only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE inventory_owner_proofs
    ALTER COLUMN user_id DROP NOT NULL,
    ALTER COLUMN request_id DROP NOT NULL,
    ALTER COLUMN sign_in_losses DROP NOT NULL,
    ALTER COLUMN confirmed_at DROP NOT NULL,
    ALTER COLUMN statement_version DROP NOT NULL,
    ADD COLUMN party_id VARCHAR(26),
    ADD COLUMN party_stops INTEGER,
    ADD COLUMN document_type VARCHAR(30),
    ADD COLUMN document_date DATE,
    ADD COLUMN file_reference VARCHAR(20),
    ADD COLUMN name_on_document VARCHAR(100),
    ADD COLUMN typed_phone VARCHAR(16),
    ADD COLUMN recorded_by_user_id VARCHAR(26),
    ADD COLUMN recorded_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN check_method VARCHAR(10),
    ADD COLUMN numbers_used VARCHAR(60),
    ADD COLUMN lead_sent_by VARCHAR(20),
    ADD COLUMN refusal_reason VARCHAR(20),
    ADD COLUMN corrected_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN cancelled_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN cancelled_by_user_id VARCHAR(26),
    ADD COLUMN cancel_basis VARCHAR(2000),
    ADD COLUMN typed_cleared_at TIMESTAMP WITH TIME ZONE,
    ADD CONSTRAINT fk_inventory_owner_proofs_party_id FOREIGN KEY (party_id)
        REFERENCES landlord_parties (id) NOT VALID,
    ADD CONSTRAINT chk_inventory_owner_proofs_document_type CHECK (
        document_type IN ('TITLE_CERTIFICATE', 'SALE_CONTRACT', 'AUTHORIZATION')) NOT VALID,
    ADD CONSTRAINT chk_inventory_owner_proofs_file_reference CHECK (
        file_reference ~ '^HS-20[0-9]{2}-[0-9]{5}$') NOT VALID,
    ADD CONSTRAINT chk_inventory_owner_proofs_typed_phone CHECK (typed_phone ~ '^\+84[0-9]{9}$') NOT VALID,
    ADD CONSTRAINT chk_inventory_owner_proofs_check_method CHECK (check_method IN ('CALL', 'IN_PERSON')) NOT VALID,
    ADD CONSTRAINT chk_inventory_owner_proofs_numbers_used CHECK (numbers_used IN (
        'LEAD_PHONE', 'LANDLORD_PHONE', 'ORIGINAL_DOCUMENT_PHONE', 'LEAD_PHONE,LANDLORD_PHONE',
        'LEAD_PHONE,ORIGINAL_DOCUMENT_PHONE', 'LANDLORD_PHONE,ORIGINAL_DOCUMENT_PHONE',
        'LEAD_PHONE,LANDLORD_PHONE,ORIGINAL_DOCUMENT_PHONE')) NOT VALID,
    ADD CONSTRAINT chk_inventory_owner_proofs_lead_sent_by CHECK (
        lead_sent_by IN ('LANDLORD', 'OTHER_NOT_STAFF', 'STAFF', 'NOT_ASKED')) NOT VALID,
    ADD CONSTRAINT chk_inventory_owner_proofs_refusal_reason CHECK (refusal_reason IN (
        'DOCUMENT_MISMATCH', 'LANDLORD_DENIED', 'OTHER_PERSON', 'OTHER', 'DOCUMENT_MISSING', 'OUT_OF_SCOPE',
        'PHONE_OUTDATED')) NOT VALID,
    ADD CONSTRAINT chk_inventory_owner_proofs_owner CHECK (
  (party_id IS NULL
   AND num_nulls(user_id, request_id, sign_in_losses, confirmed_at, statement_version) = 0
   AND num_nonnulls(party_stops, document_type, document_date, file_reference, name_on_document, typed_phone,
       recorded_by_user_id, recorded_at, check_method, numbers_used, lead_sent_by, refusal_reason, corrected_at,
       cancelled_at, cancelled_by_user_id, cancel_basis, typed_cleared_at) = 0)
  OR
  (party_id IS NOT NULL
   AND num_nonnulls(user_id, request_id, sign_in_losses, phrase_hash, phrase_expires_at) = 0
   AND num_nulls(party_stops, document_type, document_date, file_reference, recorded_by_user_id, recorded_at) = 0
   AND (owner_check <> 'REQUIRED' OR withdrawn_at IS NOT NULL OR voided_at IS NOT NULL OR typed_cleared_at IS NOT NULL
        OR num_nulls(name_on_document, typed_phone) = 0)
   AND num_nulls(owner_check_by_user_id, owner_check_at, owner_check_basis) = CASE owner_check WHEN 'REQUIRED' THEN 3 ELSE 0 END
   AND (owner_check <> 'REQUIRED' OR num_nonnulls(confirmed_at, statement_version, check_method, numbers_used, lead_sent_by) = 0)
   AND ((owner_check = 'REFUSED') = (refusal_reason IS NOT NULL))
   AND (owner_check <> 'REFUSED' OR num_nulls(voided_at, lead_sent_by) = 0)
   AND (owner_check <> 'DONE'
        OR (num_nulls(confirmed_at, statement_version, check_method, lead_sent_by, owner_check_by_user_id) = 0
            AND (check_method = 'CALL') = (numbers_used IS NOT NULL)
            AND num_nonnulls(name_on_document, typed_phone) = 0
            AND lead_sent_by <> 'NOT_ASKED'
            AND document_type <> 'AUTHORIZATION'
            AND owner_check_by_user_id <> recorded_by_user_id))
   AND (corrected_at IS NULL OR owner_check = 'DONE')
   AND num_nulls(cancelled_at, cancelled_by_user_id, cancel_basis) IN (0, 3)
   AND (cancelled_at IS NULL OR (owner_check = 'DONE' AND voided_at IS NOT NULL)))) NOT VALID;
