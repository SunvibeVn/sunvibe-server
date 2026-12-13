-- The photo withdrawal dates of an agreement (brokerage-agreement E05-S9a spec S9a-D1, S9a-D2; US-7 AC-1, AC-2, BR-9,
-- BR-12): for each photo item, the latest date an owner said they withdrew their permission for it; null while no
-- withdrawal of that item was recorded. Each item is off for advertising while its date is on or after the signing date
-- of the version in effect. The columns only ever take a recorded withdrawal's reported date, which the record table's
-- CHECK bounds, so they hold no CHECK of their own (spec S9a-D2). The dates are private (BR-17): never in a history row,
-- a log line, an error or an outbox payload; no retention rule exists yet (brief Q-2, register SV-117).
-- Cost on a populated table (flyway.md, spec S9a-D2): ADD COLUMN without a default changes metadata only, so no existing
-- row is read or rewritten. It takes an ACCESS EXCLUSIVE lock on brokerage_agreements, which blocks its reads and writes
-- until this file commits; lock_timeout bounds the wait for it, and the file holds only these metadata changes, so the
-- lock is held for milliseconds once granted. Existing rows read as "no withdrawal".
SET LOCAL lock_timeout = '5s';

ALTER TABLE brokerage_agreements
    ADD COLUMN interior_photos_withdrawn_on DATE,
    ADD COLUMN exterior_photos_withdrawn_on DATE;

COMMENT ON COLUMN brokerage_agreements.interior_photos_withdrawn_on IS
    'Latest date the owner withdrew the interior photo permission (brokerage-agreement BR-9); null when none. Private '
    '(BR-17). No retention policy yet (brief Q-2, SV-117).';
COMMENT ON COLUMN brokerage_agreements.exterior_photos_withdrawn_on IS
    'Latest date the owner withdrew the exterior photo permission (brokerage-agreement BR-9); null when none. Private '
    '(BR-17). No retention policy yet (brief Q-2, SV-117).';
