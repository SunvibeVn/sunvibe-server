-- listing-search E07-S8 spec E07S8-D10 (ADR-012 decision 9): the place filters of the public list.
-- A plain CREATE INDEX blocks writes on listing_publications for the build; the table holds one row per published
-- listing (hundreds on staging, the production switch off), so the build is short (flyway.md).
SET LOCAL lock_timeout = '5s';
CREATE INDEX ix_listing_publications_place ON listing_publications (province_code, ward_code);
