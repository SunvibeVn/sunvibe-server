package vn.sunvibe.listing.core.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.command.ListingReportCommand;
import vn.sunvibe.listing.core.application.query.ListingReportResult;
import vn.sunvibe.listing.core.application.shared.ListingReportSettings;
import vn.sunvibe.listing.core.application.shared.external.security.ListingReportHashPort;
import vn.sunvibe.listing.core.application.usecase.ListingReportCommandUseCase;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.report.ListingReport;
import vn.sunvibe.listing.core.domain.model.report.ListingReportContent;
import vn.sunvibe.listing.core.domain.repository.ListingReportDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ReportedListing;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * Use Case Implementation - the anonymous report of a listing (listing-detail US-8, BR-11; E07-S2 spec 3.4 steps 4 to
 * 9, E07S2-D1, D6, D7, D9, D14). One transaction: the content is checked first, so an invalid request is refused even
 * with the slice switched off; then a switched-off slice, a malformed code or an unknown listing ends with nothing read
 * or stored; otherwise the address is hashed, the browser only with a consent, and the report is stored unless the same
 * caller reported the same listing for the same reason in the last 24 hours (the absorber holds its advisory lock until
 * this transaction ends). Every exit returns the same result, and no outbox event is written.
 *
 * <p>The one log line names the stored report's id and category only, never the code, contact, description, address
 * or browser (listing BR-13); a dropped, absorbed or switched-off report logs nothing.
 *
 * <p>The report route calls {@link #switchedOffAnswer()} only, which touches nothing (listing-detail E07-S3 spec
 * E07S3-D1, owner 2026-12-10); {@link #submit} is kept, with its tests, for a later decision.
 */
@Service
public class ListingReportCommandService implements ListingReportCommandUseCase {

    private static final Logger LOG = LoggerFactory.getLogger(ListingReportCommandService.class);

    /** E07S2-D6: a repeat of the same listing, reason and address within this window is absorbed. */
    private static final Duration REPEAT_WINDOW = Duration.ofHours(24);

    private final ListingReportDomainRepository reports;
    private final ListingReportHashPort hashes;
    private final IdGenerator<String> ids;
    private final ListingReportSettings settings;

    public ListingReportCommandService(ListingReportDomainRepository reports, ListingReportHashPort hashes,
                                       IdGenerator<String> ids, ListingReportSettings settings) {
        this.reports = reports;
        this.hashes = hashes;
        this.ids = ids;
        this.settings = settings;
    }

    @Override
    @Transactional
    public ListingReportResult submit(ListingReportCommand command) {
        ListingReportResult result = new ListingReportResult(settings.companyChannelOrNull());
        // PostgreSQL keeps microseconds: the stored time equals the one the absorber compares (java-core.md)
        Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        ListingReportContent content = ListingReportContent.of(command.category(), command.descriptionOrNull(),
                command.contactOrNull(), command.consentAcceptedOrNull(), command.consentNoticeVersionOrNull(), now);
        if (!settings.reportsOn() || !ListingCode.isWellFormed(command.listingCode())) {
            return result;
        }
        Optional<ReportedListing> listing = reports.findReportedListing(command.listingCode());
        if (listing.isEmpty()) {
            return result;
        }
        String ipHash = hashes.hashAddress(command.clientAddress());
        // E07S2-D9: the browser is kept only as evidence of a consent
        String userAgentHash = content.consentOrNull() == null ? null : hashes.hashUserAgent(command.userAgentOrNull());
        ListingReport report = ListingReport.create(ids.generateId(), listing.get().listingId(),
                listing.get().liveRevisionNoOrNull(), content, ipHash, userAgentHash, now);
        if (reports.addUnlessRepeated(report, now.minus(REPEAT_WINDOW))) {
            LOG.info("Listing report stored: id={}, category={}", report.id(), content.category());
        }
        return result;
    }

    /** listing-detail E07-S3 spec E07S3-D1: the configured channel only; no read, no write, no hash, no log line. */
    @Override
    public ListingReportResult switchedOffAnswer() {
        return new ListingReportResult(settings.companyChannelOrNull());
    }
}
