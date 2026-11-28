package vn.sunvibe.listing.core.domain.repository;

import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;

/**
 * What the listing job reads of one listing that has a publication row (listing-publish E06-S7c spec 5.1, E06S7c-D3,
 * D4): the listing's own row, the published terms of its publication row, its freshness summary and the public
 * fingerprint the job stored last, if any. Its one caller is {@code ListingEvaluationService}.
 *
 * @param storedOrNull the stored fingerprint, or null when none is stored
 */
public record PublicationCandidate(ListingRow row, RevisionTerms publishedTerms, FreshnessSummary freshness,
                                   PublicFingerprint storedOrNull) {

    public PublicationCandidate {
        if (row == null || publishedTerms == null || freshness == null) {
            throw new IllegalArgumentException("a candidate holds the listing's row, its published terms and freshness");
        }
    }
}
