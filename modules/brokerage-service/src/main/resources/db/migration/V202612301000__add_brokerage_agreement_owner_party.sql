-- The landlord of an agreement may be a landlord record (brokerage-agreement BR-4: an agreement has one landlord, an
-- account or a landlord record of the inventory intake; E05-S12 spec S12-D7): owner_party_id holds the id of the record,
-- owner_user_id the id of the account, and a row holds exactly one of the two. The landlord never changes after the
-- agreement was created.
-- No foreign key: the record is a row of property-service, a plain id here. No index: no query filters or sorts by the
-- column. No backfill: every row so far names an account.
-- Compatible with the running server (flyway.md): older code always writes owner_user_id and does not know the new
-- column, so its rows pass the CHECK. It cannot read a row without owner_user_id, which only newer code writes.
-- Cost on a populated table: DROP NOT NULL, ADD COLUMN without a default and a CHECK added NOT VALID change the catalogue
-- only, so no row is read or written (the next file validates the CHECK). They take an ACCESS EXCLUSIVE lock on
-- brokerage_agreements, which blocks its reads and writes until this file commits; lock_timeout bounds the wait for it,
-- and the lock is held for milliseconds once granted.
SET LOCAL lock_timeout = '5s';

ALTER TABLE brokerage_agreements
    ALTER COLUMN owner_user_id DROP NOT NULL,
    ADD COLUMN owner_party_id VARCHAR(26),
    ADD CONSTRAINT ck_brokerage_agreements_one_owner
        CHECK (num_nonnulls(owner_user_id, owner_party_id) = 1)
        NOT VALID;
