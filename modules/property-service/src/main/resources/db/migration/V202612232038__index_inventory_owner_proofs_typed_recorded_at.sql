-- property-create paper-owner spec 8.3 file 9 (4.2). Typed names and phones that are still there, by age, for the daily
-- job that erases them.
-- Lock: SHARE on inventory_owner_proofs, so writes wait for one index.
-- Plain index: 4 rows on staging-local on 2026-12-23, below 100,000.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_inventory_owner_proofs_typed_recorded_at ON inventory_owner_proofs (recorded_at)
    WHERE typed_phone IS NOT NULL;
