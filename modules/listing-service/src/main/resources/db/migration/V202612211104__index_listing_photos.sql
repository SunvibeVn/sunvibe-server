-- The two reads of listing_photos that photo processing adds (listing-publish E06-S12 spec 5.4): the duplicate check of
-- listing-publish BR-5 finds a file by its hash, and the sweep, every 5 minutes on every instance, finds the photos that
-- have waited too long since their bytes arrived. The second index is partial, because finished photos stay for good; its
-- query holds the status as the same literal, else PostgreSQL could not use it.
-- A plain CREATE INDEX blocks writes on the table for the build; the table is empty wherever photo uploads are off, which
-- is every deployed environment, so the build is short (flyway.md). The file waits at most 5 s for its lock.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_listing_photos_content_sha256 ON listing_photos (content_sha256);
CREATE INDEX idx_listing_photos_received_waiting ON listing_photos (received_at) WHERE status = 'RECEIVED';
