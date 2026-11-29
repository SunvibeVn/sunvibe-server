-- The archive record of a listing (listing-publish E06-S9 spec E06S9-D4; listing-publish US-9 AC-1, AC-2): one
-- insert-only row per archived listing with the reason group, the note or none, who archived it (none for the system),
-- when the archive was stored and the state it left. Written only by an archive, inside the listing's guarded write that
-- moves listings.row_version; the primary key refuses a second archive of a listing. The note is private staff text
-- (listing BR-2): never in a log, an error, the history or an event. A new empty table: every constraint is created
-- valid; its foreign key takes SHARE ROW EXCLUSIVE on the populated listings while it is created, so the file waits at
-- most 5 s for that lock. Forward fix only: a mistake is corrected by a new migration.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_archives (
    listing_id   VARCHAR(26)              NOT NULL,
    reason_group VARCHAR(30)              NOT NULL,
    note         VARCHAR(1000),
    archived_by  VARCHAR(26),
    archived_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    state_before VARCHAR(30)              NOT NULL,
    CONSTRAINT pk_listing_archives PRIMARY KEY (listing_id),
    CONSTRAINT fk_listing_archives_listing FOREIGN KEY (listing_id) REFERENCES listings (id) ON DELETE CASCADE,
    CONSTRAINT ck_listing_archives_reason_group CHECK (reason_group IN ('UNIT_LET', 'CREATED_IN_ERROR',
        'ADVERTISING_ENDED', 'OTHER', 'AGREEMENT_ENDED')),
    CONSTRAINT ck_listing_archives_state_before CHECK (state_before IN ('UNPUBLISHED', 'PUBLISHED', 'PAUSED',
        'URGENTLY_UNPUBLISHED')),
    CONSTRAINT ck_listing_archives_system CHECK ((reason_group = 'AGREEMENT_ENDED') = (archived_by IS NULL))
);

COMMENT ON TABLE listing_archives IS
    'listing-publish E06-S9: one insert-only row per archived listing with its reason group, actor (none for the '
    'system), time stored and the state it left; the note is private (listing BR-2).';
