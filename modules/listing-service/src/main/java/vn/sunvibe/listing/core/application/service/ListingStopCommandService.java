package vn.sunvibe.listing.core.application.service;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.application.command.ListingArchiveCommand;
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
import vn.sunvibe.listing.core.domain.model.listing.ArchiveReasonGroup;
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
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Use Case Implementation - the stop commands (listing-publish US-8 AC-1 to AC-5, BR-12; E06-S8 spec E06S8-D2, D5, D6,
 * D8, D9, D12). One {@link CommandTransaction} each (READ COMMITTED) with one {@code now}. The steps, in this order, the
 * first failing one answering (the body and the role were checked at the edge): (3) the id's form; (4) the open stop
 * records, read first so that a row and a working set on the caller's version prove they belong to it; (5) the row and
 * E05's standing of its agreement, the caller in the command's scope (a standing E05 no longer returns reads as ended
 * with no assignee); (6) not archived, stored or effective; (7) the data version against the row; (8) the working set,
 * its version compared again; (9) the records' invariant over the compared state; (10) the transition; (11)
 * reinstatement only: the independence; (12) resume, and a reinstatement to Unpublished or Published: the listing row
 * locked and its version compared again, then E05's share lock, then the try of the waiting Approved revision; (13) the
 * one guarded write, then the listing's event. Pause, urgent unpublish and a reinstatement to Paused take no lock and
 * read no E05 answer. No log line holds a note, a reason or a fact of E05. The archive (listing-publish E06-S9 spec
 * E06S9-D6) is a fifth command of the same steps, in its own scope and working set, without a lock; the reinstatement
 * checks the reviewer role first, step (2), before any statement (E06S9-D15).
 */
@Service
public class ListingStopCommandService implements ListingStopCommandUseCase {

    private static final Pattern ID = Pattern.compile("^[0-9A-Z]{26}$");

    private final ListingDomainRepository listings;
    private final AdvertisingRightPort rights;
    private final DisplayConditionsAssembler assembler;
    private final EventOutboxPort events;
    private final IdGenerator<String> ids;
    private final CommandTransaction transaction;
    private final LockWaitPort lockWaits;

    public ListingStopCommandService(ListingDomainRepository listings, AdvertisingRightPort rights,
                                     DisplayConditionsAssembler assembler, EventOutboxPort events,
                                     IdGenerator<String> ids, CommandTransaction transaction,
                                     LockWaitPort lockWaits) {
        this.listings = listings;
        this.rights = rights;
        this.assembler = assembler;
        this.events = events;
        this.ids = ids;
        this.transaction = transaction;
        this.lockWaits = lockWaits;
    }

    @Override
    public ListingStateChangeResult pause(ListingPauseCommand command, ListingViewer viewer) {
        return transaction.run("listing pause", () -> pauseInTransaction(command, viewer));
    }

    private ListingStateChangeResult pauseInTransaction(ListingPauseCommand command, ListingViewer viewer) {
        Instant now = now();
        PauseReasonGroup group = PauseReasonGroup.valueOf(command.reasonGroup());
        StopNote note = StopNote.of(command.note());
        Loaded loaded = load(command.listingId(), command.dataVersion(), viewer, Scope.PAUSE, now);
        // step (10), listing-publish US-8 AC-1: a Published listing only
        loaded.listing().pause(group, note, ids.generateId(), ids.generateId(), viewer.userId(), now);
        return written(loaded.listing(), command.dataVersion(), null);
    }

    @Override
    public ListingStateChangeResult resume(ListingResumeCommand command, ListingViewer viewer) {
        return transaction.run("listing resumption", () -> resumeInTransaction(command, viewer));
    }

    private ListingStateChangeResult resumeInTransaction(ListingResumeCommand command, ListingViewer viewer) {
        Instant now = now();
        Loaded loaded = load(command.listingId(), command.dataVersion(), viewer, Scope.PAUSE, now);
        // step (10), listing-publish US-8 AC-2: a Paused listing only, no reason, no review
        loaded.listing().resume(loaded.stops().pauseOrNull(), ids.generateId(), viewer.userId(), now);
        // step (12), E06S8-D6: the resume writes the live row, so it takes the locks and tries the waiting revision
        Integer wentLive = tryWaitingRevision(loaded, command.dataVersion(), PutLiveMoment.RESUME, now);
        return written(loaded.listing(), command.dataVersion(), wentLive);
    }

    @Override
    public ListingStateChangeResult takeDown(ListingTakedownCommand command, ListingViewer viewer) {
        return transaction.run("listing takedown", () -> takeDownInTransaction(command, viewer));
    }

    /** Urgent, and it needs the listing's row alone: it waits behind others for as long as a command may last (SV-472). */
    private ListingStateChangeResult takeDownInTransaction(ListingTakedownCommand command, ListingViewer viewer) {
        lockWaits.waitToTheBound();
        Instant now = now();
        TakedownReasonGroup group = TakedownReasonGroup.valueOf(command.reasonGroup());
        StopNote note = StopNote.of(command.note());
        Loaded loaded = load(command.listingId(), command.dataVersion(), viewer, Scope.TAKEDOWN, now);
        // step (10), listing-publish US-8 AC-3: from Unpublished, Published or Paused; an open pause stays open
        loaded.listing().takeDown(group, note, ids.generateId(), ids.generateId(), viewer.userId(), now);
        return written(loaded.listing(), command.dataVersion(), null);
    }

    @Override
    public ListingStateChangeResult reinstate(ListingReinstateCommand command, ListingViewer viewer) {
        return transaction.run("listing reinstatement", () -> reinstateInTransaction(command, viewer));
    }

    private ListingStateChangeResult reinstateInTransaction(ListingReinstateCommand command, ListingViewer viewer) {
        // step (2), listing-publish E06-S9 spec E06S9-D15: the reviewer role, before any statement; the chain answers 403
        if (!ListingAccessPolicy.holdsReviewerRole(viewer.expandedAuthorities())) {
            throw new AccessDeniedException("A reinstatement is for a listing reviewer.");
        }
        Instant now = now();
        StopNote note = StopNote.of(command.note());
        Loaded loaded = load(command.listingId(), command.dataVersion(), viewer, Scope.REINSTATEMENT, now);
        // step (10), listing-publish US-8 AC-4: an Urgently unpublished listing back to the state it left; the
        // transition is made before the independence (plan E06S8-P10), and a refusal below throws before the write
        loaded.listing().reinstate(loaded.stops().takedownOrNull(), note, ids.generateId(), viewer.userId(), now);
        // step (11), listing-publish BR-12, E-14 (E06S8-D12): neither an author of the Live revision nor the assigned
        // Sale, whatever roles; step (2) refused a caller without the reviewer role already
        List<ReviewIneligibility> reasons = ListingReviewPolicy.reinstatementIneligibility(viewer.expandedAuthorities(),
                viewer.userId(), loaded.assigneeOrNull(), liveAuthors(loaded.listing()));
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

    /**
     * listing-publish US-9 AC-2 (E06-S9 spec E06S9-D2 to D7): steps (3) to (9) in the archive's scope and working set, then
     * the archive from any unarchived state, no lock, the one guarded write and the listing's event. An archive sent on a
     * version another command moved is refused as stale and sent again (E06S9-D7).
     */
    @Override
    public ListingStateChangeResult archive(ListingArchiveCommand command, ListingViewer viewer) {
        return transaction.run("listing archive", () -> archiveInTransaction(command, viewer));
    }

    private ListingStateChangeResult archiveInTransaction(ListingArchiveCommand command, ListingViewer viewer) {
        Instant now = now();
        ArchiveReasonGroup group = ArchiveReasonGroup.valueOf(command.reasonGroup());
        StopNote noteOrNull = StopNote.ofOrNull(command.noteOrNull());
        Loaded loaded = load(command.listingId(), command.dataVersion(), viewer, Scope.ARCHIVE, now);
        // step (10), E06S9-D5: from Unpublished, Published, Paused or Urgently unpublished; the open records stay
        loaded.listing().archive(group, noteOrNull, viewer.userId(), ids::generateId, now);
        return written(loaded.listing(), command.dataVersion(), null);
    }

    /** Steps (3) to (9): the reads in their order and the checks between them. */
    private Loaded load(String listingId, long dataVersion, ListingViewer viewer, Scope scope, Instant now) {
        // step (3), listing BR-5: a malformed id answers the one "not found" before any statement
        if (listingId == null || !ID.matcher(listingId).matches()) {
            throw new ListingNotFoundException();
        }
        // step (4), E06S8-D5: the open records first; nothing is answered from them yet
        OpenStops stops = listings.findOpenStops(listingId);
        // step (5), listing BR-5, BR-16 (E06S8-D2): an unknown listing or a caller outside the command's scope answers
        // the one "not found"; a standing E05 no longer returns reads as ended with no assignee
        ListingRow row = listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
        Optional<AgreementStandingFacts> standing = rights.standings(List.of(row.agreementId()), now).stream()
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
        // step (8): the command's working set (the Approved and the Live revisions; an archive's adds the open one), read
        // on that version too
        Listing listing = scope.workingSet(listings, listingId).orElseThrow(ListingNotFoundException::new);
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
        REINSTATEMENT,
        /** listing-publish E06-S9 spec E06S9-D2: the rule of a pause. */
        ARCHIVE;

        boolean allows(ListingViewer viewer, String assigneeOrNull) {
            return switch (this) {
                case PAUSE -> ListingAccessPolicy.mayPause(viewer.expandedAuthorities(), viewer.userId(), assigneeOrNull);
                case TAKEDOWN -> ListingAccessPolicy.mayTakeDown(viewer.expandedAuthorities(), viewer.userId(),
                        assigneeOrNull);
                case REINSTATEMENT -> ListingAccessPolicy.mayReadListing(viewer.expandedAuthorities(), viewer.userId(),
                        assigneeOrNull);
                case ARCHIVE -> ListingAccessPolicy.mayArchive(viewer.expandedAuthorities(), viewer.userId(),
                        assigneeOrNull);
            };
        }

        /**
         * Step (8)'s read (plan E06S9-P6): an archive's working set holds the open revision too, since an archive cancels
         * it (E06S9-D5); the other commands read the Approved and the Live revisions as before.
         */
        Optional<Listing> workingSet(ListingDomainRepository listings, String listingId) {
            return this == ARCHIVE ? listings.findForArchive(listingId) : listings.findForPutLive(listingId, null);
        }
    }

    /** What steps (4) to (9) read: the row, the open records, the working set and the assignee E05 names now. */
    private record Loaded(ListingRow row, OpenStops stops, Listing listing, String assigneeOrNull) {
    }
}
