-- The one lease of the listing job (listing-publish E06-S7c spec E06S7c-D2, D11; ADR-012 decision 6: the job claims its
-- run in the database, no ShedLock): the row LISTING_EVALUATION, inserted by the first claim (no seed row), taken by an
-- upsert when it is free or its end has passed, released by its own token. Transient data. A new, empty table: every
-- constraint is created valid. Forward fix only: a fix is a new file.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_evaluation_leases (
    name VARCHAR(40) NOT NULL,
    lease_token VARCHAR(36) NOT NULL,
    lease_until TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT listing_evaluation_leases_pkey PRIMARY KEY (name),
    CONSTRAINT ck_listing_evaluation_leases_name CHECK (name = 'LISTING_EVALUATION')
);

COMMENT ON TABLE listing_evaluation_leases IS
    'The listing job''s lease (listing-publish E06-S7c spec E06S7c-D2): one row, claimed by an upsert, released by its '
    'own token. Transient data.';
