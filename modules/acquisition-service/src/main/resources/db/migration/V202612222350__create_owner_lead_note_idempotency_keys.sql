-- Idempotency keys of lead notes (SV-245): the same key and request sent again by the same staff member within 24
-- hours is answered with the first note instead of saving a second one. request_hash is the SHA-256 of the lead, the
-- note and the next action time in hex (64 characters), so a key reused for another request can be refused.
-- A row is technical data of its note and goes with it (ON DELETE CASCADE); user_id names a user of the auth module
-- and has no foreign key. The unique constraint on activity_id is also the index of its foreign key.
-- Expand only: new, empty table. The foreign key locks owner_lead_activities against writes until this file ends;
-- writes of the history also queue behind the wait for that lock, so after 5 seconds the start fails instead.
SET LOCAL lock_timeout = '5s';

CREATE TABLE owner_lead_note_idempotency_keys (
    user_id VARCHAR(26) NOT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    activity_id BIGINT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT owner_lead_note_idempotency_keys_pkey PRIMARY KEY (user_id, idempotency_key),
    CONSTRAINT owner_lead_note_idempotency_keys_activity_id_key UNIQUE (activity_id),
    CONSTRAINT fk_owner_lead_note_idempotency_keys_activity_id FOREIGN KEY (activity_id)
        REFERENCES owner_lead_activities (id) ON DELETE CASCADE
);
