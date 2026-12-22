-- The first administrator of an environment (SV-142; auth-email-access hardening spec HO-7; scripts/ops/README.md
-- section 13). No API grants SUPER_ADMIN, and only a SUPER_ADMIN grants ADMIN, so an empty database needs this once.
-- Two runs, both as written in the runbook:
--   1. psql ... -v email=<address>                      shows the one account it would grant to; changes nothing
--   2. psql ... -v email=<address> -v confirm=<user id> grants SUPER_ADMIN to that account and writes the audit event
-- The account signed up by itself: ACTIVE, not deleted, its email proven. The email is matched as the application stores
-- its key (ASCII lower case, trimmed) and never printed. Refused (psql exits 3, nothing granted) when another live account
-- already holds SUPER_ADMIN, when no single account matches, or when <confirm> is not its id.
\set ON_ERROR_STOP on
\if :{?email}
\else
  \set email ''
\endif
\if :{?confirm}
  \set confirmed 1
\else
  \set confirmed 0
  \set confirm ''
\endif

BEGIN;
-- Two runs at once cannot both find no SUPER_ADMIN: the second waits here, then reads the first one's grant
SET LOCAL lock_timeout = '5s';
LOCK TABLE user_roles IN SHARE ROW EXCLUSIVE MODE;

SELECT count(*) > 0 AS already_held
FROM user_roles ur
JOIN roles r ON r.id = ur.role_id
JOIN users u ON u.id = ur.user_id
WHERE r.name = 'SUPER_ADMIN' AND u.deleted_at IS NULL
\gset
\if :already_held
  DO $$ BEGIN RAISE EXCEPTION 'refused: an account already holds SUPER_ADMIN; nothing was granted'; END $$;
\endif

SELECT count(*) = 1 AS one_match
FROM users
WHERE email_key = lower(btrim(:'email') COLLATE "C")
  AND user_status = 'ACTIVE' AND deleted_at IS NULL AND email_verified_at IS NOT NULL
\gset
\if :one_match
\else
  DO $$ BEGIN RAISE EXCEPTION 'refused: no single active account has proven this email; nothing was granted'; END $$;
\endif

SELECT id AS target_id, id = :'confirm' AS id_matches
FROM users
WHERE email_key = lower(btrim(:'email') COLLATE "C")
  AND user_status = 'ACTIVE' AND deleted_at IS NULL AND email_verified_at IS NOT NULL
FOR UPDATE
\gset

\if :confirmed
  \if :id_matches
  \else
    DO $$ BEGIN RAISE EXCEPTION 'refused: confirm is not the id of this account; nothing was granted'; END $$;
  \endif
  -- The event a grant through the API writes. The application's ids are positive, so a negative one is never taken
  WITH granted AS (
    INSERT INTO user_roles (user_id, role_id)
    SELECT :'target_id', id FROM roles WHERE name = 'SUPER_ADMIN'
    RETURNING user_id
  ), audited AS (
    INSERT INTO auth_audit_events (id, event_type, user_id, details, occurred_at)
    SELECT -(extract(epoch FROM clock_timestamp()) * 1000000)::bigint, 'ROLE_GRANTED', user_id,
           'role=SUPER_ADMIN;actorUserId=none;by=grant-first-super-admin.sql', now()
    FROM granted
    RETURNING 1
  )
  SELECT count(*) = 1 AS was_granted FROM audited
  \gset
  \if :was_granted
  \else
    DO $$ BEGIN RAISE EXCEPTION 'refused: this database has no role SUPER_ADMIN; nothing was granted'; END $$;
  \endif
\endif

SELECT u.id AS user_id, u.created_date, u.last_login,
       (SELECT string_agg(r.name, ', ' ORDER BY r.name) FROM user_roles ur JOIN roles r ON r.id = ur.role_id
        WHERE ur.user_id = u.id) AS roles
FROM users u
WHERE u.id = :'target_id';
COMMIT;

\if :confirmed
\else
  \warn 'This is the account; nothing was granted. To grant SUPER_ADMIN, run again with -v confirm=<user_id>.'
\endif
