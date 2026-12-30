package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.ListingHistoryView;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingHistoryQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Use Case Implementation - a listing's history (listing-publish US-10 AC-1; E06-S16a spec E06S16a-D6 to D9), one
 * read-only {@code REPEATABLE_READ} snapshot without a lock: the id's form, the row and E05's standing, the scope of the
 * listing read (else the one 404), then one page of rows and one names read over the actors the caller may see named.
 * A caller who does not read reviews gets no name on an urgent unpublish, whoever took it down, and the directory is not
 * asked for an id that acts only there (E06S16a-D7). No user id is answered, and no name reaches a log.
 */
@Service
public class ListingHistoryQueryService implements ListingHistoryQueryUseCase {

    /** listing-publish E06S16a-D6: the rows of one page. */
    static final int PAGE_SIZE = 50;

    private static final Pattern ID = Pattern.compile("^[0-9A-Z]{26}$");

    private final ListingDomainRepository listings;
    private final AdvertisingRightPort rights;
    private final StaffDirectoryPort staff;

    public ListingHistoryQueryService(ListingDomainRepository listings, AdvertisingRightPort rights,
                                      StaffDirectoryPort staff) {
        this.listings = listings;
        this.rights = rights;
        this.staff = staff;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListingHistoryView history(String listingId, String cursorOrNull, ListingViewer viewer) {
        Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        if (listingId == null || !ID.matcher(listingId).matches()) {
            throw new ListingNotFoundException();
        }
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        String assignee = rights.standings(List.of(row.agreementId()), now).stream()
                .filter(found -> row.agreementId().equals(found.agreementId()))
                .findFirst()
                .map(AgreementStandingFacts::basisLeadAssigneeIdOrNull)
                .orElse(null);
        Set<String> authorities = viewer.expandedAuthorities();
        // listing BR-5: the scope of the listing read; outside it, the one "not found"
        if (!ListingAccessPolicy.mayReadListing(authorities, viewer.userId(), assignee)) {
            throw new ListingNotFoundException();
        }
        List<ListingHistoryEntry> entries = listings.findHistory(listingId, cursorOrNull, PAGE_SIZE + 1);
        boolean hasMore = entries.size() > PAGE_SIZE;
        List<ListingHistoryEntry> page = entries.subList(0, Math.min(PAGE_SIZE, entries.size()));
        boolean takedownActorNamed = ListingAccessPolicy.mayReadReviews(authorities);
        Set<String> asked = new LinkedHashSet<>();
        for (ListingHistoryEntry entry : page) {
            if (named(entry, takedownActorNamed)) {
                asked.add(entry.actorIdOrNull());
            }
        }
        Map<String, String> names = asked.isEmpty() ? Map.of() : staff.displayNames(List.copyOf(asked));
        List<ListingHistoryView.Item> items = page.stream()
                .map(entry -> new ListingHistoryView.Item(entry.action(), entry.revisionNoOrNull(),
                        named(entry, takedownActorNamed) ? names.get(entry.actorIdOrNull()) : null,
                        entry.actorIdOrNull() == null, entry.occurredAt()))
                .toList();
        return new ListingHistoryView(items, hasMore, hasMore ? page.getLast().id() : null);
    }

    /**
     * Whether the row's actor is named to the caller (E06S16a-D7): a staff actor, except on an urgent unpublish for a
     * caller who does not read reviews (listing-publish BR-7, E06S9-D2).
     */
    private static boolean named(ListingHistoryEntry entry, boolean takedownActorNamed) {
        return entry.actorIdOrNull() != null
                && (takedownActorNamed || entry.action() != ListingHistoryAction.LISTING_TAKEN_DOWN);
    }
}
