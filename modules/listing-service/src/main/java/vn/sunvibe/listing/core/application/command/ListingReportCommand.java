package vn.sunvibe.listing.core.application.command;

import vn.sunvibe.listing.core.domain.model.report.ListingReportCategory;

/**
 * An anonymous visitor's report of a listing (listing-detail US-8, BR-11; E07-S2 spec 4.1, 5.2): the fields of the
 * request as sent, checked by the service, and the caller's address and browser as the server saw them. The contact and
 * the description are private (listing BR-13): this text never shows them.
 *
 * @param listingCode                the public code the page names, any text up to 32 characters
 * @param category                   the reason of the report
 * @param descriptionOrNull          the description as typed, or null
 * @param contactOrNull              the phone or e-mail as typed, or null
 * @param consentAcceptedOrNull      the consent's {@code accepted}, or null when no consent was sent
 * @param consentNoticeVersionOrNull the consent's {@code noticeVersion}, or null when no consent was sent
 * @param clientAddress              the raw {@code getRemoteAddr()} of the request (E07S2-D4)
 * @param userAgentOrNull            the {@code User-Agent} header, or null when the request has none
 */
public record ListingReportCommand(String listingCode, ListingReportCategory category, String descriptionOrNull,
                                   String contactOrNull, Boolean consentAcceptedOrNull,
                                   String consentNoticeVersionOrNull, String clientAddress, String userAgentOrNull) {

    /** listing BR-13: the contact, description, address and browser never reach a log through this text. */
    @Override
    public String toString() {
        return "ListingReportCommand[category=" + category + "]";
    }
}
