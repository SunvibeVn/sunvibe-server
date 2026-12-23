-- property-create paper-owner spec 8.3 file 6. The proofs of one landlord record, and the index of the foreign key.
-- Lock: SHARE on inventory_owner_proofs, so writes wait for one index.
-- Plain index: 4 rows on staging-local on 2026-12-23, below 100,000.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_inventory_owner_proofs_party_id ON inventory_owner_proofs (party_id);
