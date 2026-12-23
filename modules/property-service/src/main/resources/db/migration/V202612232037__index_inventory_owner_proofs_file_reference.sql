-- property-create paper-owner spec 8.3 file 8 (7.2). Other evidence with the same paper file, a signal for the checker.
-- Lock: SHARE on inventory_owner_proofs, so writes wait for one index.
-- Plain index: 4 rows on staging-local on 2026-12-23, below 100,000.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_inventory_owner_proofs_file_reference ON inventory_owner_proofs (file_reference);
