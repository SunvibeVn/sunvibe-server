package vn.sunvibe.listing.core.domain.repository;

import java.time.LocalDate;
import java.time.Instant;

/**
 * The keyset of the public list (listing-search E07-S13 spec E07S13-D8; E07-S8 spec 5.1, 5.3): the last candidate read,
 * by its confirmation date, its put-live time, its code and its published monthly rent, every key of the list's three
 * orders. The next read starts after it in the order it was read in.
 */
public record PublicListCursor(LocalDate confirmedOn, Instant wentLiveAt, String code, long monthlyRent) {

    public PublicListCursor {
        if (confirmedOn == null || wentLiveAt == null || code == null) {
            throw new IllegalArgumentException("a list cursor holds a confirmation date, a live time and a code");
        }
    }

    /** The cursor after that candidate. */
    public static PublicListCursor after(PublicListCandidate candidate) {
        return new PublicListCursor(candidate.freshness().confirmedOnOrNull(), candidate.wentLiveAt(), candidate.code(),
                candidate.publishedTerms().monthlyRent());
    }
}
