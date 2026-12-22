-- How many stored ID card numbers are under which key (SV-223; scripts/ops/README.md section 15). Read-only; it prints
-- purpose|key id|live rows|deleted rows and no value. `untagged` is the form of before values named their key; `other` is
-- a value no version of the API wrote.
-- Usage: psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f scripts/ops/id-card-key-usage.sql
\set QUIET on
\set ON_ERROR_STOP on
\pset format unaligned
\pset tuples_only on
\pset fieldsep '|'

BEGIN TRANSACTION READ ONLY;

WITH stored AS (
    SELECT 'encryption' AS purpose, id_card_number AS value, deleted_at FROM users WHERE id_card_number IS NOT NULL
    UNION ALL
    SELECT 'index', id_card_number_hash, deleted_at FROM users WHERE id_card_number_hash IS NOT NULL
)
SELECT purpose,
       CASE
           WHEN strpos(value, '.') = 0 THEN 'untagged'
           ELSE coalesce(substring(value FROM '^v1\.([0-9a-f]{8})\.'), 'other')
       END AS key_id,
       count(*) FILTER (WHERE deleted_at IS NULL) AS live_rows,
       count(*) FILTER (WHERE deleted_at IS NOT NULL) AS deleted_rows
FROM stored
GROUP BY 1, 2
ORDER BY 1, 2;

COMMIT;
