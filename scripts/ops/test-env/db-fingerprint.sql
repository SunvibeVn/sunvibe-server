-- What the connected database holds (SV-219), run by db-fingerprint.sh; the output is the same for two databases with the
-- same rows, whatever the order of the rows on disk. Read only, one snapshot, counts and checksums only:
--   table <schema>.<table> <rows> <checksum>   the sum of the first 64 bits of the MD5 of each row's text
--   sequence <schema>.<sequence> <last value>
--   objects <kind> <count>                     indexes, constraints by type and validity, triggers, functions, extensions
-- A checksum against damage and loss, not against a person who forges rows.
\set ON_ERROR_STOP on
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
-- The text of a row must not depend on the settings of the server or the client
SET LOCAL TimeZone = 'UTC';
SET LOCAL DateStyle = 'ISO, YMD';
SET LOCAL IntervalStyle = 'postgres';
SET LOCAL bytea_output = 'hex';
SET LOCAL extra_float_digits = 1;
SET LOCAL search_path = pg_catalog;

SELECT format('SELECT %L || count(*) || '' '' || coalesce(sum((''x'' || left(md5(fingerprint_row::text), 16))::bit(64)::bigint::numeric), 0)'
              ' FROM %I.%I AS fingerprint_row', format('table %I.%I ', n.nspname, c.relname), n.nspname, c.relname)
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE c.relkind = 'r' AND n.nspname NOT LIKE 'pg\_%' AND n.nspname <> 'information_schema'
ORDER BY n.nspname COLLATE "C", c.relname COLLATE "C"
\gexec

SELECT format('sequence %I.%I %s', schemaname, sequencename, coalesce(last_value::text, 'unused'))
FROM pg_sequences
ORDER BY schemaname COLLATE "C", sequencename COLLATE "C";

SELECT format('objects %s %s', kind, count(*))
FROM (
  SELECT CASE WHEN i.indisvalid THEN 'index' ELSE 'index-invalid' END AS kind, c.relnamespace AS nsp
  FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid
  UNION ALL
  SELECT 'constraint-' || con.contype::text || CASE WHEN con.convalidated THEN '' ELSE '-not-valid' END, con.connamespace
  FROM pg_constraint con
  UNION ALL
  SELECT 'trigger', c.relnamespace FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid WHERE NOT t.tgisinternal
  UNION ALL
  SELECT 'function', p.pronamespace FROM pg_proc p
  UNION ALL
  SELECT 'view', c.relnamespace FROM pg_class c WHERE c.relkind IN ('v', 'm')
  UNION ALL
  SELECT 'extension-' || e.extname::text, NULL FROM pg_extension e
) o
LEFT JOIN pg_namespace n ON n.oid = o.nsp
WHERE o.nsp IS NULL OR (n.nspname NOT LIKE 'pg\_%' AND n.nspname <> 'information_schema')
GROUP BY kind
ORDER BY kind COLLATE "C";
COMMIT;
