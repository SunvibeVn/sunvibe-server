-- property-create paper-owner spec 8.3 file 16 (9.2). The landlord record that a read or an attempt was about. Null on
-- every row of today and on every row that is about no record; no foreign key, as this table has none.
-- Lock: ACCESS EXCLUSIVE on inventory_access_logs; catalogue only.
SET LOCAL lock_timeout = '5s';

ALTER TABLE inventory_access_logs ADD COLUMN party_id VARCHAR(26);
