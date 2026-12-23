-- property-create paper-owner spec 8.3 file 15 (4.10, 8.1). Whether two owners of one asset are the same person, as an
-- independent checker answered. Insert-only: a corrected answer is a new row. Each side is a user or a landlord record,
-- exactly one, as it was read at the answer. waiting_proof_id is the accepted proof the answer is about, and
-- target_party_id the record that the next evidence of the waiting intake binds to. basis is a manager's note and is
-- never logged. waiting_user_id and other_user_id are as wide as properties.owner_id; users belong to auth-service (no
-- FK across modules). id is a Snowflake the application draws (ADR-006).
-- chk_inventory_case_owner_answers_target also asks for the target of "same person" about two records, which goes
-- beyond the text of 8.1: 4.10 never writes such an answer without one (plan P1-D10).
-- Lock: SHARE ROW EXCLUSIVE on inventory_owner_proofs, then on inventory_duplicate_cases, the order in which the server
-- mostly writes them, and on landlord_parties; no work under it.
SET LOCAL lock_timeout = '5s';

CREATE TABLE inventory_case_owner_answers (
    id BIGINT NOT NULL,
    case_id VARCHAR(26) NOT NULL,
    waiting_proof_id VARCHAR(26) NOT NULL,
    waiting_user_id VARCHAR(36),
    waiting_party_id VARCHAR(26),
    other_user_id VARCHAR(36),
    other_party_id VARCHAR(26),
    answer VARCHAR(20) NOT NULL,
    target_party_id VARCHAR(26),
    basis VARCHAR(2000) NOT NULL,
    answered_by_user_id VARCHAR(26) NOT NULL,
    answered_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT inventory_case_owner_answers_pkey PRIMARY KEY (id),
    CONSTRAINT fk_inventory_case_owner_answers_waiting_proof_id FOREIGN KEY (waiting_proof_id)
        REFERENCES inventory_owner_proofs (id),
    CONSTRAINT fk_inventory_case_owner_answers_case_id FOREIGN KEY (case_id)
        REFERENCES inventory_duplicate_cases (id),
    CONSTRAINT fk_inventory_case_owner_answers_waiting_party_id FOREIGN KEY (waiting_party_id)
        REFERENCES landlord_parties (id),
    CONSTRAINT fk_inventory_case_owner_answers_other_party_id FOREIGN KEY (other_party_id)
        REFERENCES landlord_parties (id),
    CONSTRAINT fk_inventory_case_owner_answers_target_party_id FOREIGN KEY (target_party_id)
        REFERENCES landlord_parties (id),
    CONSTRAINT chk_inventory_case_owner_answers_answer CHECK (answer IN ('SAME_PERSON', 'OTHER_PERSON')),
    CONSTRAINT chk_inventory_case_owner_answers_waiting_owner CHECK (
        num_nonnulls(waiting_user_id, waiting_party_id) = 1),
    CONSTRAINT chk_inventory_case_owner_answers_other_owner CHECK (num_nonnulls(other_user_id, other_party_id) = 1),
    CONSTRAINT chk_inventory_case_owner_answers_target CHECK ((target_party_id IS NOT NULL)
        = (answer = 'SAME_PERSON' AND num_nulls(waiting_party_id, other_party_id) = 0))
);

CREATE INDEX idx_inventory_case_owner_answers_case_id ON inventory_case_owner_answers (case_id);
CREATE INDEX idx_inventory_case_owner_answers_waiting_proof_id ON inventory_case_owner_answers (waiting_proof_id);
CREATE INDEX idx_inventory_case_owner_answers_waiting_party_id ON inventory_case_owner_answers (waiting_party_id);
CREATE INDEX idx_inventory_case_owner_answers_other_party_id ON inventory_case_owner_answers (other_party_id);
CREATE INDEX idx_inventory_case_owner_answers_target_party_id ON inventory_case_owner_answers (target_party_id);
