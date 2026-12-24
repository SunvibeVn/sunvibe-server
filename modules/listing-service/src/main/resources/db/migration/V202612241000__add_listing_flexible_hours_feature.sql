-- listing-publish BR-3, the feature "giờ giấc tự do" of a revision and of its publication (listing-search E07-S9 spec
-- E07S9-D3; ADR-012 decision 1: a typed public column). Both tables are populated: ADD COLUMN with a constant default
-- changes metadata only. FALSE says nothing about the hours, which is what every row written before this file means. The
-- application of the release before names no such column, so its inserts take the default. Expand-only.
SET LOCAL lock_timeout = '5s';
ALTER TABLE listing_revisions ADD COLUMN feature_flexible_hours BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE listing_publications ADD COLUMN feature_flexible_hours BOOLEAN NOT NULL DEFAULT FALSE;
