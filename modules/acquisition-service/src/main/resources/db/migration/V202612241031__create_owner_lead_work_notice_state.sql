-- Up to when the History was read for the notices of new work, and how many notices were written on a day
-- (acquisition-owner-lead-queue-ui day-start spec, section 8, DS-D13, DS-D15). One row for the whole system: a run locks it,
-- so two servers never announce the same work twice. This file writes the row, so it is never missing; a run that finds it
-- locked ends.
-- A run empties covered_until when the notices are switched off, and the first run after they are turned on sets it.
-- counted_on is the day in Vietnam that the two numbers belong to; unassigned_notices is part of notices.
-- A new table: no existing table or row is touched, and an older server version does not know it.
CREATE TABLE owner_lead_work_notice_state (
    id SMALLINT NOT NULL,
    covered_until TIMESTAMP WITH TIME ZONE,
    counted_on DATE,
    notices INTEGER NOT NULL DEFAULT 0,
    unassigned_notices INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT owner_lead_work_notice_state_pkey PRIMARY KEY (id),
    CONSTRAINT chk_owner_lead_work_notice_state_id CHECK (id = 1),
    CONSTRAINT chk_owner_lead_work_notice_state_notices CHECK (unassigned_notices BETWEEN 0 AND notices)
);

INSERT INTO owner_lead_work_notice_state (id) VALUES (1);
