package vn.sunvibe.listing.core.application.service;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.command.ListingReportCommand;
import vn.sunvibe.listing.core.application.query.ListingReportResult;
import vn.sunvibe.listing.core.application.shared.ListingReportSettings;
import vn.sunvibe.listing.core.domain.exception.ListingReportValueException;
import vn.sunvibe.listing.core.domain.model.report.ListingReport;
import vn.sunvibe.listing.core.domain.model.report.ListingReportCategory;
import vn.sunvibe.listing.core.domain.repository.ReportedListing;
import vn.sunvibe.listing.core.testsupport.InMemoryListingReportRepository;
import vn.sunvibe.listing.core.testsupport.RecordingListingReportHashPort;
import vn.sunvibe.shared.generator.id.IdGenerator;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The report command (listing-detail E07-S2 spec 3.4 steps 4 to 9, E07S2-D1, D7, D14): the content checked before the
 * switch, then nothing read for a switched-off slice, a malformed code or an unknown listing, the address always hashed
 * and the browser only with a consent, the repeat window of 24 hours before the report's time, and the same answer,
 * carrying the company channel, whatever happened. The route answers through {@code switchedOffAnswer} (E07-S3 spec
 * E07S3-D1), which reads, stores and hashes nothing; {@code submit} is kept with no entry point.
 */
class ListingReportCommandServiceTest {

    private static final String REPORT_ID = "01JREPORT00000000000000001";
    private static final String CODE = "TD-2222-2222";
    private static final String LISTING_ID = "01JLISTING0000000000000001";
    private static final String DESCRIPTION = "Căn này đã có người thuê từ tháng trước rồi";

    private final InMemoryListingReportRepository reports = new InMemoryListingReportRepository();
    private final RecordingListingReportHashPort hashes = new RecordingListingReportHashPort();
    private final IdGenerator<String> ids = () -> REPORT_ID;

    @Test
    void submit_switchOffInvalidContent_refusedFirst() {
        ListingReportCommandService service = service(false, null);

        ListingReportValueException refused = assertThrows(ListingReportValueException.class,
                () -> service.submit(command(CODE, ListingReportCategory.OTHER, "a".repeat(1001), null, null)));

        assertEquals("description", refused.field());
        assertEquals(List.of(), reports.lookups());
    }

    @Test
    void submit_switchOff_noLookupNoHashSameResult() {
        reports.knowListing(CODE, new ReportedListing(LISTING_ID, 1));

        ListingReportResult result = service(false, "1900 0000").submit(valid(CODE));

        assertEquals(new ListingReportResult("1900 0000"), result);
        assertEquals(List.of(), reports.lookups());
        assertEquals(List.of(), hashes.addresses());
        assertEquals(List.of(), reports.adds());
    }

    @Test
    void submit_malformedCode_noLookup() {
        ListingReportResult result = service(true, "1900 0000").submit(valid("td-abc"));

        assertEquals(new ListingReportResult("1900 0000"), result);
        assertEquals(List.of(), reports.lookups());
        assertEquals(List.of(), hashes.addresses());
    }

    @Test
    void submit_unknownCode_noAdd() {
        ListingReportResult result = service(true, "1900 0000").submit(valid(CODE));

        assertEquals(new ListingReportResult("1900 0000"), result);
        assertEquals(List.of(CODE), reports.lookups());
        assertEquals(List.of(), hashes.addresses());
        assertEquals(List.of(), reports.adds());
    }

    @Test
    void submit_knownListing_storedWithRepeatSinceDayBefore() {
        reports.knowListing(CODE, new ReportedListing(LISTING_ID, 3));

        service(true, null).submit(valid(CODE));

        assertEquals(1, reports.adds().size());
        InMemoryListingReportRepository.Add add = reports.adds().getFirst();
        ListingReport report = add.report();
        assertEquals(report.createdAt().minus(Duration.ofHours(24)), add.repeatSince());
        assertEquals(LISTING_ID, report.listingId());
        assertEquals(3, report.liveRevisionNoOrNull());
        assertEquals("a".repeat(64), report.ipHash());
        assertEquals(26, report.id().length());
        assertEquals(REPORT_ID, report.id());
        assertEquals(report.createdAt().truncatedTo(ChronoUnit.MICROS), report.createdAt());
        assertEquals(List.of("203.0.113.7"), hashes.addresses());
    }

    @Test
    void submit_withConsent_userAgentHashed() {
        reports.knowListing(CODE, new ReportedListing(LISTING_ID, null));

        service(true, null).submit(command(CODE, ListingReportCategory.SUSPECTED_SCAM, null, "0905 123 456", true));

        assertEquals(List.of("UA/1"), hashes.userAgents());
        assertEquals("b".repeat(64), reports.stored().getFirst().userAgentHashOrNull());
    }

    @Test
    void submit_withoutContact_userAgentNotHashed() {
        reports.knowListing(CODE, new ReportedListing(LISTING_ID, 1));

        service(true, null).submit(command(CODE, ListingReportCategory.ALREADY_RENTED, null, null, true));

        assertEquals(List.of(), hashes.userAgents());
        assertNull(reports.stored().getFirst().userAgentHashOrNull());
        assertNull(reports.stored().getFirst().content().consentOrNull());
    }

    @Test
    void submit_anyCase_resultCarriesChannel() {
        reports.knowListing(CODE, new ReportedListing(LISTING_ID, 1));
        ListingReportCommandService on = service(true, null);

        List<ListingReportResult> results = Arrays.asList(
                service(false, null).submit(valid(CODE)),
                on.submit(valid("td-abc")),
                on.submit(valid("TD-3333-3333")),
                on.submit(valid(CODE)),
                on.submit(valid(CODE)));

        assertEquals(List.of(new ListingReportResult(null), new ListingReportResult(null),
                new ListingReportResult(null), new ListingReportResult(null), new ListingReportResult(null)), results);
        assertEquals(List.of(true, false), reports.adds().stream().map(InMemoryListingReportRepository.Add::stored)
                .toList());
    }

    /** E07S3-D1: the route's answer carries the channel and reads, stores and hashes nothing, even with the switch on. */
    @Test
    void switchedOffAnswer_channelSet_channelNoWrite() {
        reports.knowListing(CODE, new ReportedListing(LISTING_ID, 1));

        ListingReportResult result = service(true, "1900 0000").switchedOffAnswer();

        assertEquals(new ListingReportResult("1900 0000"), result);
        assertEquals(List.of(), reports.lookups());
        assertEquals(List.of(), reports.adds());
        assertEquals(List.of(), hashes.addresses());
        assertEquals(List.of(), hashes.userAgents());
    }

    private ListingReportCommandService service(boolean reportsOn, String channel) {
        return new ListingReportCommandService(reports, hashes, ids, new ListingReportSettings(reportsOn, channel));
    }

    private static ListingReportCommand valid(String code) {
        return command(code, ListingReportCategory.OTHER, DESCRIPTION, null, null);
    }

    private static ListingReportCommand command(String code, ListingReportCategory category, String description,
                                                String contact, Boolean consent) {
        return new ListingReportCommand(code, category, description, contact, consent,
                consent == null ? null : "listing-report-2026-11-14", "203.0.113.7", "UA/1");
    }
}
