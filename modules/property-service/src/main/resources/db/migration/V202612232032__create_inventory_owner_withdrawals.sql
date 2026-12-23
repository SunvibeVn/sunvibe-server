-- property-create paper-owner spec 8.3 file 3 (4.7, 8.1). A landlord's withdrawal of one property, as staff recorded
-- it. Insert-only, and every column is needed. told_on is the day the landlord said it, recorded_at the moment that a
-- later check is compared with. A stop of every property is no row here but a STOPPED row of landlord_party_history.
-- lead_id and recorded_by_user_id name rows of other modules (no FK across modules). id is a Snowflake the application
-- draws (ADR-006).
-- Lock: SHARE ROW EXCLUSIVE on inventory_intakes, so writes wait and reads go on; no work under it.
SET LOCAL lock_timeout = '5s';

CREATE TABLE inventory_owner_withdrawals (
    id BIGINT NOT NULL,
    intake_id VARCHAR(26) NOT NULL,
    lead_id VARCHAR(26) NOT NULL,
    told_on DATE NOT NULL,
    channel VARCHAR(20) NOT NULL,
    informant VARCHAR(20) NOT NULL,
    recorded_by_user_id VARCHAR(26) NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT inventory_owner_withdrawals_pkey PRIMARY KEY (id),
    CONSTRAINT fk_inventory_owner_withdrawals_intake_id FOREIGN KEY (intake_id) REFERENCES inventory_intakes (id),
    CONSTRAINT chk_inventory_owner_withdrawals_channel CHECK (
        channel IN ('PHONE_CALL', 'IN_PERSON', 'MESSAGE', 'EMAIL', 'OTHER')),
    CONSTRAINT chk_inventory_owner_withdrawals_informant CHECK (informant IN ('LANDLORD', 'OTHER_PERSON'))
);

CREATE INDEX idx_inventory_owner_withdrawals_intake_id ON inventory_owner_withdrawals (intake_id);
CREATE INDEX idx_inventory_owner_withdrawals_lead_recorded ON inventory_owner_withdrawals (lead_id, recorded_at);
