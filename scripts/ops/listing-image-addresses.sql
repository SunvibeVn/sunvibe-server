-- The keys of every public copy of a listing's photos that is not gone yet, two for each copy, for an urgent purge
-- (listing-publish E06-S14 spec 5.11, E06S14-D16; scripts/ops/README.md section 18). The address of an image is the base URL
-- of the image host, a slash and the key. A copy counts as gone only once both its addresses answered 404. Read-only; one
-- key a line. The code is accepted in lower case too, as an address holds it. Refused (psql exits 3) when no listing has the
-- code, so that no line always means that no copy is left. The keys stay out of every pull request, issue and chat.
-- psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -v code=<TD-XXXX-XXXX> -f scripts/ops/listing-image-addresses.sql
\set QUIET on
\set ON_ERROR_STOP on
\pset format unaligned
\pset tuples_only on
\if :{?code}
\else
  \set code ''
\endif

BEGIN TRANSACTION READ ONLY;
SET LOCAL lock_timeout = '5s';
SET LOCAL statement_timeout = '60s';
SELECT count(*) = 1 AS known FROM listings WHERE code = upper(:'code' COLLATE "C")
\gset
\if :known
\else
  DO $$ BEGIN RAISE EXCEPTION 'refused: no listing has this code'; END $$;
\endif

SELECT c.image_id || '/' || file.name
FROM listing_photo_copies c JOIN listings l ON l.id = c.listing_id CROSS JOIN (VALUES ('1600.jpg'), ('400.jpg')) file (name)
WHERE l.code = upper(:'code' COLLATE "C") AND c.state <> 'GONE'
ORDER BY c.created_at, c.image_id, file.name;

ROLLBACK;
