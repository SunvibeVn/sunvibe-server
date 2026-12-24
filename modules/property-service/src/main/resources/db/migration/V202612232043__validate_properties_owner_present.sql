-- property-create paper-owner spec 8.3 file 14. Checks the properties of today against the constraint of the file
-- before: every one has an owner_id.
-- Lock: SHARE UPDATE EXCLUSIVE on properties, so reads and writes go on; it reads the whole table.
SET LOCAL lock_timeout = '5s';

ALTER TABLE properties VALIDATE CONSTRAINT chk_properties_owner_present;
