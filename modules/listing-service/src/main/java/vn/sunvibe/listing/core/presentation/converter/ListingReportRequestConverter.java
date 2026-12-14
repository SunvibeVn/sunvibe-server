package vn.sunvibe.listing.core.presentation.converter;

import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.command.ListingReportCommand;
import vn.sunvibe.listing.core.application.query.ListingReportResult;
import vn.sunvibe.listing.core.presentation.dto.request.ListingReportConsentInput;
import vn.sunvibe.listing.core.presentation.dto.request.ListingReportRequest;
import vn.sunvibe.listing.core.presentation.dto.response.ListingReportResponse;

/**
 * The report request and the request's own facts to the command, and the result to the answer (listing-detail E07-S2
 * spec 5.4): a pure function of its arguments. The fields go as sent; the service checks them.
 */
@Component
public class ListingReportRequestConverter {

    /**
     * @param request         the validated body
     * @param clientAddress   the request's {@code getRemoteAddr()}
     * @param userAgentOrNull the {@code User-Agent} header, or null
     */
    public ListingReportCommand toCommand(ListingReportRequest request, String clientAddress, String userAgentOrNull) {
        ListingReportConsentInput consent = request.consent();
        return new ListingReportCommand(request.listingCode(), request.category(), request.description(),
                request.contact(), consent == null ? null : consent.accepted(),
                consent == null ? null : consent.noticeVersion(), clientAddress, userAgentOrNull);
    }

    public ListingReportResponse toResponse(ListingReportResult result) {
        return new ListingReportResponse(result.companyChannelOrNull());
    }
}
