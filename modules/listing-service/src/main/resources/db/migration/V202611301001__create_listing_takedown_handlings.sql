-- The handling of an open takedown mark by an approval (listing-publish E06-S9 spec E06S9-D10, D11; listing-publish
-- BR-12): one insert-only row per handled takedown with the approving listing and revision, the handling note, the
-- reviewer and the time. Written only by an approval of a marked listing, inside that listing's guarded write; the
-- primary key refuses a second handling of a takedown. The note is private staff text (listing BR-2): never in a log, an
-- error, the history or an event. A new empty table: every constraint is created valid; its foreign keys take SHARE ROW
-- EXCLUSIVE on the populated listings and listing_takedowns while they are created, so the file waits at most 5 s for
-- those locks. Forward fix only: a mistake is corrected by a new migration.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_takedown_handlings (
    takedown_id VARCHAR(26)              NOT NULL,
    listing_id  VARCHAR(26)              NOT NULL,
    revision_no INTEGER                  NOT NULL,
    note        VARCHAR(1000)            NOT NULL,
    handled_by  VARCHAR(26)              NOT NULL,
    handled_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_listing_takedown_handlings PRIMARY KEY (takedown_id),
    CONSTRAINT fk_listing_takedown_handlings_takedown FOREIGN KEY (takedown_id) REFERENCES listing_takedowns (id)
        ON DELETE CASCADE,
    CONSTRAINT fk_listing_takedown_handlings_listing FOREIGN KEY (listing_id) REFERENCES listings (id)
        ON DELETE CASCADE,
    CONSTRAINT ck_listing_takedown_handlings_revision_no CHECK (revision_no > 0)
);
CREATE INDEX ix_listing_takedown_handlings_listing ON listing_takedown_handlings (listing_id);

COMMENT ON TABLE listing_takedown_handlings IS
    'listing-publish E06-S9: one insert-only row per takedown mark handled by an approval of another listing of the '
    'unit and mode; the note is private (listing BR-2).';
