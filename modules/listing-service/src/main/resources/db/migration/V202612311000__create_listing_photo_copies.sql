-- The record of every public copy of a listing photo (listing-publish E06-S14 spec 5.2; ADR-013 decision 4 and its
-- amendment, points 1 to 3): one row per attempt, kept after the copy is gone. image_id is the random name of the copy in
-- the public store; it is drawn anew for each attempt and never derived from an id or a time. A copy that went live has
-- live_at, and the consumer of the removal event takes it away; an attempt that never went live has none, and the worker's
-- two passes do (first_pass_at, pass_due_at). last_error_code holds a fixed code, never a message.
-- The key to the photo has no cascade on purpose: while a copy may still be public its record is the only thing that knows
-- the address, so a photo's row cannot go and take the record with it. No application path deletes a photo or a listing;
-- a test fixture and the local seed delete the copies first.
-- uq_listing_photo_copies_active holds that a photo has at most one attempt in progress or live copy. The other indexes
-- serve the reads of a listing, the foreign key, the worker's claim of a due attempt and its due passes.
-- A new, empty table: every constraint is created valid. The foreign key takes SHARE ROW EXCLUSIVE on listing_photos while
-- it is created, so the file waits at most 5 s for that lock. Expand-only: a running older build neither reads nor writes
-- it. Forward fix only.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_photo_copies (
    image_id         CHAR(32)                 NOT NULL,
    photo_id         VARCHAR(26)              NOT NULL,
    listing_id       VARCHAR(26)              NOT NULL,
    state            VARCHAR(10)              NOT NULL,
    attempt_no       SMALLINT                 NOT NULL,
    due_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    lease_token      CHAR(26),
    lease_until      TIMESTAMP WITH TIME ZONE,
    live_at          TIMESTAMP WITH TIME ZONE,
    removing_at      TIMESTAMP WITH TIME ZONE,
    first_pass_at    TIMESTAMP WITH TIME ZONE,
    pass_due_at      TIMESTAMP WITH TIME ZONE,
    removal_failures INTEGER                  NOT NULL DEFAULT 0,
    last_error_code  VARCHAR(40),
    gone_at          TIMESTAMP WITH TIME ZONE,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT listing_photo_copies_pkey PRIMARY KEY (image_id),
    CONSTRAINT fk_listing_photo_copies_photo FOREIGN KEY (photo_id, listing_id)
        REFERENCES listing_photos (id, listing_id),
    CONSTRAINT ck_listing_photo_copies_image_id CHECK (image_id ~ '^[0-9a-f]{32}$'),
    CONSTRAINT ck_listing_photo_copies_attempt_no CHECK (attempt_no BETWEEN 1 AND 6),
    CONSTRAINT ck_listing_photo_copies_lease CHECK ((lease_token IS NULL) = (lease_until IS NULL)),
    CONSTRAINT ck_listing_photo_copies_removal_failures CHECK (removal_failures >= 0),
    CONSTRAINT ck_listing_photo_copies_last_error_code CHECK (last_error_code ~ '^[A-Z_]{1,40}$'),
    CONSTRAINT ck_listing_photo_copies_state CHECK (
        CASE state
            WHEN 'COPYING' THEN live_at IS NULL AND removing_at IS NULL AND first_pass_at IS NULL
                AND pass_due_at IS NULL AND gone_at IS NULL
            WHEN 'LIVE' THEN live_at IS NOT NULL AND lease_token IS NOT NULL AND removing_at IS NULL
                AND first_pass_at IS NULL AND pass_due_at IS NULL AND gone_at IS NULL
            -- never live: a pass of the worker is due; was live: the consumer's, so no pass is
            WHEN 'REMOVING' THEN removing_at IS NOT NULL AND gone_at IS NULL
                AND (live_at IS NULL) = (pass_due_at IS NOT NULL) AND (live_at IS NULL OR first_pass_at IS NULL)
            WHEN 'GONE' THEN removing_at IS NOT NULL AND gone_at IS NOT NULL AND pass_due_at IS NULL
            ELSE FALSE
        END)
);

CREATE UNIQUE INDEX uq_listing_photo_copies_active ON listing_photo_copies (photo_id)
    WHERE state IN ('COPYING', 'LIVE');
CREATE INDEX idx_listing_photo_copies_listing ON listing_photo_copies (listing_id);
CREATE INDEX idx_listing_photo_copies_photo ON listing_photo_copies (photo_id, listing_id);
CREATE INDEX idx_listing_photo_copies_due ON listing_photo_copies (due_at, image_id) WHERE state = 'COPYING';
CREATE INDEX idx_listing_photo_copies_pass ON listing_photo_copies (pass_due_at, image_id)
    WHERE state = 'REMOVING' AND live_at IS NULL;

COMMENT ON TABLE listing_photo_copies IS
    'listing-publish E06-S14: one row per attempt to copy a listing photo to the public store, kept after it is gone.';
