-- property-create paper-owner spec 4.7, 8.1 (PL-49). What the landlord of a paper-owned property answered about the
-- confirmations that accounts gave on the lead before, as an independent checker stored it. Insert-only: a later answer
-- is a new row. proof_id is the evidence on paper that the answer is about. AGREED: those confirmations have no say any
-- more; NOT_AGREED: they keep it; IN_DOUBT: the checker is not sure any more, and there is no call. confirmed_by is who
-- had confirmed, as the landlord said; question_version is the version of the questions. basis is a checker's note and
-- is never logged. No column holds a name, a phone or an account. lead_id and recorded_by_user_id name rows of other
-- modules (no FK across modules). id is a Snowflake the application draws (ADR-006).
-- The values of numbers_used and lead_sent_by are those of inventory_owner_proofs.
-- Lock: SHARE ROW EXCLUSIVE on inventory_owner_proofs, so writes wait and reads go on; no work under it.
SET LOCAL lock_timeout = '5s';

CREATE TABLE inventory_old_confirmation_answers (
    id BIGINT NOT NULL,
    lead_id VARCHAR(26) NOT NULL,
    proof_id VARCHAR(26) NOT NULL,
    answer VARCHAR(20) NOT NULL,
    confirmed_by VARCHAR(20) NOT NULL,
    contacted_at TIMESTAMP WITH TIME ZONE,
    check_method VARCHAR(10),
    numbers_used VARCHAR(60),
    lead_sent_by VARCHAR(20) NOT NULL,
    question_version VARCHAR(40) NOT NULL,
    basis VARCHAR(2000) NOT NULL,
    recorded_by_user_id VARCHAR(26) NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT inventory_old_confirmation_answers_pkey PRIMARY KEY (id),
    CONSTRAINT fk_inventory_old_confirmation_answers_proof_id FOREIGN KEY (proof_id)
        REFERENCES inventory_owner_proofs (id),
    CONSTRAINT chk_inventory_old_confirmation_answers_answer CHECK (answer IN ('AGREED', 'NOT_AGREED', 'IN_DOUBT')),
    CONSTRAINT chk_inventory_old_confirmation_answers_confirmed_by CHECK (
        confirmed_by IN ('LANDLORD', 'SOMEBODY_ELSE', 'NOT_KNOWN')),
    CONSTRAINT chk_inventory_old_confirmation_answers_check_method CHECK (check_method IN ('CALL', 'IN_PERSON')),
    CONSTRAINT chk_inventory_old_confirmation_answers_numbers_used CHECK (numbers_used IN (
        'LEAD_PHONE', 'LANDLORD_PHONE', 'ORIGINAL_DOCUMENT_PHONE', 'LEAD_PHONE,LANDLORD_PHONE',
        'LEAD_PHONE,ORIGINAL_DOCUMENT_PHONE', 'LANDLORD_PHONE,ORIGINAL_DOCUMENT_PHONE',
        'LEAD_PHONE,LANDLORD_PHONE,ORIGINAL_DOCUMENT_PHONE')),
    CONSTRAINT chk_inventory_old_confirmation_answers_contact CHECK (
        (answer = 'IN_DOUBT') = (contacted_at IS NULL) AND (contacted_at IS NULL) = (check_method IS NULL)),
    CONSTRAINT chk_inventory_old_confirmation_answers_call CHECK (
        (numbers_used IS NOT NULL) = (check_method IS NOT NULL AND check_method = 'CALL')),
    CONSTRAINT chk_inventory_old_confirmation_answers_lead_sent_by CHECK (
        lead_sent_by IN ('LANDLORD', 'OTHER_NOT_STAFF', 'STAFF', 'NOT_ASKED')),
    CONSTRAINT chk_inventory_old_confirmation_answers_agreed CHECK (
        answer <> 'AGREED'
        OR (lead_sent_by <> 'NOT_ASKED' AND (check_method = 'IN_PERSON' OR numbers_used <> 'LANDLORD_PHONE'))),
    CONSTRAINT chk_inventory_old_confirmation_answers_in_doubt CHECK (
        answer <> 'IN_DOUBT' OR lead_sent_by IN ('STAFF', 'NOT_ASKED')),
    CONSTRAINT chk_inventory_old_confirmation_answers_times CHECK (contacted_at <= recorded_at)
);

CREATE INDEX idx_inventory_old_confirmation_answers_lead_recorded
    ON inventory_old_confirmation_answers (lead_id, recorded_at);
CREATE INDEX idx_inventory_old_confirmation_answers_proof_id ON inventory_old_confirmation_answers (proof_id);
