package vn.sunvibe.listing.core.domain.model.report;

import vn.sunvibe.listing.core.domain.exception.ListingReportValueException;

import java.time.Instant;

/**
 * The reporter's consent to keep their contact (listing-detail BR-11; E07-S2 spec E07S2-D9): the version of the
 * sentence they saw, the one purpose it names, and the report's time. It exists only with a contact.
 *
 * @param noticeVersion the version of the consent sentence, always the current one
 * @param purpose       what the contact may be used for
 * @param acceptedAt    the report's time
 */
public record ListingReportConsent(String noticeVersion, String purpose, Instant acceptedAt) {

    /** The version of the consent sentence the page shows; a change of the sentence raises it (BR-11). */
    public static final String CURRENT_NOTICE_VERSION = "listing-report-2026-11-14";

    /** The one use of the contact: calling the reporter back about this report. */
    public static final String PURPOSE = "LISTING_REPORT_CONTACT";

    public ListingReportConsent {
        if (noticeVersion == null || purpose == null || acceptedAt == null) {
            throw new IllegalArgumentException("a consent needs its version, purpose and time");
        }
    }

    /**
     * The consent given at {@code now} to the sentence of {@code noticeVersion}. Another version than the current one is
     * refused on {@code consent.noticeVersion}, so an old page cannot store a sentence the reporter did not see.
     */
    public static ListingReportConsent accept(String noticeVersion, Instant now) {
        if (!CURRENT_NOTICE_VERSION.equals(noticeVersion)) {
            throw new ListingReportValueException("consent.noticeVersion");
        }
        return new ListingReportConsent(CURRENT_NOTICE_VERSION, PURPOSE, now);
    }
}
