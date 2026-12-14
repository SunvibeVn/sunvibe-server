-- The paper record staff make of a sent agreement version (brokerage-agreement E05-S11 spec S11-D3, S11-D9; US-2 AC-1,
-- AC-3; BR-5, BR-10, BR-17): SIGNED or NOT_SIGNED, by which account and when; for SIGNED the recording statement version
-- made and the signed document as written on it (type, number, signing date, the owner's signatory, Sunvibe's
-- signatory's name and title; never a copy of the document); for NOT_SIGNED an optional reason. A record is made once
-- and never changes (BR-5). The document's values and the reason are private (BR-17): never in a history row or a log
-- line; no retention rule exists yet, so nothing is deleted or exported (brief Q-2, register SV-117). No column holds
-- the 14 days of activation: they run from paper_recorded_at (spec S11-D8).
-- No CHECK requires a record on OWNER_CONFIRMED or OWNER_REJECTED: versions the owner answered online, and fixture rows
-- of earlier tests, hold none, and the aggregate is the only write path.
-- Cost on a populated table (flyway.md, spec S11-D9): the table holds only test rows on staging and none in production.
-- ADD COLUMN without a default changes metadata only; the CHECK is added NOT VALID, so it reads no existing row here
-- (V202612101002 validates it). The ACCESS EXCLUSIVE lock is bounded by lock_timeout. Existing rows read as "no paper
-- record"; no backfill.
SET LOCAL lock_timeout = '5s';

ALTER TABLE brokerage_agreement_versions
    ADD COLUMN paper_outcome VARCHAR(10),
    ADD COLUMN paper_recorded_by VARCHAR(26),
    ADD COLUMN paper_recorded_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN paper_statement_version VARCHAR(40),
    ADD COLUMN paper_document_type VARCHAR(10),
    ADD COLUMN paper_document_number VARCHAR(50),
    ADD COLUMN paper_signed_on DATE,
    ADD COLUMN paper_owner_signatory_name VARCHAR(100),
    ADD COLUMN paper_sunvibe_signatory_name VARCHAR(100),
    ADD COLUMN paper_sunvibe_signatory_title VARCHAR(100),
    ADD COLUMN paper_not_signed_reason VARCHAR(500),
    -- Either no paper column at all, or a record with its account and time on a sent version that no longer waits and
    -- holds no owner answer: SIGNED holds its statement version and the six document columns and no reason, never on an
    -- OWNER_REJECTED version; NOT_SIGNED holds no statement or document column and an optional reason, only on an
    -- OWNER_REJECTED version. A CHECK passes when it yields NULL, so each branch tests its columns IS NULL / IS NOT NULL
    -- first.
    ADD CONSTRAINT ck_brokerage_agreement_versions_paper_record
        CHECK ((paper_outcome IS NULL AND paper_recorded_by IS NULL AND paper_recorded_at IS NULL
                AND paper_statement_version IS NULL AND paper_document_type IS NULL
                AND paper_document_number IS NULL AND paper_signed_on IS NULL
                AND paper_owner_signatory_name IS NULL AND paper_sunvibe_signatory_name IS NULL
                AND paper_sunvibe_signatory_title IS NULL AND paper_not_signed_reason IS NULL)
            OR (paper_outcome IS NOT NULL AND paper_recorded_by IS NOT NULL AND paper_recorded_at IS NOT NULL
                AND sent_at IS NOT NULL AND owner_answer IS NULL AND status NOT IN ('DRAFT', 'AWAITING_OWNER')
                AND ((paper_outcome = 'SIGNED' AND paper_statement_version IS NOT NULL
                        AND paper_document_type IS NOT NULL AND paper_document_number IS NOT NULL
                        AND paper_signed_on IS NOT NULL AND paper_owner_signatory_name IS NOT NULL
                        AND paper_sunvibe_signatory_name IS NOT NULL AND paper_sunvibe_signatory_title IS NOT NULL
                        AND paper_not_signed_reason IS NULL AND status <> 'OWNER_REJECTED')
                    OR (paper_outcome = 'NOT_SIGNED' AND paper_statement_version IS NULL
                        AND paper_document_type IS NULL AND paper_document_number IS NULL
                        AND paper_signed_on IS NULL AND paper_owner_signatory_name IS NULL
                        AND paper_sunvibe_signatory_name IS NULL AND paper_sunvibe_signatory_title IS NULL
                        AND status = 'OWNER_REJECTED'))))
        NOT VALID;
