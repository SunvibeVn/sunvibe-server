package vn.sunvibe.listing.core.application.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.listing.core.application.command.ListingPauseCommand;
import vn.sunvibe.listing.core.application.command.ListingReinstateCommand;
import vn.sunvibe.listing.core.application.command.ListingResumeCommand;
import vn.sunvibe.listing.core.application.command.ListingTakedownCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.exception.ReviewerNotIndependentException;
import vn.sunvibe.listing.core.application.query.ListingStateChangeResult;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingStopCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PauseReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.PutLiveMoment;
import vn.sunvibe.listing.core.domain.model.listing.ReviewIneligibility;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownReasonGroup;
import vn.sunvibe.listing.core.domain.policy.listing.ListingAccessPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.ListingReviewPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.StopRecordsPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.OpenStops;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.outbox.EventOutboxPort;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Use Case Implementation - the stop commands (listing-publish US-8 AC-1 to AC-5, BR-12; E06-S8 spec E06S8-D2, D5, D6,
 * D8, D9, D12). One read-write transaction each (READ COMMITTED) with one {@code now}. The steps, in this order, the
 * first failing one answering (the body and the role were checked at the edge): (3) the id's form; (4) the open stop
 * records, read first so that a row and a working set on the caller's version prove they belong to it; (5) the row and
 * E05's standing of its agreement, the caller in the command's scope (a standing E05 no longer returns reads as ended
 * with no assignee); (6) not archived, stored or effective; (7) the data version against the row; (8) the working set,
 * its version compared again; (9) the records' invariant over the compared state; (10) the transition; (11)
 * reinstatement only: the independence; (12) resume, and a reinstatement to Unpublished or Published: the listing row
 * locked and its version compared again, then E05's share lock, then the try of the waiting Approved revision; (13) the
 * one guarded write, then the listing's event. Pause, urgent unpublish and a reinstatement to Paused take no lock and
 * read no E05 answer. No log line holds a note, a reason or a fact of E05.
 */
@Service
@Transactional
public class ListingStopCommandService implements ListingStopCommandUseCase {

    private static final Pattern ID = Pattern.compile("^[0-9A-Z]{26}$");

    private final ListingDomainRepository listings;
    private final AdvertisingRightPort rights;
    private final DisplayConditionsAssembler assembler;
    private final EventOutboxPort events;
    private final IdGenerator<String> ids;

    public ListingStopCommandService(ListingDomainRepository listings, AdvertisingRightPort rights,
                                     DisplayConditionsAssembler assembler, EventOutboxPort events,
                                     IdGenerator<String> ids) {
        this.listings = listings;
        this.rights = rights;
        this.assembler = assembler;
        this.events = events;
        this.ids = ids;
    }

    @Override
    public ListingStateChangeResult pause(ListingPauseCommand command, ListingViewer viewer) {
        Instant now = now();
        PauseReasonGroup group = PauseReasonGroup.valueOf(command.reasonGroup());
        StopNote note = StopNote.of(command.note());
        Loaded loaded = load(command.listingId(), command.dataVersion(), viewer, Scope.PAUSE);
        // step (10), listing-publish US-8 AC-1: a Published listing only
        loaded.listing().pause(group, note, ids.generateId(), ids.generateId(), viewer.userId(), now);
        return written(loaded.listing(), command.dataVersion(), null);
    }

    @Override
    public ListingStateChangeResult resume(ListingResumeCommand command, ListingViewer viewer) {
        Instant now = now();
        Loaded loaded = load(command.listingId(), command.dataVersion(), viewer, Scope.PAUSE);
        // step (10), listing-publish US-8 AC-2: a Paused listing only, no reason, no review
        loaded.listing().resume(loaded.stops().pauseOrNull(), ids.generateId(), viewer.userId(), now);
        // step (12), E06S8-D6: the resume writes the live row, so it takes the locks and tries the waiting revision
        Integer wentLive = tryWaitingRevision(loaded, command.dataVersion(), PutLiveMoment.RESUME, now);
        return written(loaded.listing(), command.dataVersion(), wentLive);
    }

    @Override
    public ListingStateChangeResult takeDown(ListingTakedownCommand command, ListingViewer viewer) {
        Instant now = now();
        TakedownReasonGroup group = TakedownReasonGroup.valueOf(command.reasonGroup());
        StopNote note = StopNote.of(command.note());
        Loaded loaded = load(command.listingId(), command.dataVersion(), viewer, Scope.TAKEDOWN);
        // step (10), listing-publish US-8 AC-3: from Unpublished, Published or Paused; an open pause stays open
        loaded.listing().takeDown(group, note, ids.generateId(), ids.generateId(), viewer.userId(), now);
        return written(loaded.listing(), command.dataVersion(), null);
    }

    @Override
    public ListingStateChangeResult reinstate(ListingReinstateCommand command, ListingViewer viewer) {
        Instant now = now();
        StopNote note = StopNote.of(command.note());
        Loaded loaded = load(command.listingId(), command.dataVersion(), viewer, Scope.REINSTATEMENT);
        // step (10), listing-publish US-8 AC-4: an Urgently unpublished listing back to the state it left; the
        // transition is made before the independence (plan E06S8-P10), and a refusal below throws before the write
        loaded.listing().reinstate(loaded.stops().takedownOrNull(), note, ids.generateId(), viewer.userId(), now);
        // step (11), listing-publish BR-12, E-14 (E06S8-D12): neither an author of the Live revision nor the assigned
        // Sale, whatever roles; the role gate at the edge answered NOT_A_REVIEWER already
        List<ReviewIneligibility> reasons = ListingReviewPolicy.reinstatementIneligibility(viewer.expandedAuthorities(),
                viewer.userId(), loaded.assigneeOrNull(), liveAuthors(loaded.listing())).stream()
                .filter(reason -> reason != ReviewIneligibility.NOT_A_REVIEWER)
                .toList();
        if (!reasons.isEmpty()) {
            throw new ReviewerNotIndependentException(reasons);
        }
        // step (12), E06S8-D6: a return to Unpublished or Published may write a live row; a return to Paused tries nothing
        ListingState back = loaded.listing().state();
        Integer wentLive = back == ListingState.UNPUBLISHED || back == ListingState.PUBLISHED
                ? tryWaitingRevision(loaded, command.dataVersion(), PutLiveMoment.REINSTATEMENT, now)
                : null;
        return written(loaded.listing(), command.dataVersion(), wentLive);
    }

    /** Steps (3) to (9): the reads in their order and the checks between them. */
    private Loaded load(String listingId, long dataVersion, ListingViewer viewer, Scope scope) {
        // step (3), listing BR-5: a malformed id answers the one "not found" before any statement
        if (listingId == null || !ID.matcher(listingId).matches()) {
            throw new ListingNotFoundException();
        }
        // step (4), E06S8-D5: the open records first; nothing is answered from them yet
        OpenStops stops = listings.findOpenStops(listingId);
        // step (5), listing BR-5, BR-16 (E06S8-D2): an unknown listing or a caller outside the command's scope answers
        // the one "not found"; a standing E05 no longer returns reads as ended with no assignee
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        Optional<AgreementStandingFacts> standing = rights.standings(List.of(row.agreementId())).stream()
                .filter(found -> row.agreementId().equals(found.agreementId()))
                .findFirst();
        boolean ended = standing.map(AgreementStandingFacts::ended).orElse(true);
        String assigneeOrNull = standing.map(AgreementStandingFacts::basisLeadAssigneeIdOrNull).orElse(null);
        if (!scope.allows(viewer, assigneeOrNull)) {
            throw new ListingNotFoundException();
        }
        // step (6), listing-publish US-9 AC-3: an archived listing takes no command, its archive stored or effective
        if (row.storedState().effective(ended) == ListingState.ARCHIVED) {
            throw ListingRefusedException.archived();
        }
        // step (7), listing BR-3, listing-publish US-8 AC-5: a command acts on the version its caller read
        if (row.rowVersion() != dataVersion) {
            throw new ListingChangedException();
        }
        // step (8): the Approved and the Live revisions, read on that version too
        Listing listing = listings.findForPutLive(listingId, null).orElseThrow(ListingNotFoundException::new);
        if (listing.rowVersion() != dataVersion) {
            throw new ListingChangedException();
        }
        // step (9), E06S8-D4: records and a row read on the caller's version belong together; otherwise a defect
        if (!StopRecordsPolicy.consistent(stops, listing.state())) {
            throw new IllegalStateException("the open stop records do not match the listing's stored state");
        }
        return new Loaded(row, stops, listing, assigneeOrNull);
    }

    /**
     * Step (12), listing-publish US-5 AC-3, E06S8-D6: the listing row locked and its version compared again, then E05's
     * answer under its share lock (lock order: the listing row, then the agreement row), then, when an Approved revision
     * waits, its try without actor. A refused try is no error; the revision stays Approved.
     *
     * @return the number of the revision that went live, or null
     */
    private Integer tryWaitingRevision(Loaded loaded, long dataVersion, PutLiveMoment moment, Instant now) {
        String listingId = loaded.listing().id();
        long locked = listings.lockRow(listingId).orElseThrow(ListingChangedException::new);
        if (locked != dataVersion) {
            throw new ListingChangedException();
        }
        DisplayConditions conditions = assembler.underShareLock(loaded.row(), loaded.listing().state(), now);
        Optional<ListingRevision> approved = loaded.listing().revisions().stream()
                .filter(revision -> revision.status() == RevisionStatus.APPROVED)
                .findFirst();
        if (approved.isEmpty()) {
            return null;
        }
        int approvedNo = approved.get().revisionNo();
        List<DisplayReason> reasons = loaded.listing().tryPutLive(approvedNo, conditions, moment, null, now,
                ids.generateId(), ids.generateId());
        return reasons.isEmpty() ? approvedNo : null;
    }

    /** E06S4-D3: the authors of the Live revision through its copy chain; none when no revision is live. */
    private Set<String> liveAuthors(Listing listing) {
        return listing.revisions().stream()
                .filter(revision -> revision.status() == RevisionStatus.LIVE)
                .findFirst()
                .map(live -> listings.findAuthors(Set.of(live.id())).getOrDefault(live.id(), Set.of()))
                .orElse(Set.of());
    }

    /**
     * Step (13): the one guarded write, then the listing's one event in its transaction (E06S8-D9, ADR-014 decision 3);
     * a try that put a revision live adds no second event.
     */
    private ListingStateChangeResult written(Listing listing, long dataVersion, Integer wentLiveOrNull) {
        listings.update(listing);
        events.append(ListingChangedEvent.now(listing.id()));
        return new ListingStateChangeResult(listing.id(), listing.state(), dataVersion + 1, wentLiveOrNull);
    }

    private static Instant now() {
        return AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
    }

    /** The scope of each command (listing BR-16; E06S8-D2), over the assignee E05 names now. */
    private enum Scope {
        /** A manager or the assigned SALE or SALE_LEADER. */
        PAUSE,
        /** As a pause, or a listing reviewer. */
        TAKEDOWN,
        /** Every listing for the roles the edge admits (LISTING_REVIEWER, ADMIN); the independence comes later. */
        REINSTATEMENT;

        boolean allows(ListingViewer viewer, String assigneeOrNull) {
            return switch (this) {
                case PAUSE -> ListingAccessPolicy.mayPause(viewer.expandedAuthorities(), viewer.userId(), assigneeOrNull);
                case TAKEDOWN -> ListingAccessPolicy.mayTakeDown(viewer.expandedAuthorities(), viewer.userId(),
                        assigneeOrNull);
                case REINSTATEMENT -> ListingAccessPolicy.mayReadListing(viewer.expandedAuthorities(), viewer.userId(),
                        assigneeOrNull);
            };
        }
    }

    /** What steps (4) to (9) read: the row, the open records, the working set and the assignee E05 names now. */
    private record Loaded(ListingRow row, OpenStops stops, Listing listing, String assigneeOrNull) {
    }
}
