-- Validates the CHECK added NOT VALID by the previous file: an agreement has exactly one landlord, an account or a landlord
-- record (brokerage-agreement BR-4; E05-S12 spec S12-D7; flyway.md, "A new CHECK ... on existing rows").
-- Cost on a populated table: VALIDATE CONSTRAINT takes a SHARE UPDATE EXCLUSIVE lock on brokerage_agreements, so reads and
-- row writes go on while it scans the table once; a separate file, so the scan runs without the previous file's ACCESS
-- EXCLUSIVE lock. Every stored row passes: owner_user_id was NOT NULL until that file. lock_timeout bounds the wait for
-- the lock.
SET LOCAL lock_timeout = '5s';

ALTER TABLE brokerage_agreements VALIDATE CONSTRAINT ck_brokerage_agreements_one_owner;
