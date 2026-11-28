package vn.sunvibe.listing.core.domain.repository;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CODE;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.CREATED;

/**
 * What the listing job reads of one listing with a publication row (listing-publish E06-S7c spec 5.1): its row, its
 * published terms and its freshness summary are always there; the stored fingerprint may be absent.
 */
class PublicationCandidateTest {

    private static final ListingRow ROW = new ListingRow("01LISTING00000000000000001", CODE,
            "01UNIT00000000000000000001", TransactionType.LONG_TERM_RENT, "01AGREEMENT000000000000001",
            ListingState.PUBLISHED, "S1", CREATED, 7L);

    @Test
    void new_nullPart_refused() {
        RevisionTerms terms = RevisionFixtures.inEffectTerms();
        FreshnessSummary freshness = FreshnessSummary.none();

        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new PublicationCandidate(null, terms, freshness, null), "no row"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new PublicationCandidate(ROW, null, freshness, null), "no terms"),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new PublicationCandidate(ROW, terms, null, null), "no freshness summary"));
    }
}
