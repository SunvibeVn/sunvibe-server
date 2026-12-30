package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.query.ListingCodeLookupView;
import vn.sunvibe.listing.core.application.query.ListingListView;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitProfileFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitProfilePort;
import vn.sunvibe.listing.core.application.shared.external.property.WardCatalogPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.listing.core.application.usecase.ListingCodeLookupQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingListCandidate;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The code lookup (listing-detail US-12, E07-S15b spec section 4.3, E07S15b-D2 to D9, D24). The text is read as one
 * listing code; the listing that holds it is answered only to a caller who may read it (listing BR-5), with the state,
 * verdict, reasons and groups the internal list answers for it now (E07S15b-D4), its place from the publication snapshot
 * or else the unit profile (D6) and its current Sale (D9). A code no listing holds and a listing outside the caller's
 * scope give the same view and read nothing more after the standing. No log line and no write (D8).
 */
@Service
public class ListingCodeLookupQueryService implements ListingCodeLookupQueryUseCase {

    private final ListingDomainRepository listings;
    private final UnitProfilePort profiles;
    private final WardCatalogPort wards;
    private final StaffDirectoryPort directory;
    private final ListingListItemAssembler items;

    public ListingCodeLookupQueryService(ListingDomainRepository listings, AdvertisingRightPort rights,
                                         DisplayConditionsAssembler assembler, UnitProfilePort profiles,
                                         WardCatalogPort wards, StaffDirectoryPort directory) {
        this.listings = listings;
        this.profiles = profiles;
        this.wards = wards;
        this.directory = directory;
        this.items = new ListingListItemAssembler(listings, rights, assembler);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListingCodeLookupView lookup(String text, ListingViewer viewer) {
        return lookupAt(text, viewer, AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS));
    }

    /** The answer at {@code now}, read once for the lookup (E07S15b-D24). */
    ListingCodeLookupView lookupAt(String text, ListingViewer viewer, Instant now) {
        // (1) the text: an owner request code or no listing code reads nothing
        ListingCodeNormalizer.Normalized normalized = ListingCodeNormalizer.normalize(text);
        if (normalized.kind() == ListingCodeNormalizer.Kind.OWNER_REQUEST_CODE) {
            return ListingCodeLookupView.ownerRequestCode();
        }
        if (normalized.kind() != ListingCodeNormalizer.Kind.LISTING_CODE) {
            return ListingCodeLookupView.noMatch();
        }
        // (2) the listing that holds the code, exact match
        Optional<ListingListCandidate> found = listings.findListCandidateByCode(normalized.codeOrNull());
        if (found.isEmpty()) {
            return ListingCodeLookupView.noMatch();
        }
        ListingListCandidate candidate = found.get();
        String agreementId = candidate.row().agreementId();
        // (3) the scope, listing BR-5: out of scope is the unknown code's view, and nothing else is read
        Map<String, AgreementStandingFacts> standings = items.standingsOf(List.of(agreementId), now);
        AgreementStandingFacts standing = standings.get(agreementId);
        String assigneeOrNull = standing == null ? null : standing.basisLeadAssigneeIdOrNull();
        if (!ListingAccessPolicy.mayReadListing(viewer.expandedAuthorities(), viewer.userId(), assigneeOrNull)) {
            return ListingCodeLookupView.noMatch();
        }
        // (4) the list's answer for this listing (E07S15b-D4); none means out of scope
        List<ListingListView.Item> answered = items.itemsOf(List.of(candidate), standings, viewer, now);
        if (answered.isEmpty()) {
            return ListingCodeLookupView.noMatch();
        }
        ListingListView.Item item = answered.getFirst();
        // (5) the place (E07S15b-D6)
        Place place = placeOf(item.code(), candidate.row().unitId());
        // (6) the current Sale (E07S15b-D9): no standing or no assignee gives no name
        String saleNameOrNull = assigneeOrNull == null ? null
                : directory.displayNames(List.of(assigneeOrNull)).get(assigneeOrNull);
        boolean assignedToViewer = assigneeOrNull != null && assigneeOrNull.equals(viewer.userId());
        // (7) found
        return new ListingCodeLookupView(ListingCodeLookupView.Outcome.FOUND,
                new ListingCodeLookupView.Found(item.listingId(), item.code(), place.propertyTypeOrNull(),
                        place.wardNameOrNull(), place.wardTypeOrNull(), place.provinceNameOrNull(), item.state(),
                        item.visible(), item.conditionsRead(), item.reasons(), item.reasonGroups(), saleNameOrNull,
                        assignedToViewer));
    }

    /**
     * The property type and the ward from the publication snapshot when the listing has one, else from the unit
     * profile, else none. The ward's name, kind and province come from the catalog, and only for a ward the catalog
     * holds in the source's province; otherwise the three are null and the type is kept (E07S15b-D6, ASSUMPTION A6).
     */
    private Place placeOf(String code, String unitId) {
        Source source = sourceOf(code, unitId);
        if (source.wardCodeOrNull() == null) {
            return new Place(source.propertyTypeOrNull(), null, null, null);
        }
        Optional<WardFacts> ward = wards.ward(source.wardCodeOrNull())
                .filter(facts -> source.provinceCodeOrNull() != null
                        && source.provinceCodeOrNull().equals(facts.provinceCode()));
        return ward.map(facts -> new Place(source.propertyTypeOrNull(), facts.wardName(), facts.wardType(),
                        facts.provinceName()))
                .orElseGet(() -> new Place(source.propertyTypeOrNull(), null, null, null));
    }

    /** The publication snapshot's type and ward codes, else the unit profile's, else none. */
    private Source sourceOf(String code, String unitId) {
        Optional<ListingPublication> publication = listings.findPublication(code);
        if (publication.isPresent()) {
            return new Source(publication.get().propertyTypeOrNull(), publication.get().provinceCodeOrNull(),
                    publication.get().wardCodeOrNull());
        }
        Optional<UnitProfileFacts> profile = profiles.profile(unitId);
        return profile.map(facts -> new Source(facts.assetTypeOrNull(), facts.provinceCodeOrNull(),
                        facts.wardCodeOrNull()))
                .orElseGet(() -> new Source(null, null, null));
    }

    /** Where the place is read from; any part may be null. */
    private record Source(String propertyTypeOrNull, String provinceCodeOrNull, String wardCodeOrNull) {
    }

    /** The place of a found listing; any part may be null. */
    private record Place(String propertyTypeOrNull, String wardNameOrNull, String wardTypeOrNull,
                         String provinceNameOrNull) {
    }
}
