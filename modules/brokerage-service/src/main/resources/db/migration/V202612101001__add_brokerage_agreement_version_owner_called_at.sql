-- The time the manager called the owner before activating a version whose signed paper was recorded
-- (brokerage-agreement E05-S11 spec S11-D6, S11-D9; US-3 AC-2; BR-11, BR-17), and the activation CHECK widened by that
-- paper shape, under the same name: a decision now rests on the owner's confirmation (the old shape: the four document
-- columns, no call time) or on a SIGNED paper record (the paper shape: the call time, no document column). The call time
-- is private (BR-17): never in a history row or a log line.
-- Compatibility: a running old instance writes only the old shape with owner_called_at null, which the new CHECK
-- accepts; every combination the old CHECK accepted is still accepted.
-- Cost on a populated table (flyway.md, spec S11-D9): the table holds only test rows on staging and none in production.
-- ADD COLUMN without a default changes metadata only; the CHECK is dropped and added again NOT VALID in this file's
-- transaction, so no write sees the table without it and no existing row is read here (V202612101002 validates it). The
-- ACCESS EXCLUSIVE lock is bounded by lock_timeout. Existing rows read as "no call time".
SET LOCAL lock_timeout = '5s';

ALTER TABLE brokerage_agreement_versions ADD COLUMN owner_called_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE brokerage_agreement_versions DROP CONSTRAINT ck_brokerage_agreement_versions_activation;

-- Either no decision at all (no activation column and no call time), or a decision with its manager and time on a
-- version confirmed by its owner or whose signed paper was recorded: an activation holds its statement version and no
-- refusal column, on a version activated or past it, with either the four document columns on the owner's confirmation
-- or the call time on the paper record, never both; a refusal holds its type and no statement, document column or call
-- time, on an ACTIVATION_REFUSED version. A CHECK passes when it yields NULL, so each branch tests its columns
-- IS NULL / IS NOT NULL first.
ALTER TABLE brokerage_agreement_versions ADD CONSTRAINT ck_brokerage_agreement_versions_activation
    CHECK ((activation_decision IS NULL AND activation_decided_by IS NULL AND activation_decided_at IS NULL
            AND activation_statement_version IS NULL AND signed_document_number IS NULL
            AND signed_document_date IS NULL AND sunvibe_signatory_name IS NULL
            AND sunvibe_signatory_title IS NULL AND activation_refusal_type IS NULL
            AND activation_refusal_note IS NULL AND owner_called_at IS NULL)
        OR (activation_decision IS NOT NULL AND activation_decided_by IS NOT NULL
            AND activation_decided_at IS NOT NULL
            AND ((owner_answer IS NOT NULL AND owner_answer = 'CONFIRMED')
                OR (paper_outcome IS NOT NULL AND paper_outcome = 'SIGNED'))
            AND ((activation_decision = 'ACTIVATED' AND activation_statement_version IS NOT NULL
                    AND activation_refusal_type IS NULL AND activation_refusal_note IS NULL
                    AND status IN ('ACTIVATED', 'EFFECTIVE', 'SUPERSEDED', 'CANCELLED')
                    AND ((owner_answer IS NOT NULL AND owner_answer = 'CONFIRMED'
                            AND signed_document_number IS NOT NULL AND signed_document_date IS NOT NULL
                            AND sunvibe_signatory_name IS NOT NULL AND sunvibe_signatory_title IS NOT NULL
                            AND owner_called_at IS NULL)
                        OR (paper_outcome IS NOT NULL AND paper_outcome = 'SIGNED' AND owner_called_at IS NOT NULL
                            AND signed_document_number IS NULL AND signed_document_date IS NULL
                            AND sunvibe_signatory_name IS NULL AND sunvibe_signatory_title IS NULL)))
                OR (activation_decision = 'REFUSED' AND activation_refusal_type IS NOT NULL
                    AND activation_statement_version IS NULL AND signed_document_number IS NULL
                    AND signed_document_date IS NULL AND sunvibe_signatory_name IS NULL
                    AND sunvibe_signatory_title IS NULL AND owner_called_at IS NULL
                    AND status = 'ACTIVATION_REFUSED'))))
    NOT VALID;
