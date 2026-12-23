-- property-create paper-owner spec 8.3 file 7 (5.2, 7.2). The evidence that one member of staff recorded: who may
-- check, and a signal for the checker.
-- Lock: SHARE on inventory_owner_proofs, so writes wait for one index.
-- Plain index: 4 rows on staging-local on 2026-12-23, below 100,000.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_inventory_owner_proofs_recorded_by_user_id ON inventory_owner_proofs (recorded_by_user_id);
