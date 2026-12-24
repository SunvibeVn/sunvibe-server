-- property-create paper-owner spec 8.3 file 13 (4.3, 8.2). A property that an intake made may have no user as its
-- owner: its OWNER row then names a landlord record. A property without an intake keeps needing one. Every row of today
-- has an owner_id; the next file validates them.
-- Lock: ACCESS EXCLUSIVE on properties; catalogue only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE properties
    ALTER COLUMN owner_id DROP NOT NULL,
    ADD CONSTRAINT chk_properties_owner_present CHECK (owner_id IS NOT NULL OR intake_id IS NOT NULL) NOT VALID;
