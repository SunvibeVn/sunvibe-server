-- The versions awaiting activation on a recorded signed paper by their record time, for the lapse job's third selection
-- (brokerage-agreement E05-S11 spec S11-D8: paper_recorded_at at or before now - 14 days, oldest first; a confirmed
-- version without a SIGNED record never matches).
-- Cost (flyway.md, spec S11-D9): a plain CREATE INDEX holds a SHARE lock on its table, which blocks writes for the build;
-- the table holds only test rows on staging and no row in production, so the build takes milliseconds, bounded by
-- lock_timeout, as V202611181002__index_brokerage_agreement_versions_confirmed_answered_at.sql reasoned.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_brokerage_agreement_versions_recorded_paper_at ON brokerage_agreement_versions (paper_recorded_at)
    WHERE status = 'OWNER_CONFIRMED' AND paper_outcome = 'SIGNED';
