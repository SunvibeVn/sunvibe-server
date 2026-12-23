-- property-create paper-owner spec 8.3 file 10 (4.3, 8.2). An ownership row names a user or a landlord record, exactly
-- one (ADR-005 Amendment 2026-12-11). The rows of today name a user; the next file validates them.
-- Lock: ACCESS EXCLUSIVE on property_ownerships and SHARE ROW EXCLUSIVE on landlord_parties; catalogue only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE property_ownerships
    ALTER COLUMN user_id DROP NOT NULL,
    ADD COLUMN party_id VARCHAR(26),
    ADD CONSTRAINT fk_property_ownerships_party_id FOREIGN KEY (party_id) REFERENCES landlord_parties (id) NOT VALID,
    ADD CONSTRAINT chk_property_ownerships_one_owner CHECK (num_nonnulls(user_id, party_id) = 1) NOT VALID;
