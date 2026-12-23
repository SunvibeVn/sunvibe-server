-- property-create paper-owner spec 8.3 file 12. The properties of one landlord record, and the index of the foreign
-- key.
-- Lock: SHARE on property_ownerships, so writes wait for one index.
-- Plain index: 4 rows on staging-local on 2026-12-23, below 100,000.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_property_ownerships_party_id ON property_ownerships (party_id);
