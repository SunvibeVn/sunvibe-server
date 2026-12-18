package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;

import java.util.Objects;

/**
 * What the internal list reads of one listing that met the conditions of its criteria (listing-publish E06S16a-D4,
 * D5): the listing's own row, its freshness summary, the live revision's terms and whether a publication row exists.
 *
 * @param liveTermsOrNull the live revision's terms, its fees in fee number order; null without a live revision
 * @param published       the listing has a publication row
 */
public record ListingListCandidate(ListingRow row, FreshnessSummary freshness, RevisionTerms liveTermsOrNull,
                                   boolean published) {

    public ListingListCandidate {
        Objects.requireNonNull(row, "row");
        Objects.requireNonNull(freshness, "freshness");
    }
}
