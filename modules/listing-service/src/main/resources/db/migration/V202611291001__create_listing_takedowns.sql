-- The urgent unpublish records of a listing (listing-publish E06-S8 spec E06S8-D4; listing-publish BR-12, US-8 AC-3 to
-- AC-5): who took it down, when, with which safety reason group and note, the state it left, and who reinstated it, when
-- and with which note. Written only by the urgent unpublish and the reinstatement, inside the listing's guarded write
-- that moves listings.row_version; at most one open takedown per listing. The notes are private staff text (listing
-- BR-2): never in a log, an error, the history or an event. A new empty table: every constraint is created valid; its
-- foreign key takes SHARE ROW EXCLUSIVE on the populated listings while it is created, so the file waits at most 5 s for
-- that lock. Forward fix only: a mistake is corrected by a new migration.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_takedowns (
    id                 VARCHAR(26)              PRIMARY KEY,
    listing_id         VARCHAR(26)              NOT NULL,
    reason_group       VARCHAR(30)              NOT NULL,
    note               VARCHAR(1000)            NOT NULL,
    taken_down_by      VARCHAR(26)              NOT NULL,
    taken_down_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    state_before       VARCHAR(30)              NOT NULL,
    reinstated_by      VARCHAR(26),
    reinstated_at      TIMESTAMP WITH TIME ZONE,
    reinstatement_note VARCHAR(1000),
    CONSTRAINT fk_listing_takedowns_listing FOREIGN KEY (listing_id) REFERENCES listings (id) ON DELETE CASCADE,
    CONSTRAINT ck_listing_takedowns_reason_group CHECK (reason_group IN ('SUSPECTED_FRAUD', 'COMPLAINT',
        'SERIOUS_DATA_ERROR', 'OWNER_URGENT_REPORT')),
    CONSTRAINT ck_listing_takedowns_state_before CHECK (state_before IN ('UNPUBLISHED', 'PUBLISHED', 'PAUSED')),
    CONSTRAINT ck_listing_takedowns_reinstated CHECK (
        (reinstated_by IS NULL AND reinstated_at IS NULL AND reinstatement_note IS NULL)
        OR (reinstated_by IS NOT NULL AND reinstated_at IS NOT NULL AND reinstatement_note IS NOT NULL)),
    CONSTRAINT ck_listing_takedowns_reinstated_after CHECK (reinstated_at IS NULL OR reinstated_at >= taken_down_at)
);
CREATE UNIQUE INDEX uq_listing_takedowns_open ON listing_takedowns (listing_id) WHERE reinstated_at IS NULL;
CREATE INDEX ix_listing_takedowns_listing ON listing_takedowns (listing_id, taken_down_at);

COMMENT ON TABLE listing_takedowns IS
    'listing-publish E06-S8: one row per urgent unpublish of a listing with the state it left, open until reinstated; '
    'the notes are private (listing BR-2).';
