package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;

import java.time.Instant;

/**
 * What the sitemap feed reads of one listing that passed the public list's SQL prefilter (listing-detail E07-S4 spec
 * E07S4-D8): the listing's own row, the published terms, freshness and code, what its address is built from (the type,
 * the bedrooms and the ward), and the times of its put live and of its last public change, the second null for a row
 * written without it (E07S4-D7). Its one caller is {@code ListingSitemapQueryService}.
 */
public record SitemapCandidate(ListingRow row, RevisionTerms publishedTerms, FreshnessSummary freshness, String code,
                               String propertyTypeOrNull, int bedrooms, String provinceCodeOrNull,
                               String wardCodeOrNull, Instant wentLiveAt, Instant publicChangedAtOrNull) {

    public SitemapCandidate {
        if (row == null || publishedTerms == null || freshness == null || code == null || wentLiveAt == null) {
            throw new IllegalArgumentException(
                    "a feed candidate holds the listing's row, its published terms, freshness, code and live time");
        }
        if ((provinceCodeOrNull == null) != (wardCodeOrNull == null)) {
            throw new IllegalArgumentException("a feed candidate's province and ward come together");
        }
    }

    /** When the public data last changed (E07S4-D7): the stored time, or the put-live time when none was stored. */
    public Instant lastChangedAt() {
        return publicChangedAtOrNull == null ? wentLiveAt : publicChangedAtOrNull;
    }
}
