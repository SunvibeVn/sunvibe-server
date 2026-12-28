-- property-create paper-owner spec 4.2 and 4.4. Two rules of evidence on paper. A corrected proof is out of force:
-- corrected_at never stands without voided_at. What the recorder typed is one pair: name_on_document and typed_phone
-- are written together and cleared together, by an acceptance or with typed_cleared_at. The proof of an account has
-- neither corrected_at nor a typed value. Both constraints go beyond the text of 8.4: they refuse rows that 4.2 and 4.4
-- never write (plan P6, Task B2). No row of today has corrected_at or half a pair; the next file validates them.
-- Lock: ACCESS EXCLUSIVE on inventory_owner_proofs; catalogue only. Alone in its file, because the commands of the
-- server take this table and landlord_parties in both orders.
SET LOCAL lock_timeout = '5s';

ALTER TABLE inventory_owner_proofs
    ADD CONSTRAINT chk_inventory_owner_proofs_corrected_voided CHECK (
        corrected_at IS NULL OR voided_at IS NOT NULL) NOT VALID,
    ADD CONSTRAINT chk_inventory_owner_proofs_typed_pair CHECK (
        num_nonnulls(name_on_document, typed_phone) IN (0, 2)) NOT VALID;
