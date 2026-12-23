-- property-create paper-owner spec 8.3 file 11. Checks the ownership rows of today against the constraints of the file
-- before: every one names a user and no landlord record.
-- Lock: SHARE UPDATE EXCLUSIVE on property_ownerships, so reads and writes go on, and ROW SHARE on landlord_parties; it
-- reads the whole table.
SET LOCAL lock_timeout = '5s';

ALTER TABLE property_ownerships
    VALIDATE CONSTRAINT fk_property_ownerships_party_id,
    VALIDATE CONSTRAINT chk_property_ownerships_one_owner;
