-- property-create paper-owner spec 4.2. A landlord record that is forgotten holds no name and no phone, neither the
-- ones in use nor the ones that wait for a recheck: forgotten_at says that they were erased. The constraint goes beyond
-- the text of 8.4: it refuses rows that 4.2 never writes (plan P6, Task B2). It says nothing about discarded_at, so a
-- later retention period for accepted records needs no change here (8.1). No row of today has forgotten_at; the last of
-- these three files validates them.
-- Lock: ACCESS EXCLUSIVE on landlord_parties; catalogue only. Alone in its file, because the commands of the server
-- take this table and inventory_owner_proofs in both orders.
SET LOCAL lock_timeout = '5s';

ALTER TABLE landlord_parties
    ADD CONSTRAINT chk_landlord_parties_forgotten_empty CHECK (
        forgotten_at IS NULL OR num_nonnulls(full_name, phone, pending_name, pending_phone) = 0) NOT VALID;
