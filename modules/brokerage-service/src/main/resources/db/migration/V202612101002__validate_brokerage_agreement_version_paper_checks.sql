-- Validates the two CHECKs the previous two files added NOT VALID: the paper record and the widened activation
-- (brokerage-agreement E05-S11 spec S11-D9; flyway.md, "A new CHECK ... on existing rows").
-- Cost on a populated table: VALIDATE CONSTRAINT takes a SHARE UPDATE EXCLUSIVE lock, so reads and writes go on while it
-- scans; the table holds only test rows on staging (all NULL in the new columns, and every stored decision in the old
-- shape the widened CHECK accepts) and no row in production, so each scan takes milliseconds, bounded by lock_timeout.
SET LOCAL lock_timeout = '5s';

ALTER TABLE brokerage_agreement_versions VALIDATE CONSTRAINT ck_brokerage_agreement_versions_paper_record;

ALTER TABLE brokerage_agreement_versions VALIDATE CONSTRAINT ck_brokerage_agreement_versions_activation;
