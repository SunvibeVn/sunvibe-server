-- property-create paper-owner spec 8.3 file 2 (4.2, 8.4). What happened to a landlord record. Insert-only. No row holds
-- a name, a phone or an old value; basis is a manager's note and is never logged. lead_id is the lead the command came
-- from, and for LEAD_PHONE_DROPPED the lead whose number stopped counting; proof_id is the proof it was about, for
-- EVIDENCE_CORRECTED the new one. Both are plain ids, because a row outlives them. contacted_at to question_version are
-- the facts of a call or a meeting, told_on to informant those of a stop of every property. The daily job writes
-- DISCARDED and FORGOTTEN without an actor and a lead. id is a Snowflake the application draws (ADR-006).
-- chk_landlord_party_history_proof, and the last line of chk_landlord_party_history_check, go beyond the text of 8.4:
-- they refuse rows that 4.4 never writes (plan P1-D10).
-- Lock: SHARE ROW EXCLUSIVE on landlord_parties, which is empty.
SET LOCAL lock_timeout = '5s';

CREATE TABLE landlord_party_history (
    id BIGINT NOT NULL,
    party_id VARCHAR(26) NOT NULL,
    type VARCHAR(30) NOT NULL,
    actor_user_id VARCHAR(26),
    lead_id VARCHAR(26),
    proof_id VARCHAR(26),
    basis VARCHAR(2000),
    contacted_at TIMESTAMP WITH TIME ZONE,
    check_method VARCHAR(10),
    numbers_used VARCHAR(60),
    lead_sent_by VARCHAR(20),
    question_version VARCHAR(40),
    told_on DATE,
    channel VARCHAR(20),
    informant VARCHAR(20),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT landlord_party_history_pkey PRIMARY KEY (id),
    CONSTRAINT fk_landlord_party_history_party_id FOREIGN KEY (party_id) REFERENCES landlord_parties (id),
    CONSTRAINT chk_landlord_party_history_type CHECK (type IN (
        'CREATED', 'NAME_OR_PHONE_CORRECTED', 'ACCEPTED', 'ACCEPTANCE_CANCELLED', 'EVIDENCE_CORRECTED',
        'CONTACT_CHANGED', 'PHONE_RELEASED', 'CONTACT_ACCEPTED', 'CONTACT_KEPT', 'STOPPED', 'LEAD_PHONE_DROPPED',
        'LEAD_PHONE_RESTORED', 'LEAD_SENT_BY_STAFF', 'DISCARDED', 'FORGOTTEN')),
    CONSTRAINT chk_landlord_party_history_check_method CHECK (check_method IN ('CALL', 'IN_PERSON')),
    CONSTRAINT chk_landlord_party_history_numbers_used CHECK (numbers_used IN (
        'LEAD_PHONE', 'LANDLORD_PHONE', 'ORIGINAL_DOCUMENT_PHONE', 'LEAD_PHONE,LANDLORD_PHONE',
        'LEAD_PHONE,ORIGINAL_DOCUMENT_PHONE', 'LANDLORD_PHONE,ORIGINAL_DOCUMENT_PHONE',
        'LEAD_PHONE,LANDLORD_PHONE,ORIGINAL_DOCUMENT_PHONE')),
    CONSTRAINT chk_landlord_party_history_lead_sent_by CHECK (
        lead_sent_by IN ('LANDLORD', 'OTHER_NOT_STAFF', 'STAFF')),
    CONSTRAINT chk_landlord_party_history_channel CHECK (
        channel IN ('PHONE_CALL', 'IN_PERSON', 'MESSAGE', 'EMAIL', 'OTHER')),
    CONSTRAINT chk_landlord_party_history_informant CHECK (informant IN ('LANDLORD', 'OTHER_PERSON')),
    CONSTRAINT chk_landlord_party_history_actor CHECK (
        type IN ('DISCARDED', 'FORGOTTEN') OR num_nulls(actor_user_id, lead_id) = 0),
    CONSTRAINT chk_landlord_party_history_check CHECK (
        type NOT IN ('ACCEPTED', 'CONTACT_ACCEPTED', 'CONTACT_KEPT')
        OR (num_nulls(contacted_at, check_method, lead_sent_by, question_version, basis) = 0
            AND (check_method = 'CALL') = (numbers_used IS NOT NULL))),
    CONSTRAINT chk_landlord_party_history_proof CHECK (
        type NOT IN ('ACCEPTED', 'ACCEPTANCE_CANCELLED', 'EVIDENCE_CORRECTED') OR proof_id IS NOT NULL),
    CONSTRAINT chk_landlord_party_history_basis CHECK (
        type NOT IN ('ACCEPTANCE_CANCELLED', 'PHONE_RELEASED', 'LEAD_PHONE_RESTORED', 'LEAD_SENT_BY_STAFF')
        OR basis IS NOT NULL),
    CONSTRAINT chk_landlord_party_history_stop CHECK (
        type <> 'STOPPED' OR num_nulls(told_on, channel, informant) = 0)
);

CREATE INDEX idx_landlord_party_history_party_id ON landlord_party_history (party_id);
CREATE INDEX idx_landlord_party_history_lead_id ON landlord_party_history (lead_id);
