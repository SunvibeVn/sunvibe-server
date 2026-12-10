package vn.sunvibe.listing.core.domain.model.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The report aggregate (listing-detail E07-S2 spec 5.1; plan E07S2-P9): it holds what the service checked, and refuses
 * a broken invariant as a programming error, never as a caller's 400.
 */
class ListingReportTest {

    private static final Instant NOW = Instant.parse("2026-12-09T03:00:00Z");
    private static final String REPORT_ID = "01JF0000000000000000000001";
    private static final String LISTING_ID = "01JF0000000000000000000002";
    private static final String IP_HASH = "a".repeat(64);
    private static final String UA_HASH = "b".repeat(64);
    private static final ListingReportContent WITH_CONSENT = ListingReportContent.of(
            ListingReportCategory.SUSPECTED_SCAM, "  Chủ nhà đòi đặt cọc trước  ", "a@b.vn", true,
            ListingReportConsent.CURRENT_NOTICE_VERSION, NOW);
    private static final ListingReportContent WITHOUT_CONSENT = ListingReportContent.of(
            ListingReportCategory.ALREADY_RENTED, null, null, null, null, NOW);

    @Test
    void create_validReport_sourcePage() {
        ListingReport report = ListingReport.create(REPORT_ID, LISTING_ID, 3, WITH_CONSENT, IP_HASH, UA_HASH, NOW);

        assertEquals(REPORT_ID, report.id());
        assertEquals(LISTING_ID, report.listingId());
        assertEquals(3, report.liveRevisionNoOrNull());
        assertSame(WITH_CONSENT, report.content());
        assertEquals(IP_HASH, report.ipHash());
        assertEquals(UA_HASH, report.userAgentHashOrNull());
        assertEquals(NOW, report.createdAt());
        assertEquals(ListingReportSource.PAGE, report.source());
    }

    static Stream<Arguments> badInvariants() {
        return Stream.of(
                Arguments.of(" ", LISTING_ID, null, WITH_CONSENT, IP_HASH, UA_HASH),
                Arguments.of(null, LISTING_ID, null, WITH_CONSENT, IP_HASH, UA_HASH),
                Arguments.of(REPORT_ID, " ", null, WITH_CONSENT, IP_HASH, UA_HASH),
                Arguments.of(REPORT_ID, null, null, WITH_CONSENT, IP_HASH, UA_HASH),
                Arguments.of(REPORT_ID, LISTING_ID, 0, WITH_CONSENT, IP_HASH, UA_HASH),
                Arguments.of(REPORT_ID, LISTING_ID, null, null, IP_HASH, null),
                Arguments.of(REPORT_ID, LISTING_ID, null, WITH_CONSENT, "a".repeat(63), UA_HASH),
                Arguments.of(REPORT_ID, LISTING_ID, null, WITH_CONSENT, "A".repeat(64), UA_HASH),
                Arguments.of(REPORT_ID, LISTING_ID, null, WITH_CONSENT, null, UA_HASH),
                Arguments.of(REPORT_ID, LISTING_ID, null, WITHOUT_CONSENT, IP_HASH, UA_HASH),
                Arguments.of(REPORT_ID, LISTING_ID, null, WITH_CONSENT, IP_HASH, "B".repeat(64)),
                Arguments.of(REPORT_ID, LISTING_ID, null, WITH_CONSENT, IP_HASH, "b".repeat(65)));
    }

    @ParameterizedTest
    @MethodSource("badInvariants")
    void create_badInvariants_refused(String id, String listingId, Integer revisionNo, ListingReportContent content,
                                      String ipHash, String userAgentHash) {
        assertThrows(IllegalArgumentException.class,
                () -> ListingReport.create(id, listingId, revisionNo, content, ipHash, userAgentHash, NOW));
    }

    @Test
    void create_noTime_refused() {
        assertThrows(IllegalArgumentException.class,
                () -> ListingReport.create(REPORT_ID, LISTING_ID, null, WITHOUT_CONSENT, IP_HASH, null, null));
    }
}
