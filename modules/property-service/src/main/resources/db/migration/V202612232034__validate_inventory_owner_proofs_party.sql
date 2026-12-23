-- property-create paper-owner spec 8.3 file 5. Checks the proofs of today against the constraints of the file before:
-- every one is an account proof with its five columns and no paper value.
-- Lock: SHARE UPDATE EXCLUSIVE on inventory_owner_proofs, so reads and writes go on, and ROW SHARE on landlord_parties;
-- it reads the whole table.
SET LOCAL lock_timeout = '5s';

ALTER TABLE inventory_owner_proofs
    VALIDATE CONSTRAINT fk_inventory_owner_proofs_party_id,
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_document_type,
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_file_reference,
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_typed_phone,
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_check_method,
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_numbers_used,
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_lead_sent_by,
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_refusal_reason,
    VALIDATE CONSTRAINT chk_inventory_owner_proofs_owner;
