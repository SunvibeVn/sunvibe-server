-- How many listing photos a staff user read in an hour, per kind of image (listing-publish BR-5; security.md, limits). The
-- count is a budget, not a log of who saw what: the row names no photo and no listing. refused_at is the first read of the
-- hour that was refused, so one line is logged and no more. user_id names a user of auth-service and is a plain id. The
-- sweep deletes the rows of past hours, so the table stays small and needs no index besides its key.
-- A new, empty table: every constraint is created valid, and no other table is touched. Forward fix only.
SET LOCAL lock_timeout = '5s';

CREATE TABLE listing_photo_read_counts (
    user_id    VARCHAR(26)              NOT NULL,
    hour_start TIMESTAMP WITH TIME ZONE NOT NULL,
    kind       VARCHAR(10)              NOT NULL,
    reads      INTEGER                  NOT NULL,
    refused_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT listing_photo_read_counts_pkey PRIMARY KEY (user_id, hour_start, kind),
    CONSTRAINT ck_listing_photo_read_counts_kind CHECK (kind IN ('FULL', 'PREVIEW', 'THUMBNAIL')),
    CONSTRAINT ck_listing_photo_read_counts_reads CHECK (reads > 0)
);

COMMENT ON TABLE listing_photo_read_counts IS
    'listing-publish BR-5: one row per user, hour and kind of image, the photo reads counted against the hourly limit.';
