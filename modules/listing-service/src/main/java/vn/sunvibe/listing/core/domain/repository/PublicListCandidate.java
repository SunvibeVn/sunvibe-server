package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;

import java.time.Instant;

/**
 * What the public list reads of one listing that passed its SQL prefilter (listing-search E07-S13 spec E07S13-D8): the
 * listing's own row, the published terms of its publication row, its freshness summary, and the code and put-live time
 * the list is ordered by. Its one caller is {@code ListingPublicQueryService}.
 */
public record PublicListCandidate(ListingRow row, RevisionTerms publishedTerms, FreshnessSummary freshness, String code,
                                  Instant wentLiveAt) {

    public PublicListCandidate {
        if (row == null || publishedTerms == null || freshness == null || code == null || wentLiveAt == null) {
            throw new IllegalArgumentException(
                    "a list candidate holds the listing's row, its published terms, freshness, code and live time");
        }
    }
}
