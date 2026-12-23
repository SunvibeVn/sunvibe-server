package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.usecase.staff.LeadAssigneeAccountUseCase;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;

import java.util.Collection;
import java.util.Map;

/**
 * Cross-module composition (listing-publish E06-S9 spec E06S9-D13; ADR-009): answers listing-service's staff names with
 * auth-service's published {@link LeadAssigneeAccountUseCase#findStaffDisplayNames}. Listing asks it for these names
 * only, each only where the caller may see it:
 * <ul>
 *   <li>takedowns: the staff actors of the takedown and archive rows of a listing the caller may read in detail
 *       (E06S9-D2);</li>
 *   <li>history: the actors of the history rows of a listing the caller may read (listing-publish E06S16a-D7);</li>
 *   <li>photo section: the photographers of a revision's photos, for the same readers, and of the photo a command
 *       answers with (listing-publish E06-S11 spec 4.1);</li>
 *   <li>code lookup: a listing's current Sale, for a caller who may read the listing (listing BR-5; listing-detail
 *       E07S15b-D6, D9).</li>
 * </ul>
 * The names never reach a log. An empty question costs no lookup.
 */
@Component
@RequiredArgsConstructor
public class AuthListingStaffDirectoryAdapter implements StaffDirectoryPort {

    private final LeadAssigneeAccountUseCase accounts;

    @Override
    public Map<String, String> displayNames(Collection<String> userIds) {
        return userIds.isEmpty() ? Map.of() : accounts.findStaffDisplayNames(userIds);
    }
}
