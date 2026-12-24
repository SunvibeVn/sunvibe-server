-- What a staff notice says beside its kind (acquisition-owner-lead-queue-ui day-start spec, section 8): the number of leads
-- and at most ten request codes. Empty for every other notice, as every row written before this file. The row, and the
-- codes with it, is deleted when the mail is sent, dropped or given up.
-- A nullable column without a default: PostgreSQL changes metadata only, whatever the size of the table. An older server
-- version can read and write the table; one that runs while this file is applied can fail a claim of the queue, whose
-- query is a select *, once per database connection, and claims again a minute later. The file waits at most 5 s for its
-- lock.
SET LOCAL lock_timeout = '5s';

ALTER TABLE auth_email_notifications ADD COLUMN detail VARCHAR(200);
