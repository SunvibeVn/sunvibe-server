package vn.sunvibe.listing.core.application.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import vn.sunvibe.listing.core.application.command.RevisionDecisionCommand;
import vn.sunvibe.listing.core.application.command.UnitLocationOpenCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingPhotoRefusedException;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.exception.ReviewerNotIndependentException;
import vn.sunvibe.listing.core.application.query.RevisionCommandResult;
import vn.sunvibe.listing.core.application.query.UnitLocationResult;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAddressFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.application.usecase.ListingReviewCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.RevisionStateException;
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingAccessLog;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PutLiveMoment;
import vn.sunvibe.listing.core.domain.model.listing.ReviewIneligibility;
import vn.sunvibe.listing.core.domain.model.listing.ReviewNote;
import vn.sunvibe.listing.core.domain.model.listing.ReviewOutcome;
import vn.sunvibe.listing.core.domain.model.listing.RevisionDecision;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.TakedownMark;
import vn.sunvibe.listing.core.domain.model.listing.TermsMatch;
import vn.sunvibe.listing.core.domain.model.listing.TermsSource;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.policy.listing.ListingReviewPolicy;
import vn.sunvibe.listing.core.domain.policy.listing.RevisionTermsMatchPolicy;
import vn.sunvibe.listing.core.domain.policy.photo.RevisionPhotoPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingAccessLogDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.outbox.EventOutboxPort;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Use Case Implementation - the review's commands (listing-publish US-4 AC-2 to AC-5, BR-4, BR-6, BR-7; E06-S4 spec
 * sections 3.3, 3.4, E06S4-D3 to D9, D12; plan E06S4-P1, P3, P6, P8). One {@link CommandTransaction} each, with one
 * {@code now}. The decision checks, in this order (E06S4-D5; the body and the role were checked at the edge): the
 * listing; then, behind its row lock (E06-S13 spec 5.7), archived, stored or because its agreement ended (a standing E05
 * no longer returns reads as ended); the data version; the revision; its status; the reviewer's independence from its
 * authors and from the assigned Sale read from E05 now; for an approval only, the terms check against E05's versions read
 * without a lock, then the open takedown marks against the handling reason (listing-publish E06-S9 spec E06S9-D11); for a
 * return that names photos only, that each is a photo of the revision (E06-S13 spec 4.6). The first failing check
 * answers; an approval with marks writes one handling per mark with the decision, and a return keeps the photos it names
 * and marks each "not used again" (listing-publish BR-5). The location runs the same checks without a data version or a
 * lock, then property's address and one access log row. An approval then tries the put live (E06S6-D7): E05's share lock
 * and terms, property's availability, and, when the revision goes live, the listing's state and the listing event.
 * Nothing else: no row of another module, and no log line holds a note, a reason, the terms, a display fact or the
 * location.
 */
@Service
public class ListingReviewCommandService implements ListingReviewCommandUseCase {

    private static final Pattern ID = Pattern.compile("^[0-9A-Z]{26}$");

    private final ListingDomainRepository listings;
    private final ListingPhotoDomainRepository photos;
    private final ListingAccessLogDomainRepository accessLogs;
    private final AdvertisingRightPort rights;
    private final UnitInventoryPort units;
    private final IdGenerator<String> ids;
    private final IdGenerator<Long> logIds;
    private final DisplayConditionsAssembler assembler;
    private final EventOutboxPort events;
    private final CommandTransaction transaction;

    /** The access log's id is a Snowflake the application draws (ADR-006, E06S4-D18). */
    public ListingReviewCommandService(ListingDomainRepository listings, ListingPhotoDomainRepository photos,
                                       ListingAccessLogDomainRepository accessLogs, AdvertisingRightPort rights,
                                       UnitInventoryPort units, IdGenerator<String> ids,
                                       @Qualifier("Snowflake") IdGenerator<Long> logIds,
                                       DisplayConditionsAssembler assembler, EventOutboxPort events,
                                       CommandTransaction transaction) {
        this.listings = listings;
        this.photos = photos;
        this.accessLogs = accessLogs;
        this.rights = rights;
        this.units = units;
        this.ids = ids;
        this.logIds = logIds;
        this.assembler = assembler;
        this.events = events;
        this.transaction = transaction;
    }

    /**
     * listing-publish US-4 AC-3 to AC-5 (E06S4-D5 to D9, plan E06S4-P1): the listing's row lock, then the steps (3) to (9)
     * of E06S4-D5 behind it, the row read again when it moved while the decision waited (E06-S13 spec 5.7). The data
     * version is compared again with the loaded working set, so nothing is decided on a newer version than the one the
     * reviewer read; then the aggregate's decision, an approval's try to put the revision live (E06-S6 spec E06S6-D7), the
     * one guarded write and, when it went live, the listing's event.
     */
    @Override
    public RevisionCommandResult decide(RevisionDecisionCommand command, ListingViewer viewer) {
        return transaction.run("listing review decision", () -> decideInTransaction(command, viewer));
    }

    private RevisionCommandResult decideInTransaction(RevisionDecisionCommand command, ListingViewer viewer) {
        Instant now = now();
        ListingRow read = rowOf(command.listingId());
        // E06-S13 spec 5.7: the row lock before the standing. The lead's assignee is a managed entity of acquisition, so a
        // read before the wait would be answered again after it, and the reviewer who got the lead meanwhile would decide
        Optional<Long> locked = listings.lockRow(read.listingId());
        ListingRow row = locked.isEmpty() || locked.get() == read.rowVersion() ? read
                : listings.findRow(read.listingId()).orElseThrow(ListingChangedException::new);
        Optional<AgreementStandingFacts> standing = standingOf(row.agreementId(), now);
        requireNotArchived(row, standing);
        // listing BR-3: a command acts on the version its caller read; a row that is gone has none
        if (locked.isEmpty() || locked.get() != command.dataVersion()) {
            throw new ListingChangedException();
        }
        int revisionNo = revisionNoOf(command.revisionNoOrNull());
        Listing listing = listings.findForReview(row.listingId(), revisionNo)
                .orElseThrow(ListingNotFoundException::new);
        ListingRevision target = listing.revision(revisionNo).orElseThrow(ListingNotFoundException::new);
        if (listing.rowVersion() != command.dataVersion()) {
            throw new ListingChangedException();
        }
        requirePending(target);
        requireIndependent(viewer, target, standing);
        requirePhotosOf(target, row.listingId(), command.notAcceptedPhotoIds(), now);
        // listing-publish BR-4, US-4 AC-5: an approval only of terms equal to a version of the agreement; a return or a
        // rejection reads no terms, so a reviewer can still return a revision whose terms differ
        if (command.outcome() == ReviewOutcome.APPROVED) {
            TermsMatch match = termsMatch(target, row, now);
            if (match != TermsMatch.IN_EFFECT && match != TermsMatch.PENDING_START) {
                throw ListingRefusedException.termsMismatch();
            }
        }
        // E06S9-D11: the handling reason read once, for an approval only; blank is none
        StopNote handling = command.outcome() == ReviewOutcome.APPROVED
                ? StopNote.ofOrNull(command.handlingNoteOrNull())
                : null;
        List<TakedownMark> marks = command.outcome() == ReviewOutcome.APPROVED
                ? openMarks(row.listingId(), handling)
                : List.of();
        RevisionDecision decision = decisionOf(command, target, viewer.userId(), now);
        listing.decide(revisionNo, decision, ids.generateId(), ids.generateId(), now);
        if (!marks.isEmpty()) {
            listing.handleTakedownMarks(revisionNo, marks, handling, viewer.userId(), ids.generateId(), now);
        }
        boolean wentLive = command.outcome() == ReviewOutcome.APPROVED && tryPutLive(listing, row, revisionNo, now);
        listings.update(listing);
        if (!command.notAcceptedPhotoIds().isEmpty()) {
            // listing-publish BR-5, BR-13: after the listing's row, as every command that changes its photos
            photos.markNotAccepted(row.listingId(), revisionNo, command.notAcceptedPhotoIds(), viewer.userId(), now);
        }
        if (wentLive) {
            // ADR-014 decision 3: the listing's event in the transaction of the write
            events.append(ListingChangedEvent.now(row.listingId()));
        }
        return new RevisionCommandResult(row.listingId(), revisionNo,
                wentLive ? RevisionStatus.LIVE : command.outcome().status(), listing.rowVersion() + 1);
    }

    /**
     * listing-publish BR-7 (E06-S13 spec 4.6): a return may name only the photos its reader sees in the revision, by the
     * one policy that says which these are. Without a named photo nothing is read.
     *
     * @throws ListingPhotoRefusedException PHOTO_NOT_IN_REVISION; nothing is written
     */
    private void requirePhotosOf(ListingRevision target, String listingId, List<String> namedPhotoIds, Instant now) {
        if (namedPhotoIds.isEmpty()) {
            return;
        }
        Set<String> shown = photos.findMembers(listingId, target.revisionNo()).stream()
                .map(ListingPhotoDomainRepository.Member::photo)
                .filter(photo -> RevisionPhotoPolicy.belongs(target.status(), photo, now))
                .map(ListingPhoto::id)
                .collect(Collectors.toSet());
        if (!shown.containsAll(namedPhotoIds)) {
            throw new ListingPhotoRefusedException(ListingPhotoRefusedException.Reason.PHOTO_NOT_IN_REVISION);
        }
    }

    /**
     * listing-publish BR-12 (E06-S9 spec E06S9-D10, D11), for an approval only, after the terms check: the listing's open
     * takedown marks in one statement, on the version the steps compared. Marks need a handling reason and a handling
     * reason needs marks; the caller read a blank reason as none ("blank is none"), so it never reaches
     * {@code StopNote.of}'s refusal.
     *
     * @throws ListingRefusedException TAKEDOWN_HANDLING_MISMATCH, REQUIRED or NOT_EXPECTED; nothing is written
     */
    private List<TakedownMark> openMarks(String listingId, StopNote handlingOrNull) {
        boolean handled = handlingOrNull != null;
        List<TakedownMark> marks = listings.findOpenTakedownMarks(listingId);
        if (!marks.isEmpty() && !handled) {
            throw ListingRefusedException.takedownHandlingMismatch(ListingRefusedException.HandlingEntry.REQUIRED);
        }
        if (marks.isEmpty() && handled) {
            throw ListingRefusedException.takedownHandlingMismatch(ListingRefusedException.HandlingEntry.NOT_EXPECTED);
        }
        return marks;
    }

    /**
     * listing-publish US-5 AC-3 moment 1 (E06-S6 spec E06S6-D7): an approval on an Unpublished or Published listing tries
     * the put live without actor. The decision holds the listing's row lock on the version the reviewer read, so E05's
     * share lock on the agreement row comes after it (lock order: the listing row, then the agreement row); any display
     * reason leaves the revision Approved and is not reported. A paused listing is not tried and reads nothing more of
     * another module.
     *
     * @return true when the revision went live
     */
    private boolean tryPutLive(Listing listing, ListingRow row, int revisionNo, Instant now) {
        if (row.storedState() != ListingState.UNPUBLISHED && row.storedState() != ListingState.PUBLISHED) {
            return false;
        }
        DisplayConditions conditions = assembler.underShareLock(row, listing.state(), now);
        return listing.tryPutLive(revisionNo, conditions, PutLiveMoment.APPROVAL, null, now, ids.generateId(),
                ids.generateId()).isEmpty();
    }

    /**
     * listing-publish US-4 AC-2 (E06S4-D12, plan E06S4-P8): the steps of the decision without a data version, then
     * property's address of the listing's unit (none is a broken contract: nothing written), then one access log row
     * with no location value, in this transaction, so a failed log write answers no location.
     */
    @Override
    public UnitLocationResult openUnitLocation(UnitLocationOpenCommand command, ListingViewer viewer) {
        return transaction.run("listing location opening", () -> openUnitLocationInTransaction(command, viewer));
    }

    private UnitLocationResult openUnitLocationInTransaction(UnitLocationOpenCommand command, ListingViewer viewer) {
        Instant now = now();
        ListingRow row = rowOf(command.listingId());
        Optional<AgreementStandingFacts> standing = standingOf(row.agreementId(), now);
        requireNotArchived(row, standing);
        int revisionNo = revisionNoOf(command.revisionNoOrNull());
        ListingRevision revision = listings.findRevision(row.listingId(), revisionNo)
                .orElseThrow(ListingNotFoundException::new);
        requirePending(revision);
        requireIndependent(viewer, revision, standing);
        UnitAddressFacts address = units.address(row.unitId())
                .orElseThrow(() -> new IllegalStateException("property answers no location for the listing's unit"));
        accessLogs.record(ListingAccessLog.unitLocationOpened(logIds.generateId(), viewer.userId(), row.listingId(),
                revisionNo, now));
        return new UnitLocationResult(address.unitCodeOrNull(), address.locationLabelOrNull(), address.streetOrNull(),
                address.wardNameOrNull());
    }

    /** Step (3): a malformed id reads nothing; an unknown listing answers the one "not found" (listing BR-5). */
    private ListingRow rowOf(String listingId) {
        if (listingId == null || !ID.matcher(listingId).matches()) {
            throw new ListingNotFoundException();
        }
        return listings.findRow(listingId).orElseThrow(ListingNotFoundException::new);
    }

    /** Step (4), listing-publish US-9 AC-3: an archived listing takes no command, its archive stored or effective. */
    private static void requireNotArchived(ListingRow row, Optional<AgreementStandingFacts> standing) {
        // listing-publish E06-S1 spec E06S1-D5, plan E06S4-P3: a standing E05 no longer returns reads as ended
        boolean ended = standing.map(AgreementStandingFacts::ended).orElse(true);
        if (row.storedState().effective(ended) == ListingState.ARCHIVED) {
            throw ListingRefusedException.archived();
        }
    }

    /** Step (6): a malformed number arrives as null and reads as not found. */
    private static int revisionNoOf(Integer revisionNoOrNull) {
        if (revisionNoOrNull == null) {
            throw new ListingNotFoundException();
        }
        return revisionNoOrNull;
    }

    /** Step (7): only a Pending review revision is decided or has its location opened. */
    private static void requirePending(ListingRevision revision) {
        if (revision.status() != RevisionStatus.PENDING_REVIEW) {
            throw new RevisionStateException(RevisionStateException.Reason.REVISION_NOT_PENDING);
        }
    }

    /**
     * Step (8), listing-publish BR-7, US-4 AC-4; listing BR-16 (E06S4-D3, D4, plan E06S4-P6): a reviewer who is none of
     * the revision's authors, through the copy chain, and not the assigned Sale read from E05 now, whatever roles they
     * hold. Any reason refuses, so a call that bypassed the role gate is refused too.
     */
    private void requireIndependent(ListingViewer viewer, ListingRevision revision,
                                    Optional<AgreementStandingFacts> standing) {
        Set<String> authors = listings.findAuthors(Set.of(revision.id())).getOrDefault(revision.id(), Set.of());
        String assignee = standing.map(AgreementStandingFacts::basisLeadAssigneeIdOrNull).orElse(null);
        List<ReviewIneligibility> reasons = ListingReviewPolicy.ineligibility(viewer.expandedAuthorities(),
                viewer.userId(), assignee, authors, revision.status(), false);
        if (!reasons.isEmpty()) {
            throw new ReviewerNotIndependentException(reasons);
        }
    }

    /**
     * Step (9), E06S4-D7: the revision's snapshot against E05's version in effect and its version waiting to start, read
     * without a lock and converted as the snapshot command converts them; no answer matches nothing.
     */
    private TermsMatch termsMatch(ListingRevision revision, ListingRow row, Instant now) {
        Optional<AgreementTermsFacts> answer = rights.terms(row.unitId(), row.agreementId(), now);
        if (answer.isEmpty()) {
            return RevisionTermsMatchPolicy.match(revision.termsOrNull(), null, null);
        }
        AgreementTermsFacts facts = answer.get();
        RevisionTerms inEffect = ListingCommandService.inEffectSnapshotOrNull(facts.inEffectOrNull(), now);
        RevisionTerms pending = facts.pendingOrNull() == null ? null
                : ListingCommandService.snapshotOf(facts.pendingOrNull(), TermsSource.PENDING_START,
                facts.pendingStartDateOrNull(), now);
        return RevisionTermsMatchPolicy.match(revision.termsOrNull(), inEffect, pending);
    }

    /** The decision of the command's outcome; the domain holds its shape a second time (E06S4-D6). */
    private static RevisionDecision decisionOf(RevisionDecisionCommand command, ListingRevision target, String deciderId,
                                               Instant now) {
        return switch (command.outcome()) {
            case APPROVED -> RevisionDecision.approved(target.id(), target.revisionNo(), command.checks(), deciderId,
                    now);
            case NEEDS_CHANGES -> RevisionDecision.needsChanges(target.id(), target.revisionNo(),
                    command.changeReasons(), ReviewNote.ofOrNull(command.noteOrNull()), deciderId, now);
            case REJECTED -> RevisionDecision.rejected(target.id(), target.revisionNo(), command.rejectionGroupOrNull(),
                    ReviewNote.ofOrNull(command.noteOrNull()), deciderId, now);
        };
    }

    private Optional<AgreementStandingFacts> standingOf(String agreementId, Instant now) {
        return rights.standings(List.of(agreementId), now).stream()
                .filter(standing -> agreementId.equals(standing.agreementId()))
                .findFirst();
    }

    private static Instant now() {
        return AppClock.currentUTC().truncatedTo(ChronoUnit.MICROS);
    }
}
