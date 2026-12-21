-- The processing work of listing photos (listing-publish E06-S12 spec 5.3, 5.4; ADR-013 decision 2, "each consumer owns
-- its job table"): one row per photo whose bytes arrived, for the photo's whole life. PENDING with a due time is work that
-- may be claimed; a claim sets a fresh lease token, counts the attempt, notes the run and moves the due time to the
-- lease's end, so the job of a run that died is due again by itself. DONE is finished, and holds no token. The row names
-- no bucket and no key: both follow from the consumer and from the photo.
-- uploaded_by is copied from the photo and is a plain id of auth-service (ADR-009); the two indexes serve the claim (the
-- longest due jobs first) and its fairness between uploaders (when was this uploader last served).
-- A new, empty table: every constraint is created valid. The foreign key takes SHARE ROW EXCLUSIVE on listing_photos
-- while it is created, so the file waits at most 5 s for that lock; the primary key serves its lookups. No application
-- path deletes a photo's row, so the cascade only serves test fixtures and the local seed. Forward fix only.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_photo_jobs (
    photo_id    VARCHAR(26)              NOT NULL,
    uploaded_by VARCHAR(26)              NOT NULL,
    state       VARCHAR(10)              NOT NULL,
    attempts    INTEGER                  NOT NULL,
    limit_hits  INTEGER                  NOT NULL,
    due_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    lease_token CHAR(26),
    last_run_at TIMESTAMP WITH TIME ZONE,
    last_code   VARCHAR(40),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT listing_photo_jobs_pkey PRIMARY KEY (photo_id),
    CONSTRAINT fk_listing_photo_jobs_photo FOREIGN KEY (photo_id) REFERENCES listing_photos (id) ON DELETE CASCADE,
    CONSTRAINT ck_listing_photo_jobs_state CHECK (state IN ('PENDING', 'DONE')),
    CONSTRAINT ck_listing_photo_jobs_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_listing_photo_jobs_limit_hits CHECK (limit_hits >= 0),
    CONSTRAINT ck_listing_photo_jobs_lease CHECK (state = 'PENDING' OR lease_token IS NULL),
    CONSTRAINT ck_listing_photo_jobs_finished_at CHECK ((state = 'DONE') = (finished_at IS NOT NULL))
);

CREATE INDEX idx_listing_photo_jobs_due ON listing_photo_jobs (due_at, photo_id) WHERE state = 'PENDING';
CREATE INDEX idx_listing_photo_jobs_uploader ON listing_photo_jobs (uploaded_by, last_run_at);

COMMENT ON TABLE listing_photo_jobs IS
    'listing-publish E06-S12: one row per received listing photo, its processing work under a lease and what ended it.';
