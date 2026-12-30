package vn.sunvibe.listing.core.application.service;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.query.EarlierListingsView;
import vn.sunvibe.listing.core.application.query.TakedownMarksView;
import vn.sunvibe.listing.core.application.shared.external.account.StaffDirectoryPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.application.shared.external.property.UnitPlacementFacts;
import vn.sunvibe.listing.core.application.usecase.ListingTakedownQueryUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveRecord;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.TakedownMark;
import vn.sunvibe.listing.core.domain.model.listing.TakedownRecord;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.repository.EarlierListing;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.TakedownEntry;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Use Case Implementation - the takedown-mark and earlier-listing reads (listing-publish BR-7, BR-12, US-1 AC-6, US-4
 * AC-2; E06-S9 spec E06S9-D2, D10, D12, D13). Each read is one read-only {@code REPEATABLE_READ} snapshot without a lock.
 * The marks: the id's form, the row and E05's standing, the scope of the listing read (else the one 404), the marks in one
 * statement; their details and the actors' names only for a reader of reviews. The earlier listings: a reader of reviews
 * only, refused before any read; the earlier listings of the unit and mode, newest first, at most 20; the property's other
 * units' listings with an open, unhandled takedown, newest listing id first, from at most four chunks of 250, at most 20;
 * then one standings read, one takedowns read and one names read over what is shown. No user id is answered, and no
 * note or name reaches a log.
 */
@Service
public class ListingTakedownQueryService implements ListingTakedownQueryUseCase {

    /** E06S9-D12 (A-1, E06S1-D17's bound): the earlier listings and the other units' listings shown. */
    static final int LISTINGS_SHOWN = 20;
    /** E06S9-D12 (A-1): the takedowns shown per earlier listing. */
    static final int TAKEDOWNS_SHOWN = 10;
    /** E06S9-D12: a chunk of listings with an open takedown, the bound of property's placement read. */
    static final int CHUNK = UnitInventoryPort.MAX_UNITS;
    /** E06S9-D12: the chunks read at most; a full last chunk means more may exist. */
    static final int CHUNKS = 4;

    private static final Pattern ID = Pattern.compile("^[0-9A-Z]{26}$");

    private final ListingDomainRepository listings;
    private final AdvertisingRightPort rights;
    private final StaffDirectoryPort staff;
    private final UnitInventoryPort units;

    public ListingTakedownQueryService(ListingDomainRepository listings, AdvertisingRightPort rights,
                                       StaffDirectoryPort staff, UnitInventoryPort units) {
        this.listings = listings;
        this.rights = rights;
        this.staff = staff;
        this.units = units;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TakedownMarksView marks(String listingId, ListingViewer viewer) {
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
        List<TakedownMark> marks = listings.findOpenTakedownMarks(listingId);
        // listing-publish BR-7 (E06S9-D2): the reasons only for reviewers and managers; the assigned SALE sees the count
        boolean detailsShown = ListingAccessPolicy.mayReadReviews(authorities);
        if (!detailsShown || marks.isEmpty()) {
            return new TakedownMarksView(marks.size(), detailsShown, List.of());
        }
        Map<String, String> names = namesOf(marks.stream().map(TakedownMark::takenDownBy));
        return new TakedownMarksView(marks.size(), true, marks.stream()
                .map(mark -> new TakedownMarksView.Mark(mark.listingCode().value(), mark.reasonGroup(),
                        mark.note().text(), mark.takenDownAt(), names.get(mark.takenDownBy())))
                .toList());
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EarlierListingsView earlierListings(String listingId, ListingViewer viewer) {
        Instant now = AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
        // listing-publish BR-7 (E06S9-D2): reviewers and managers only, refused before any statement
        if (!ListingAccessPolicy.mayReadReviews(viewer.expandedAuthorities())) {
            throw new AccessDeniedException("The earlier listings are for reviewers and managers.");
        }
        if (listingId == null || !ID.matcher(listingId).matches()) {
            throw new ListingNotFoundException();
        }
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        // (a) the earlier listings of the unit and mode, newest first, one more than shown
        List<EarlierListing> earlier = listings.findEarlierListings(listingId, LISTINGS_SHOWN + 1);
        List<EarlierListing> earlierShown = earlier.stream().limit(LISTINGS_SHOWN).toList();
        // (b) the property's other units' listings with an open, unhandled takedown
        OtherUnits others = otherUnits(row);
        List<ListingRow> othersShown = others.rows().stream().limit(LISTINGS_SHOWN).toList();
        List<ListingRow> shown = Stream.concat(earlierShown.stream().map(EarlierListing::row), othersShown.stream())
                .toList();
        if (shown.isEmpty()) {
            return new EarlierListingsView(List.of(), false, List.of(), others.more());
        }
        Map<String, AgreementStandingFacts> standings = new HashMap<>();
        rights.standings(shown.stream().map(ListingRow::agreementId).distinct().toList(), now)
                .forEach(standing -> standings.putIfAbsent(standing.agreementId(), standing));
        Map<String, List<TakedownEntry>> takedowns = listings.findTakedowns(
                shown.stream().map(ListingRow::listingId).toList(), TAKEDOWNS_SHOWN + 1);
        Map<String, List<TakedownEntry>> earlierTakedowns = new HashMap<>();
        earlierShown.forEach(listing -> earlierTakedowns.put(listing.row().listingId(),
                takedowns.getOrDefault(listing.row().listingId(), List.of())));
        Map<String, List<TakedownEntry>> openTakedowns = new HashMap<>();
        othersShown.forEach(other -> openTakedowns.put(other.listingId(),
                takedowns.getOrDefault(other.listingId(), List.of()).stream()
                        .filter(entry -> !entry.reinstated() && !entry.markHandled())
                        .toList()));
        Map<String, String> names = namesOf(Stream.concat(
                earlierTakedowns.values().stream().flatMap(entries -> entries.stream().limit(TAKEDOWNS_SHOWN)),
                openTakedowns.values().stream().flatMap(List::stream))
                .map(entry -> entry.takedown().takenDownBy()));
        List<EarlierListingsView.Entry> earlierEntries = earlierShown.stream()
                .map(listing -> {
                    List<TakedownEntry> entries = earlierTakedowns.get(listing.row().listingId());
                    Optional<AgreementStandingFacts> standing = Optional.ofNullable(
                            standings.get(listing.row().agreementId()));
                    return new EarlierListingsView.Entry(listing.row().code().value(), null,
                            stateOf(listing.row(), standing), archiveOf(listing, standing),
                            entries.stream().limit(TAKEDOWNS_SHOWN).map(entry -> takedownOf(entry, names)).toList(),
                            entries.size() > TAKEDOWNS_SHOWN);
                })
                .toList();
        List<EarlierListingsView.Entry> otherEntries = othersShown.stream()
                .map(other -> new EarlierListingsView.Entry(other.code().value(),
                        others.unitCodes().get(other.unitId()),
                        stateOf(other, Optional.ofNullable(standings.get(other.agreementId()))), null,
                        openTakedowns.get(other.listingId()).stream().map(entry -> takedownOf(entry, names)).toList(),
                        false))
                .toList();
        return new EarlierListingsView(earlierEntries, earlier.size() > LISTINGS_SHOWN, otherEntries,
                others.rows().size() > LISTINGS_SHOWN || others.more());
    }

    /**
     * E06S9-D12 (b): property's placement of the listing's unit, then up to {@link #CHUNKS} chunks of the listings with an
     * open, unhandled takedown, newest id first, each chunk's units in one placement read; kept, in that order, those on
     * another unit of the same property, up to one more than shown. None when property does not know the listing's unit.
     */
    private OtherUnits otherUnits(ListingRow row) {
        Optional<UnitPlacementFacts> own = units.placements(List.of(row.unitId())).stream()
                .filter(placement -> row.unitId().equals(placement.unitId()))
                .findFirst();
        List<ListingRow> kept = new ArrayList<>();
        Map<String, String> unitCodes = new HashMap<>();
        if (own.isEmpty()) {
            return new OtherUnits(kept, unitCodes, false);
        }
        String propertyId = own.get().propertyId();
        String before = null;
        for (int chunk = 1; chunk <= CHUNKS; chunk++) {
            List<ListingRow> rows = listings.findOpenTakedownListings(before, CHUNK);
            List<String> otherUnitIds = rows.stream().map(ListingRow::unitId)
                    .filter(unitId -> !unitId.equals(row.unitId())).distinct().toList();
            Map<String, UnitPlacementFacts> placements = new HashMap<>();
            if (!otherUnitIds.isEmpty()) {
                units.placements(otherUnitIds).forEach(placement -> placements.put(placement.unitId(), placement));
            }
            for (ListingRow candidate : rows) {
                UnitPlacementFacts placement = placements.get(candidate.unitId());
                if (placement != null && propertyId.equals(placement.propertyId())) {
                    kept.add(candidate);
                    unitCodes.put(candidate.unitId(), placement.unitCodeOrNull());
                    if (kept.size() > LISTINGS_SHOWN) {
                        return new OtherUnits(kept, unitCodes, true);
                    }
                }
            }
            if (rows.size() < CHUNK) {
                return new OtherUnits(kept, unitCodes, false);
            }
            before = rows.getLast().listingId();
        }
        // E06S9-D12: the fourth chunk was full, so more such listings may exist
        return new OtherUnits(kept, unitCodes, true);
    }

    /** listing-publish E06-S1 spec E06S1-D5: an ended agreement, or a standing E05 no longer returns, reads as archived. */
    private static ListingState stateOf(ListingRow row, Optional<AgreementStandingFacts> standing) {
        return row.storedState().effective(standing.map(AgreementStandingFacts::ended).orElse(true));
    }

    /**
     * E06S9-D12, by the archive read's answers: a stored record gives its group and time; a stored archive without one,
     * or a standing E05 no longer returns, gives neither; E05's ended agreement gives the system's group without a time;
     * an unarchived listing none.
     */
    private static EarlierListingsView.Archive archiveOf(EarlierListing listing,
                                                        Optional<AgreementStandingFacts> standing) {
        ArchiveRecord record = listing.archiveOrNull();
        if (listing.row().storedState() == ListingState.ARCHIVED) {
            return record == null ? new EarlierListingsView.Archive(null, null)
                    : new EarlierListingsView.Archive(record.reasonGroup(), record.archivedAt());
        }
        if (standing.isEmpty()) {
            return new EarlierListingsView.Archive(null, null);
        }
        return standing.get().ended() ? new EarlierListingsView.Archive(ArchiveReasonGroup.AGREEMENT_ENDED, null) : null;
    }

    private static EarlierListingsView.Takedown takedownOf(TakedownEntry entry, Map<String, String> names) {
        TakedownRecord takedown = entry.takedown();
        return new EarlierListingsView.Takedown(takedown.reasonGroup(), takedown.note().text(), takedown.takenDownAt(),
                names.get(takedown.takenDownBy()), entry.reinstated(), entry.markHandled());
    }

    /** E06S9-D13: one directory read over the distinct actors shown; none for no actor. */
    private Map<String, String> namesOf(Stream<String> actors) {
        List<String> distinct = List.copyOf(actors.collect(Collectors.toCollection(LinkedHashSet::new)));
        return distinct.isEmpty() ? Map.of() : new HashMap<>(staff.displayNames(distinct));
    }

    /** The other units' listings kept, the unit codes of their units, and whether more may exist. */
    private record OtherUnits(List<ListingRow> rows, Map<String, String> unitCodes, boolean more) {
    }
}
