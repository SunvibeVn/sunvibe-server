-- For ListingPublicPhotoStartPostgresTest only: a start whose own Flyway run adds a live copy of a photo. The copy has no
-- photo and no listing, so the foreign keys are off for this transaction.
SET LOCAL session_replication_role = replica;

INSERT INTO listing_photo_copies (image_id, photo_id, listing_id, state, attempt_no, due_at, lease_token, lease_until,
                                  live_at, created_at)
VALUES ('00000000000000000000000000000001', '01CPYSTARTPH0T000000000001', '01CPYSTARTC0PY000000000001', 'LIVE', 1,
        TIMESTAMPTZ '2026-12-31T00:00:00Z', '01CPYSTARTT0KEN00000000001', TIMESTAMPTZ '2026-12-31T00:02:00Z',
        TIMESTAMPTZ '2026-12-31T00:01:00Z', TIMESTAMPTZ '2026-12-31T00:00:00Z');
