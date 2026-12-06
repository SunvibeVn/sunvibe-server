-- The pause records of a listing (listing-publish E06-S8 spec E06S8-D4; listing-publish BR-12, US-8 AC-1, AC-2, AC-5):
-- who paused it, when, with which reason group and note, and who resumed it and when. Written only by the pause and the
-- resume, inside the listing's guarded write that moves listings.row_version; at most one open pause per listing. The
-- note is private staff text (listing BR-2): never in a log, an error, the history or an event. A new empty table: every
-- constraint is created valid; its foreign key takes SHARE ROW EXCLUSIVE on the populated listings while it is created,
-- so the file waits at most 5 s for that lock. Forward fix only: a mistake is corrected by a new migration.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_pauses (
    id           VARCHAR(26)              PRIMARY KEY,
    listing_id   VARCHAR(26)              NOT NULL,
    reason_group VARCHAR(30)              NOT NULL,
    note         VARCHAR(1000)            NOT NULL,
    paused_by    VARCHAR(26)              NOT NULL,
    paused_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    resumed_by   VARCHAR(26),
    resumed_at   TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_listing_pauses_listing FOREIGN KEY (listing_id) REFERENCES listings (id) ON DELETE CASCADE,
    CONSTRAINT ck_listing_pauses_reason_group CHECK (reason_group IN ('OWNER_DEFERRAL', 'CONTENT_EDIT', 'OTHER')),
    CONSTRAINT ck_listing_pauses_resumed CHECK ((resumed_by IS NULL) = (resumed_at IS NULL)),
    CONSTRAINT ck_listing_pauses_resumed_after CHECK (resumed_at IS NULL OR resumed_at >= paused_at)
);
CREATE UNIQUE INDEX uq_listing_pauses_open ON listing_pauses (listing_id) WHERE resumed_at IS NULL;
CREATE INDEX ix_listing_pauses_listing ON listing_pauses (listing_id, paused_at);

COMMENT ON TABLE listing_pauses IS
    'listing-publish E06-S8: one row per pause of a listing, open until resumed; the note is private (listing BR-2).';
