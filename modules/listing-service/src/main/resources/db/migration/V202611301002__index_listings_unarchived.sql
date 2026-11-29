-- The listings not stored as archived, in id order (listing-publish E06-S9 spec E06S9-D9, D17): the pages of the
-- listing job's archive pass. A plain build, alone in its file: CREATE INDEX blocks writes to listings for the build, and
-- the table holds test data only (owner 2026-11-06, SV-217; flyway.md "Locks and populated tables"), so the build is
-- short; the file waits at most 5 s for its lock. Forward fix only: a mistake is corrected by a new migration.
SET LOCAL lock_timeout = '5s';

CREATE INDEX ix_listings_unarchived ON listings (id) WHERE state <> 'ARCHIVED';
