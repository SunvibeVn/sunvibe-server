-- The lookup of a processed copy of a survey photo by its hash: survey answers with yes or no whether a file is one of its
-- photos, so that none of them gets into a listing (listing-publish BR-5, E06-S12 spec 5.4; ADR-013 decision 2). The
-- source's hash has its index already (idx_survey_media_source_sha256).
-- Alone in its file: a plain CREATE INDEX holds a SHARE lock on survey_media_variants for its build, so inserts of new
-- copies wait and reads do not. The table has three rows per processed survey photo, at most some tens of thousands before
-- launch, so the build takes well under a second (flyway.md). The file waits at most 5 s for its lock.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_survey_media_variants_sha256 ON survey_media_variants (sha256);
