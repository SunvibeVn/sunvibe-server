package vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import vn.sunvibe.listing.core.domain.model.report.ListingReport;
import vn.sunvibe.listing.core.domain.model.report.ListingReportCategory;
import vn.sunvibe.listing.core.domain.model.report.ListingReportConsent;
import vn.sunvibe.listing.core.domain.model.report.ListingReportContent;
import vn.sunvibe.listing.core.domain.model.report.ListingReportSource;
import vn.sunvibe.listing.core.domain.model.report.ReporterContact;
import vn.sunvibe.listing.core.domain.model.report.ReporterContactType;
import vn.sunvibe.shared.testsupport.StoredColumns;

/** The row of a report, column by column (SV-280): each value is one no other column has. Nothing reads it back. */
class ListingReportEntityMapperTest {

    private static final String IP_HASH = "a".repeat(64);
    private static final String USER_AGENT_HASH = "b".repeat(64);

    @Test
    void report_withAContact_writesEachColumnItsOwnValue() {
        ListingReport report = ListingReport.create("report-1", "listing-1", 9,
                new ListingReportContent(ListingReportCategory.ALREADY_RENTED, "description-1",
                        new ReporterContact(ReporterContactType.EMAIL, "contact-1"),
                        new ListingReportConsent("notice-1", "purpose-1", at(1))),
                IP_HASH, USER_AGENT_HASH, at(2));

        assertEquals(expected("id", "report-1", "listing_id", "listing-1", "live_revision_no", 9,
                "category", ListingReportCategory.ALREADY_RENTED, "description", "description-1",
                "contact_type", ReporterContactType.EMAIL, "contact_value", "contact-1",
                "consent_notice_version", "notice-1", "consent_purpose", "purpose-1", "consent_accepted_at", at(1),
                "user_agent_hash", USER_AGENT_HASH, "ip_hash", IP_HASH, "source", ListingReportSource.PAGE,
                "created_at", at(2)),
                StoredColumns.of(new ListingReportEntityMapper().toEntity(report)));
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
