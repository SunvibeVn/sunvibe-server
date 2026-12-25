package vn.sunvibe.acquisition.core.application.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import vn.sunvibe.acquisition.core.application.command.AddLeadNoteCommand;
import vn.sunvibe.acquisition.core.application.command.AssignLeadCommand;
import vn.sunvibe.acquisition.core.application.command.AssignLeadsCommand;
import vn.sunvibe.acquisition.core.application.command.ChangeLeadIntentCommand;
import vn.sunvibe.acquisition.core.application.command.ChangeLeadStatusCommand;
import vn.sunvibe.acquisition.core.application.exception.ConcurrentLeadModificationException;
import vn.sunvibe.acquisition.core.application.exception.IdempotencyKeyReusedException;
import vn.sunvibe.acquisition.core.application.exception.IneligibleAssigneeException;
import vn.sunvibe.acquisition.core.application.exception.OwnerLeadNotFoundException;
import vn.sunvibe.acquisition.core.application.query.AssignLeadsResult;
import vn.sunvibe.acquisition.core.application.query.LeadActivityView;
import vn.sunvibe.acquisition.core.application.query.LeadNoteResult;
import vn.sunvibe.acquisition.core.application.query.OwnerLeadSummary;
import vn.sunvibe.acquisition.core.application.shared.LeadVisibility;
import vn.sunvibe.acquisition.core.application.shared.RequestHash;
import vn.sunvibe.acquisition.core.application.shared.StaffNames;
import vn.sunvibe.acquisition.core.application.shared.external.staff.LeadAssigneeDirectoryPort;
import vn.sunvibe.acquisition.core.application.shared.external.survey.LeadSurveyPort;
import vn.sunvibe.acquisition.core.application.shared.external.survey.LeadSurveyStop;
import vn.sunvibe.acquisition.core.application.shared.external.survey.SurveyAppointmentRef;
import vn.sunvibe.acquisition.core.application.shared.external.survey.SurveyState;
import vn.sunvibe.acquisition.core.application.shared.lock.IntakeLockPort;
import vn.sunvibe.acquisition.core.application.usecase.OwnerLeadCommandUseCase;
import vn.sunvibe.acquisition.core.domain.exception.IntentChangeNotAllowedException;
import vn.sunvibe.acquisition.core.domain.exception.InvalidLeadCommandException;
import vn.sunvibe.acquisition.core.domain.exception.InvalidLeadTransitionException;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.idempotency.NoteIdempotencyRecord;
import vn.sunvibe.acquisition.core.domain.model.lead.ConfirmationBasis;
import vn.sunvibe.acquisition.core.domain.model.lead.IntentChange;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadChange;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadViewer;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.repository.DuplicateCandidateDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.NoteIdempotencyKeyDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadActivityDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadIntentChangeDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Use Case Implementation - OwnerLeadCommandService
 * <p>
 * Assigns leads, changes their status and records notes. Each command checks, in this order
 * (acquisition-owner-lead-queue spec 5.3): the request values (400), that the viewer can see the lead (404, the same
 * answer as an unknown lead), the version the caller saw (409), the lead's status (409), the assignee (422). A
 * DUPLICATE close checks its target with the request values (400) and, at the status step, that no other lead names
 * the lead as its original (409; acquisition-owner-lead-queue C-17, SV-003); every other refusal of a status change
 * lists the statuses of the transition table, so it tells nothing about duplicates. A DUPLICATE close reads both
 * leads with a row lock before it checks them, the lead {@code FOR NO KEY UPDATE} and the original {@code FOR SHARE},
 * in ascending id order; every other status change reads the lead without a lock. A note without a next action time
 * writes no lead row, so no version guards it: it reads the lead {@code FOR SHARE}. A note that ends one may write the
 * row or not, by what the lead holds: it reads the lead {@code FOR NO KEY UPDATE} and compares under that lock
 * (acquisition-owner-lead-queue-ui DS-9). The key of a note is looked at
 * between the 404 and the status, under a lock taken before the lead is read (SV-245). The lead and its history entry
 * are saved in the same transaction, and every answer carries the version the saved lead now has, and names the
 * lead's assignee; a note answer also names the people of its history entry (acquisition-owner-lead-queue-ui C-18, one
 * lookup per answer). An optimistic locking failure on save is left to the exception handler, except for a note, whose
 * request has no version to name.
 * <p>
 * A reassignment, a hold or a close of a SURVEY_SCHEDULED lead and a requirement change also move or cancel the
 * lead's scheduled survey appointment through {@link LeadSurveyPort}, in the same transaction and after the lead row
 * was saved and flushed (survey-schedule spec 4.6, 5.5); their one History entry names that appointment. A held lead
 * going back to CONTACTED and a requirement change ask the survey record the same way: the row write is the lock that
 * makes them wait for a running decision or submit (survey-checklist submission spec 4.8, 5.4).
 */
@Service
public class OwnerLeadCommandService implements OwnerLeadCommandUseCase {

    /** How long the key of a note replays it; the clean-up deletes older keys. */
    private static final Duration KEY_LIFETIME = IdempotencyKeyCleanupService.KEY_LIFETIME;

    private final OwnerLeadDomainRepository leads;
    private final OwnerLeadActivityDomainRepository activities;
    private final DuplicateCandidateDomainRepository duplicateCandidates;
    private final LeadVisibility visibility;
    private final LeadAssigneeDirectoryPort assigneeDirectory;
    private final LeadSurveyPort surveys;
    private final OwnerLeadIntentChangeDomainRepository intentChanges;
    private final NoteIdempotencyKeyDomainRepository noteKeys;
    private final IntakeLockPort locks;
    private final CommandTransaction transaction;
    private final LockWaitPort lockWaits;
    private final StaffNames staffNames;
    private final IdGenerator<Long> idGenerator;

    public OwnerLeadCommandService(OwnerLeadDomainRepository leads, OwnerLeadActivityDomainRepository activities,
                                   DuplicateCandidateDomainRepository duplicateCandidates,
                                   LeadVisibility visibility, LeadAssigneeDirectoryPort assigneeDirectory,
                                   LeadSurveyPort surveys, OwnerLeadIntentChangeDomainRepository intentChanges,
                                   NoteIdempotencyKeyDomainRepository noteKeys, IntakeLockPort locks,
                                   CommandTransaction transaction, LockWaitPort lockWaits,
                                   @Qualifier("Snowflake") IdGenerator<Long> idGenerator) {
        this.leads = leads;
        this.activities = activities;
        this.duplicateCandidates = duplicateCandidates;
        this.visibility = visibility;
        this.assigneeDirectory = assigneeDirectory;
        this.surveys = surveys;
        this.intentChanges = intentChanges;
        this.noteKeys = noteKeys;
        this.locks = locks;
        this.transaction = transaction;
        this.lockWaits = lockWaits;
        this.staffNames = new StaffNames(assigneeDirectory);
        this.idGenerator = idGenerator;
    }

    @Override
    public OwnerLeadSummary assign(LeadViewer viewer, AssignLeadCommand command) {
        return transaction.run("lead assignment", () -> assignInTransaction(viewer, command));
    }

    private OwnerLeadSummary assignInTransaction(LeadViewer viewer, AssignLeadCommand command) {
        OwnerLead.checkAssignValues(command.assigneeUserId(), command.note());
        OwnerLead lead = visibility.requireVisible(viewer, command.leadId());
        requireVersion(lead, command.expectedVersion());
        if (!lead.getStatus().isOpen()) {
            throw new InvalidLeadTransitionException(lead.getStatus(), null, List.of());
        }
        // Giving the lead to the person who holds it changes nothing, so their eligibility is not asked again
        if (command.assigneeUserId().equals(lead.getAssignedUserId())) {
            return summary(viewer, lead, assigneeNames(lead));
        }
        if (!assigneeDirectory.isEligibleAssignee(command.assigneeUserId())) {
            throw new IneligibleAssigneeException("assigneeUserId");
        }
        writeAssignment(viewer, lead, command.assigneeUserId(), command.note());
        return summary(viewer, lead, assigneeNames(lead));
    }

    @Override
    public AssignLeadsResult assignLeads(LeadViewer viewer, AssignLeadsCommand command) {
        return transaction.run("lead bulk assignment", () -> assignLeadsInTransaction(viewer, command));
    }

    private AssignLeadsResult assignLeadsInTransaction(LeadViewer viewer, AssignLeadsCommand command) {
        OwnerLead.checkAssignValues(command.assigneeUserId(), command.note());
        // acquisition-owner-lead-bulk-assign BR-9: the assignee is checked once for the whole action, before any lead
        // is read, also when every lead already belongs to them
        if (!assigneeDirectory.isEligibleAssignee(command.assigneeUserId())) {
            throw new IneligibleAssigneeException("assigneeUserId");
        }
        // acquisition-owner-lead-bulk-assign D-2: the leads are locked in ascending id order, so two bulk commands lock
        // in the same order and never deadlock; the answer keeps the request order (the ids are distinct)
        List<AssignLeadsCommand.LeadInput> lockOrder = command.leads().stream()
                .sorted(Comparator.comparing(AssignLeadsCommand.LeadInput::leadId))
                .toList();
        Map<String, AssignLeadsResult.Outcome> decided = new HashMap<>();
        for (AssignLeadsCommand.LeadInput item : lockOrder) {
            // The waits for the leads before this one have used some of the time the command has
            lockWaits.boundWait();
            decided.put(item.leadId(), assignOne(viewer, item, command.assigneeUserId(), command.note()));
        }
        return new AssignLeadsResult(command.leads().stream()
                .map(item -> new AssignLeadsResult.LeadOutcome(item.leadId(), decided.get(item.leadId())))
                .toList());
    }

    /**
     * acquisition-owner-lead-bulk-assign BR-5, BR-7: the outcome of one lead of a bulk assignment, decided on the row
     * locked by its first load and never by an exception, so a lead that cannot be assigned does not stop the others.
     * Unlike {@link #assign}, a lead already held by the assignee is ALREADY_ASSIGNED whatever version was sent, and the
     * version is compared only when the lead is about to be written.
     */
    private AssignLeadsResult.Outcome assignOne(LeadViewer viewer, AssignLeadsCommand.LeadInput item,
                                                String assigneeUserId, String note) {
        Optional<OwnerLead> found = visibility.findVisibleForUpdate(viewer, item.leadId());
        if (found.isEmpty()) {
            return AssignLeadsResult.Outcome.NOT_FOUND;
        }
        OwnerLead lead = found.get();
        if (!lead.getStatus().isOpen()) {
            return AssignLeadsResult.Outcome.CLOSED;
        }
        if (assigneeUserId.equals(lead.getAssignedUserId())) {
            return AssignLeadsResult.Outcome.ALREADY_ASSIGNED;
        }
        if (lead.getVersion() == null || lead.getVersion() != item.expectedVersion()) {
            return AssignLeadsResult.Outcome.STALE;
        }
        writeAssignment(viewer, lead, assigneeUserId, note);
        return AssignLeadsResult.Outcome.ASSIGNED;
    }

    /**
     * The write steps of one assignment, shared by {@link #assign} and {@link #assignLeads} so both write the same rows
     * (acquisition-owner-lead-bulk-assign BR-4): the lead row first, then, for a reassignment, the scheduled survey
     * appointment, then the one History entry, which names that appointment.
     */
    private void writeAssignment(LeadViewer viewer, OwnerLead lead, String assigneeUserId, String note) {
        LeadChange change = lead.assignTo(assigneeUserId, note).orElseThrow();
        Instant now = now();
        leads.save(lead);
        // survey-schedule US-2 AC-3: the scheduled appointment follows the lead to its new assignee
        if (change.type() == OwnerLeadActivityType.REASSIGNED) {
            change = withReference(change, surveys.onReassigned(lead.getId().getValue(), assigneeUserId,
                    viewer.userId(), now));
        }
        activities.save(activity(viewer, lead, change, now));
    }

    @Override
    public OwnerLeadSummary changeStatus(LeadViewer viewer, ChangeLeadStatusCommand command) {
        return transaction.run("lead status change", () -> changeStatusInTransaction(viewer, command));
    }

    private OwnerLeadSummary changeStatusInTransaction(LeadViewer viewer, ChangeLeadStatusCommand command) {
        String duplicateOfText = command.duplicateOfLeadId() == null || command.duplicateOfLeadId().isBlank()
                ? null : command.duplicateOfLeadId();
        OwnerLead.checkStatusChangeValues(command.toStatus(), command.reason(), duplicateOfText != null,
                command.note(), command.nextActionAt(), command.completedNextActionAt());
        OwnerLead lead;
        OwnerLeadId duplicateOf = null;
        if (command.toStatus() == OwnerLeadStatus.DUPLICATE) {
            DuplicateClose close = lockDuplicateClose(viewer, command.leadId(), duplicateOfText);
            lead = close.lead();
            duplicateOf = close.originalId();
            requireVersion(lead, command.expectedVersion());
            // acquisition-owner-lead-queue C-17 on both ends of the link (SV-003): a lead that other leads name as
            // their original is not closed as a duplicate. Asked only here, so no other refusal depends on it
            lead.checkMayBecomeDuplicate(leads.hasDuplicates(lead.getId()));
        } else {
            lead = visibility.requireVisible(viewer, command.leadId());
            requireVersion(lead, command.expectedVersion());
        }
        OwnerLeadStatus from = lead.getStatus();
        LeadChange change = lead.changeStatus(command.toStatus(), command.reason(), duplicateOf, command.note(),
                storedPrecision(command.nextActionAt()), storedPrecision(command.completedNextActionAt()));
        Instant now = now();
        leads.save(lead);
        // survey-checklist D3-13: asked with the row written, so a running decision or submit is waited for first
        if (from == OwnerLeadStatus.ON_HOLD && command.toStatus() == OwnerLeadStatus.CONTACTED) {
            requireNoReviewedRecord(lead);
        }
        // survey-schedule BR-3: holding or closing a lead with survey work cancels its scheduled appointment, keeping
        // the hold note or the close reason on it
        if (from == OwnerLeadStatus.SURVEY_SCHEDULED) {
            boolean hold = command.toStatus() == OwnerLeadStatus.ON_HOLD;
            change = withReference(change, surveys.onHeldOrClosed(lead.getId().getValue(),
                    hold ? LeadSurveyStop.LEAD_ON_HOLD : LeadSurveyStop.LEAD_CLOSED, viewer.userId(),
                    hold ? change.note() : lead.getCloseReason(), now));
        }
        activities.save(activity(viewer, lead, change, now));
        return summary(viewer, lead, assigneeNames(lead));
    }

    /**
     * survey-schedule US-5, BR-10: record a new requirement agreed with the owner. Checks, in this order: the request
     * values (400), the lead is visible (404), the version (409), the lead's status (409), the values that need the
     * lead (400: same intent, basis before the lead's creation date). The lead row is saved first; then its scheduled
     * survey appointment, if any, is cancelled; then the requirement change row and the one History entry are written.
     */
    @Override
    public OwnerLeadSummary changeIntent(LeadViewer viewer, ChangeLeadIntentCommand command) {
        return transaction.run("lead requirement change", () -> changeIntentInTransaction(viewer, command));
    }

    private OwnerLeadSummary changeIntentInTransaction(LeadViewer viewer, ChangeLeadIntentCommand command) {
        OwnerLead.checkIntentChangeValues(command.newIntent(), command.askingPrice(), command.reason(),
                command.basis());
        String reason = OwnerLead.requireReason(command.reason());
        ConfirmationBasis basis = command.basis().requireValid(null, OwnerLead.vietnamToday());
        OwnerLead lead = visibility.requireVisible(viewer, command.leadId());
        requireVersion(lead, command.expectedVersion());
        OwnerLeadStatus from = lead.getStatus();
        IntentChange change = lead.changeIntent(command.newIntent(), command.askingPrice(), basis);
        Instant now = now();
        leads.save(lead);
        // survey-checklist D3-13: a PASSED of the cycle that would end refuses the change, in any status; a SUBMITTED
        // revision does not, it ends with its cycle (D3-7)
        if (surveys.surveyState(lead.getId().getValue(), change.newIntentCycle() - 1).hasPassed()) {
            throw new IntentChangeNotAllowedException(from, List.of());
        }
        Optional<SurveyAppointmentRef> cancelled = surveys.onIntentChanged(lead.getId().getValue(),
                change.newIntentCycle(), viewer.userId(), now);
        intentChanges.save(OwnerLeadIntentChange.create(idGenerator.generateId(), lead.getId(), change, reason,
                basis, viewer.userId(), now));
        activities.save(activity(viewer, lead, withReference(change.change(), cancelled), now));
        return summary(viewer, lead, assigneeNames(lead));
    }

    // READ COMMITTED is stated because the key needs it: a request that waited for the lock must then see what the
    // holder committed
    @Override
    public LeadNoteResult addNote(LeadViewer viewer, AddLeadNoteCommand command) {
        return transaction.run("lead note", Isolation.READ_COMMITTED, () -> addNoteInTransaction(viewer, command));
    }

    private LeadNoteResult addNoteInTransaction(LeadViewer viewer, AddLeadNoteCommand command) {
        OwnerLead.checkNoteValues(command.note(), command.nextActionAt(), command.completedNextActionAt());
        String key = command.idempotencyKey();
        if (key != null) {
            // Before any read. Nobody asks for this lock while holding a lead row, so it closes no lock cycle
            lockNoteKey(viewer.userId(), key);
        }
        Instant nextActionAt = storedPrecision(command.nextActionAt());
        Instant ended = storedPrecision(command.completedNextActionAt());
        OwnerLead lead = leadOfNote(viewer, command.leadId(), nextActionAt, ended);
        String requestHash = key == null ? null : noteHash(lead, command.note(), nextActionAt, ended);
        if (key != null) {
            Optional<OwnerLeadActivity> first = firstNote(viewer.userId(), key, requestHash);
            if (first.isPresent()) {
                return noteResult(viewer, lead, first.get(), true);
            }
        }
        LeadChange change = lead.addNote(command.note(), nextActionAt, ended);
        // Only a new or an ended next action time changes the lead row; else it stays, with its version, as it is
        if (nextActionAt != null || change.completedNextActionAt() != null) {
            saveForNote(lead);
        }
        OwnerLeadActivity activity = activity(viewer, lead, change, now());
        activities.save(activity);
        if (key != null) {
            noteKeys.save(new NoteIdempotencyRecord(viewer.userId(), key, requestHash, activity.getId(),
                    activity.getOccurredAt()));
        }
        return noteResult(viewer, lead, activity, false);
    }

    /**
     * The lead of a note, read once. A note with a new next action time always writes the row, so its version decides
     * and it takes no lock. Any other note waits for a running close or reassignment and is checked against its
     * result: a plain one shares the row, one that ends a next action time may write it, so it takes the lock of a
     * writer, whether the time will match or not (acquisition-owner-lead-queue-ui DS-9).
     */
    private OwnerLead leadOfNote(LeadViewer viewer, String leadId, Instant nextActionAt, Instant ended) {
        if (nextActionAt != null) {
            return visibility.requireVisible(viewer, leadId);
        }
        Optional<OwnerLead> locked = ended == null ? visibility.findVisibleForShare(viewer, leadId)
                : visibility.findVisibleForUpdate(viewer, leadId);
        return locked.orElseThrow(OwnerLeadNotFoundException::new);
    }

    /**
     * The ended time goes into the hash only when there is one: a key in use while the server is replaced still finds
     * its note (acquisition-owner-lead-queue-ui day-start spec 9.1).
     */
    private static String noteHash(OwnerLead lead, String note, Instant nextActionAt, Instant ended) {
        String id = lead.getId().getValue();
        return ended == null ? RequestHash.of(id, note, nextActionAt) : RequestHash.of(id, note, nextActionAt, ended);
    }

    /** A note that cannot get its key in time is refused like one that lost to another change: send it again. */
    private void lockNoteKey(String userId, String key) {
        try {
            locks.lockNoteKey(userId, key);
        } catch (PessimisticLockingFailureException e) {
            throw ConcurrentLeadModificationException.withoutField();
        }
    }

    /**
     * The note this user already saved with this key, or empty when the key is new. A key older than 24 hours is
     * forgotten first, as in the intake form (acquisition-owner-intake BR-10); the daily clean-up may have done so.
     *
     * @throws IdempotencyKeyReusedException the key was used for another request
     */
    private Optional<OwnerLeadActivity> firstNote(String userId, String key, String requestHash) {
        Optional<NoteIdempotencyRecord> stored = noteKeys.find(userId, key);
        if (stored.isEmpty()) {
            return Optional.empty();
        }
        NoteIdempotencyRecord record = stored.get();
        Instant now = now();
        if (record.isOlderThan(KEY_LIFETIME, now)) {
            noteKeys.deleteCreatedBefore(userId, key, now.minus(KEY_LIFETIME));
            return Optional.empty();
        }
        if (!record.requestHash().equals(requestHash)) {
            throw new IdempotencyKeyReusedException();
        }
        return Optional.of(activities.findById(record.activityId())
                .orElseThrow(() -> new IllegalStateException("The note of an idempotency key is missing.")));
    }

    private LeadNoteResult noteResult(LeadViewer viewer, OwnerLead lead, OwnerLeadActivity activity,
                                      boolean replayed) {
        List<String> staffIds = new ArrayList<>(StaffNames.idsOf(activity));
        staffIds.add(lead.getAssignedUserId());
        Map<String, String> names = staffNames.lookup(staffIds);
        return new LeadNoteResult(LeadActivityView.of(activity, names), summary(viewer, lead, names), replayed);
    }

    /**
     * The time of a change, cut for every entry of this service: if the database rounded one entry up and the next one
     * were cut, the two could change places in the History.
     */
    private static Instant now() {
        return storedPrecision(AppClock.currentUTC());
    }

    /**
     * PostgreSQL keeps microseconds: with more digits the answer would not equal the same entry read later, and a
     * client would take the two for different entries.
     */
    private static Instant storedPrecision(Instant timeOrNull) {
        return timeOrNull == null ? null : timeOrNull.truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * survey-checklist D3-13, survey-checklist submission spec 4.8: a held lead with a PASSED or SUBMITTED revision of its cycle does
     * not go back to CONTACTED. The caller wrote the lead row, so the refusal rolls the move back.
     */
    private void requireNoReviewedRecord(OwnerLead lead) {
        SurveyState state = surveys.surveyState(lead.getId().getValue(), lead.getIntentCycle());
        if (state.hasPassed() || state.hasSubmitted()) {
            throw new InvalidLeadTransitionException(OwnerLeadStatus.ON_HOLD, OwnerLeadStatus.CONTACTED,
                    List.of(OwnerLeadStatus.DUPLICATE, OwnerLeadStatus.REJECTED, OwnerLeadStatus.WITHDRAWN));
        }
    }

    /**
     * acquisition-owner-lead-queue C-17: a lead can only be closed as a duplicate of another lead the actor can see
     * and that is not a duplicate itself (no chains). Every failure has the same message as an unknown id, so the
     * answer never tells whether a hidden lead exists. Checked before the lead itself: the same id before any read,
     * the rest on the locked rows. The other end of the link is checked by the caller at the status step (SV-003): a
     * lead that other leads name as their original is not closed as a duplicate, a refusal that only a DUPLICATE
     * close can get.
     * <p>
     * Both rows are locked before they are checked, each read once: the lead {@code FOR NO KEY UPDATE} and the
     * original {@code FOR SHARE}, in ascending id order like bulk assignment, so a concurrent close or link of either
     * lead waits and then sees the committed result (acquisition-owner-lead-queue C-17, SV-003). Closing a lead and
     * linking to it take conflicting locks on its row; links to one original do not wait on each other. An id that is
     * not a lead id is neither read nor locked.
     */
    private DuplicateClose lockDuplicateClose(LeadViewer viewer, String leadId, String originalId) {
        if (originalId.equals(leadId)) {
            throw invalidDuplicateOf();
        }
        Optional<OwnerLead> lead;
        Optional<OwnerLead> original;
        if (leadId.compareTo(originalId) < 0) {
            lead = visibility.findVisibleForUpdate(viewer, leadId);
            original = visibility.findVisibleForShare(viewer, originalId);
        } else {
            original = visibility.findVisibleForShare(viewer, originalId);
            lead = visibility.findVisibleForUpdate(viewer, leadId);
        }
        OwnerLeadId checkedOriginal = original
                .filter(target -> target.getStatus() != OwnerLeadStatus.DUPLICATE)
                .map(OwnerLead::getId)
                .orElseThrow(OwnerLeadCommandService::invalidDuplicateOf);
        return new DuplicateClose(lead.orElseThrow(OwnerLeadNotFoundException::new), checkedOriginal);
    }

    /** The lead of a DUPLICATE close, read with its row lock, and the id of the checked original it will name. */
    private record DuplicateClose(OwnerLead lead, OwnerLeadId originalId) {
    }

    private static InvalidLeadCommandException invalidDuplicateOf() {
        return new InvalidLeadCommandException("duplicateOfLeadId", OwnerLead.INVALID_DUPLICATE_OF_MESSAGE);
    }

    /** acquisition-owner-lead-queue BR-9: a change made on an outdated copy of the lead is refused. */
    private static void requireVersion(OwnerLead lead, long expectedVersion) {
        if (lead.getVersion() == null || lead.getVersion() != expectedVersion) {
            throw new ConcurrentLeadModificationException();
        }
    }

    /**
     * acquisition-owner-lead-queue BR-9: the lead row changed by a note can still lose to a change saved at the same
     * time. The note request carries no expectedVersion, so the conflict is reported without naming a field.
     */
    private void saveForNote(OwnerLead lead) {
        try {
            leads.save(lead);
        } catch (OptimisticLockingFailureException e) {
            throw ConcurrentLeadModificationException.withoutField();
        }
    }

    private OwnerLeadActivity activity(LeadViewer viewer, OwnerLead lead, LeadChange change, Instant occurredAt) {
        return OwnerLeadActivity.from(idGenerator.generateId(), lead.getId(), viewer.userId(), change, occurredAt);
    }

    /** The change naming the survey appointment a hook changed, if any (survey-schedule spec 4.6, A-12). */
    private static LeadChange withReference(LeadChange change, Optional<SurveyAppointmentRef> appointment) {
        return appointment.map(ref -> change.withReference(ref.appointmentId(), ref.appointmentNo())).orElse(change);
    }

    /** One lookup for the name of the lead's assignee (none when nobody holds the lead). */
    private Map<String, String> assigneeNames(OwnerLead lead) {
        return staffNames.lookup(Collections.singletonList(lead.getAssignedUserId()));
    }

    /**
     * acquisition-owner-lead-queue-ui C-49: the latest activity time is read back from the store after the new
     * activity is saved (the query flushes it first), so the answer holds the stored value the next list call returns.
     */
    private OwnerLeadSummary summary(LeadViewer viewer, OwnerLead lead, Map<String, String> names) {
        String id = lead.getId().getValue();
        boolean possibleDuplicate = duplicateCandidates
                .leadIdsWithVisibleCandidate(List.of(id), LeadVisibility.candidateViewer(viewer))
                .contains(id);
        Instant lastActivityAt = activities.findLatestOccurredAt(List.of(id)).get(id);
        return OwnerLeadSummary.of(lead, possibleDuplicate, names, lastActivityAt);
    }
}
