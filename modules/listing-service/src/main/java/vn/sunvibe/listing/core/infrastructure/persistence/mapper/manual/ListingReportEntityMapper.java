package vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.domain.model.report.ListingReport;
import vn.sunvibe.listing.core.domain.model.report.ListingReportConsent;
import vn.sunvibe.listing.core.domain.model.report.ListingReportContent;
import vn.sunvibe.listing.core.domain.model.report.ReporterContact;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingReportEntity;

/**
 * Manual Mapper - a report to its row (listing-detail E07-S2 spec E07S2-D6, D18). It maps one way: nothing reads a
 * report back in this slice. A report without a contact has no consent, so both groups of columns stay null together.
 */
@Component
public class ListingReportEntityMapper {

    public ListingReportEntity toEntity(ListingReport report) {
        ListingReportContent content = report.content();
        ReporterContact contact = content.contactOrNull();
        ListingReportConsent consent = content.consentOrNull();
        return ListingReportEntity.builder()
                .id(report.id())
                .listingId(report.listingId())
                .liveRevisionNo(report.liveRevisionNoOrNull())
                .category(content.category())
                .description(content.descriptionOrNull())
                .contactType(contact == null ? null : contact.type())
                .contactValue(contact == null ? null : contact.value())
                .consentNoticeVersion(consent == null ? null : consent.noticeVersion())
                .consentPurpose(consent == null ? null : consent.purpose())
                .consentAcceptedAt(consent == null ? null : consent.acceptedAt())
                .userAgentHash(report.userAgentHashOrNull())
                .ipHash(report.ipHash())
                .source(report.source())
                .createdAt(report.createdAt())
                .build();
    }
}
