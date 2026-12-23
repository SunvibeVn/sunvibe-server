-- One cover per revision (listing-publish US-2 AC-1). A photo taken out keeps its flag, which says what it was, so it is
-- not in the index. PostgreSQL checks a unique index row by row: a write that moves the cover clears the old one first.
-- Cost: a plain CREATE INDEX blocks writes on the table for the build. The build is one short scan (flyway.md): the table
-- is empty wherever photo uploads are off, which is so in production, holds a few test photos elsewhere, and no row
-- matches the condition yet. The index is alone in its file, which waits at most 5 s for its lock. Forward fix only.
SET LOCAL lock_timeout = '5s';

CREATE UNIQUE INDEX uq_listing_revision_photos_cover ON listing_revision_photos (listing_id, revision_no)
    WHERE is_cover AND removed_at IS NULL;
