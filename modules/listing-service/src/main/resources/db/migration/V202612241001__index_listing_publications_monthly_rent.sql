-- listing-search BR-3, the rent filter and the two rent orders of the public list (E07-S9 spec E07S9-D2; ADR-012
-- decision 9: typed, indexed filter columns). A plain CREATE INDEX blocks writes on listing_publications for the build;
-- the table holds one row per published listing (test data on staging, the production switch off), so the build is short.
SET LOCAL lock_timeout = '5s';
CREATE INDEX ix_listing_publications_monthly_rent ON listing_publications (monthly_rent);
