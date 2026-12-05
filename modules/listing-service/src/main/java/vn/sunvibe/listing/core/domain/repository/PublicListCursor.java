package vn.sunvibe.listing.core.domain.repository;

import java.time.LocalDate;
import java.time.Instant;

/**
 * The keyset of the public list (listing-search E07-S13 spec E07S13-D8): the last candidate read, by its confirmation
 * date, its put-live time and its code, the list's full order. The next read starts after it.
 */
public record PublicListCursor(LocalDate confirmedOn, Instant wentLiveAt, String code) {

    public PublicListCursor {
        if (confirmedOn == null || wentLiveAt == null || code == null) {
            throw new IllegalArgumentException("a list cursor holds a confirmation date, a live time and a code");
        }
    }

    /** The cursor after that candidate. */
    public static PublicListCursor after(PublicListCandidate candidate) {
        return new PublicListCursor(candidate.freshness().confirmedOnOrNull(), candidate.wentLiveAt(), candidate.code());
    }
}
