-- property-create paper-owner spec 4.2 and 4.4. Checks the landlord records and the proofs of today against the
-- constraints of the two files before.
-- Lock: SHARE UPDATE EXCLUSIVE on landlord_parties and inventory_owner_proofs, so reads and writes go on; it reads both
-- tables whole.
SET LOCAL lock_timeout = '5s';

ALTER TABLE landlord_parties VALIDATE CONSTRAINT chk_landlord_parties_forgotten_empty;

ALTER TABLE inventory_owner_proofs
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_corrected_voided,
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_typed_pair;
