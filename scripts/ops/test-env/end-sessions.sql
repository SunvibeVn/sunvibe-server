-- After a recovery and before the API starts (SV-219; scripts/ops/README.md section 10, "Recover"). The dump brings back
-- every session, reset link and one-time code of its time, also those ended since then: a stolen token that was revoked
-- would work again. This removes those of the accounts, so everyone signs in again. The confirmation codes of owners
-- (inventory_owner_requests, valid 7 days) stay: whether to void them is a decision about the requests, not about sign-in.
-- Prints only the number of sessions (psql -q -At).
\set ON_ERROR_STOP on
BEGIN;
DELETE FROM password_reset_token;
DELETE FROM verification_codes;
DELETE FROM registration_email_challenges;
DELETE FROM registration_phone_challenges;
WITH ended AS (DELETE FROM refresh_tokens RETURNING 1)
SELECT 'sessions removed: ' || count(*) FROM ended;
COMMIT;
