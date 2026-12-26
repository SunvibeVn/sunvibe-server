-- The latest day the owner withdrew each photo item of an agreement (brokerage-agreement US-7, BR-9, BR-12; E05-S9b
-- spec S9b-D1, S9b-D2): NULL while the item was never withdrawn. The answer whether an item may be shown compares this day
-- with the day the version that counts was signed, so every read of the agreement row has it without another statement,
-- and a reader that locks the row is serialized with the command that records a withdrawal (ADR-012 decision 2). The
-- records themselves are rows of brokerage_agreement_photo_consent_withdrawals (the next file). The dates are private
-- (BR-17).
-- No CHECK: only the aggregate writes the columns, with the day of a record, which that table's CHECK bounds.
-- Cost on a populated table (flyway.md): ADD COLUMN without a default changes metadata only, so no row is read or
-- written. It takes an ACCESS EXCLUSIVE lock on brokerage_agreements, which blocks its reads and writes until this file
-- commits; lock_timeout bounds the wait for it, and the file holds only these metadata changes, so the lock is held for
-- milliseconds once granted. Existing rows read as "never withdrawn", and older code neither reads nor writes them.
SET LOCAL lock_timeout = '5s';

ALTER TABLE brokerage_agreements
    ADD COLUMN interior_photos_withdrawn_on DATE,
    ADD COLUMN exterior_photos_withdrawn_on DATE;

COMMENT ON COLUMN brokerage_agreements.interior_photos_withdrawn_on IS
    'Latest reported day the owner withdrew the photos of the interior and the common areas; NULL when never '
    '(brokerage-agreement BR-9). Private (BR-17).';
COMMENT ON COLUMN brokerage_agreements.exterior_photos_withdrawn_on IS
    'Latest reported day the owner withdrew the photos of the exterior; NULL when never (brokerage-agreement BR-9). '
    'Private (BR-17).';
