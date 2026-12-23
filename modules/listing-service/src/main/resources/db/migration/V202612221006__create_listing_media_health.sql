-- Whether listing takes photos now (listing-publish BR-5; ADR-013 decision 2, "each consumer owns its health row"): one
-- row for every instance, read without a lock and written in short transactions of its own. failure_seq counts the
-- failures, so a clean sweep that began before a newer failure cannot lift the pause. A pause has its time and one
-- reason of a closed list, or neither. The row is seeded paused with NOT_STARTED, so the intake opens only after the
-- first clean sweep.
-- A new table: every constraint is created valid, and no other table is touched. Forward fix only.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_media_health (
    id                  SMALLINT NOT NULL,
    failure_seq         BIGINT   NOT NULL,
    last_failure_at     TIMESTAMP WITH TIME ZONE,
    last_sweep_ok_at    TIMESTAMP WITH TIME ZONE,
    last_probe_ok_at    TIMESTAMP WITH TIME ZONE,
    last_worker_beat_at TIMESTAMP WITH TIME ZONE,
    intake_paused_since TIMESTAMP WITH TIME ZONE,
    pause_reason        VARCHAR(20),
    CONSTRAINT listing_media_health_pkey PRIMARY KEY (id),
    CONSTRAINT ck_listing_media_health_id CHECK (id = 1),
    CONSTRAINT ck_listing_media_health_reason CHECK (pause_reason IS NULL OR pause_reason IN ('NOT_STARTED', 'STORE',
        'SCANNER', 'PROCESSOR', 'WORKER_STALE', 'PROCESSING_OFF', 'DELETION_OVERDUE')),
    CONSTRAINT ck_listing_media_health_pause CHECK ((intake_paused_since IS NULL) = (pause_reason IS NULL))
);

INSERT INTO listing_media_health (id, failure_seq, intake_paused_since, pause_reason)
VALUES (1, 0, now(), 'NOT_STARTED');

COMMENT ON TABLE listing_media_health IS
    'listing-publish BR-5: one row, whether listing takes photos now, why not, and the last signs of its checks.';
