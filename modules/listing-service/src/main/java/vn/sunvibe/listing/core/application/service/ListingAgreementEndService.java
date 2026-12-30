package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.EndedListingsPage;
import vn.sunvibe.listing.core.application.usecase.ListingAgreementEndUseCase;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.policy.listing.StopRecordsPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.outbox.EventOutboxPort;
import vn.sunvibe.shared.outbox.ListingChangedEvent;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Use Case Implementation - the system archive (listing-publish US-9 AC-1; E06-S9 spec E06S9-D8; plan E06S9-P6). Each
 * method is {@code @Transactional} REQUIRED: called by E05's consumer it joins the consumer's transaction, called by the
 * listing job each call runs in its own. An archive takes the listing row's lock first, so no listing command commits in
 * between and the reads after it are the latest committed state; it stores {@code AGREEMENT_ENDED} only when E05 answers
 * the listing's own agreement ended (a standing E05 no longer returns stores nothing, while every read keeps treating it
 * as archived), never twice, and appends the listing's one event. No log line names a listing.
 */
@Service
public class ListingAgreementEndService implements ListingAgreementEndUseCase {

    private final ListingDomainRepository listings;
    private final AdvertisingRightPort rights;
    private final EventOutboxPort events;
    private final IdGenerator<String> ids;

    public ListingAgreementEndService(ListingDomainRepository listings, AdvertisingRightPort rights,
                                      EventOutboxPort events, IdGenerator<String> ids) {
        this.listings = listings;
        this.rights = rights;
        this.events = events;
        this.ids = ids;
    }

    /** One unit read, one standings read (none for no listing), then each ended listing's archive in id order. */
    @Override
    @Transactional
    public int archiveEndedOfUnit(String unitId, Instant now) {
        List<ListingRow> rows = listings.findUnarchivedOfUnit(unitId);
        if (rows.isEmpty()) {
            return 0;
        }
        Map<String, AgreementStandingFacts> standings = standingsOf(rows, now);
        int archived = 0;
        Function<String, Optional<AgreementStandingFacts>> standingOf = agreementId -> Optional.ofNullable(
                standings.get(agreementId));
        for (ListingRow row : rows) {
            if (ended(standingOf.apply(row.agreementId())) && archive(row.listingId(), now, standingOf)) {
                archived++;
            }
        }
        return archived;
    }

    /** E06S9-D9: one page read on the unarchived index and one standings read, none for an empty page. */
    @Override
    @Transactional(readOnly = true)
    public EndedListingsPage endedAfter(String afterIdOrNull, int limit, Instant now) {
        if (limit < 1 || limit > AdvertisingRightPort.MAX_PAIRS) {
            throw new IllegalArgumentException("a page holds 1 to " + AdvertisingRightPort.MAX_PAIRS + " listings");
        }
        List<ListingRow> rows = listings.findUnarchivedAfter(afterIdOrNull, limit);
        if (rows.isEmpty()) {
            return new EndedListingsPage(List.of(), null, false);
        }
        Map<String, AgreementStandingFacts> standings = standingsOf(rows, now);
        List<String> endedIds = rows.stream()
                .filter(row -> ended(Optional.ofNullable(standings.get(row.agreementId()))))
                .map(ListingRow::listingId)
                .toList();
        return new EndedListingsPage(endedIds, rows.getLast().listingId(), rows.size() == limit);
    }

    @Override
    @Transactional
    public boolean archiveIfEnded(String listingId, Instant now) {
        return archive(listingId, now, agreementId -> rights.standings(List.of(agreementId), now).stream()
                .filter(standing -> agreementId.equals(standing.agreementId()))
                .findFirst());
    }

    /**
     * The steps (1) to (8) of E06S9-D8: (1) the row lock, nothing for an unknown listing; (2) the row on the locked
     * version; (3) E05's standing of its agreement, nothing unless ended; (4) nothing for a stored archive; (5) the open
     * records and the archive's working set on the locked version; (6) the records' invariant; (7) the archive without an
     * actor; (8) the one guarded write and the listing's event.
     */
    private boolean archive(String listingId, Instant now,
                            Function<String, Optional<AgreementStandingFacts>> standingOf) {
        Optional<Long> locked = listings.lockRow(listingId);
        if (locked.isEmpty()) {
            return false;
        }
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingChangedException::new);
        if (row.rowVersion() != locked.get()) {
            throw new ListingChangedException();
        }
        if (!ended(standingOf.apply(row.agreementId()))) {
            return false;
        }
        if (row.storedState() == ListingState.ARCHIVED) {
            return false;
        }
        OpenStops stops = listings.findOpenStops(listingId);
        Listing listing = listings.findForArchive(listingId).orElseThrow(ListingChangedException::new);
        if (listing.rowVersion() != locked.get()) {
            throw new ListingChangedException();
        }
        // E06S8-D4: records and a row read under the lock belong together; otherwise a defect
        if (!StopRecordsPolicy.consistent(stops, listing.state())) {
            throw new IllegalStateException("the open stop records do not match the listing's stored state");
        }
        listing.archive(ArchiveReasonGroup.AGREEMENT_ENDED, null, null, ids::generateId, now);
        listings.update(listing);
        // ADR-014 decision 3: the listing's event in the transaction of the write
        events.append(ListingChangedEvent.now(listingId));
        return true;
    }

    /**
     * listing-publish US-9 AC-1 (E06S9-D8 step (3)): the fact E05 answers. No standing is not ended here: the system
     * reason states a fact E05 must have answered, while every read keeps treating such a listing as archived.
     */
    private static boolean ended(Optional<AgreementStandingFacts> standing) {
        return standing.map(AgreementStandingFacts::ended).orElse(false);
    }

    /** E05's standings of the rows' agreements in one read, by agreement id. */
    private Map<String, AgreementStandingFacts> standingsOf(List<ListingRow> rows, Instant now) {
        Map<String, AgreementStandingFacts> standings = new HashMap<>();
        rights.standings(rows.stream().map(ListingRow::agreementId).distinct().toList(), now)
                .forEach(standing -> standings.putIfAbsent(standing.agreementId(), standing));
        return standings;
    }
}
