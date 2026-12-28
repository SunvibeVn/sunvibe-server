package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.application.command.LandlordCorrectionCommand;
import vn.sunvibe.property.core.application.command.LandlordEvidenceCommand;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.exception.LandlordRecordMovedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.LeadVisibilityFacts;
import vn.sunvibe.property.core.application.shared.external.lead.LeadVisibilityPort;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;
import vn.sunvibe.property.core.application.shared.lock.LandlordLockPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.application.usecase.intake.LandlordEvidenceUseCase;
import vn.sunvibe.property.core.domain.exception.LandlordPhoneTakenException;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.property.vo.PropertyId;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.PropertyOwnershipDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Use Case Implementation - evidence on paper as the assignee records it, and as a manager corrects it once it was accepted
 * (property-create paper-owner spec 4.4, 4.5, 6). A correction is one command. A recording has no surrounding transaction on
 * purpose: the attempt is committed before anything about the number is asked; the command follows in a second one; and a
 * refusal about the number leaves its log row in a third, after the command has rolled back. Each of them has the limits of a
 * command for itself, so a recording that has to begin again may take longer than one command.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LandlordEvidenceService implements LandlordEvidenceUseCase {

    private static final String PHONE_FIELD = "phone";
    private static final String DATE_FIELD = "documentDate";
    /** A technical bound: ISO dates reach years that the database cannot store. */
    private static final LocalDate EARLIEST_DOCUMENT = LocalDate.of(1900, 1, 1);
    private static final int ATTEMPTS = 2;

    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;
    private final IntakeCommandSupport support;
    private final OwnerPathChecks ownerPaths;
    private final LandlordAttemptChecks attempts;
    private final LandlordRecordSteps records;
    private final CaseAnswerSteps caseAnswers;
    private final LandlordStopChecks stops;
    private final IntakeEvaluator evaluator;
    private final IntakeBlockAssembler assembler;
    private final LeadVisibilityPort leads;
    private final StaffContactPort staffContacts;
    private final LandlordLockPort locks;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final PropertyOwnershipDomainRepository ownerships;
    private final IntakeTrailDomainRepository trail;
    private final IdGenerator<String> ulidGenerator;

    @Override
    public IntakeBlockView record(String leadId, IntakeActor actor, LandlordEvidenceCommand command) {
        Typed typed = typed(command);
        commands.run("landlord attempt", () -> {
            countAttempt(leadId, actor);
            return null;
        });
        Outcome outcome = recordedOrRefused(leadId, actor, typed);
        if (outcome.refusalOrNull() == null) {
            return outcome.blockOrNull();
        }
        logRefusal(leadId, actor, outcome);
        throw outcome.refusalOrNull();
    }

    @Override
    public IntakeBlockView correct(String leadId, IntakeActor actor, LandlordCorrectionCommand command) {
        String fullName = LandlordText.fullName(command.fullName());
        String fileReference = LandlordText.fileReference(command.fileReference());
        requireDocumentDate(command.documentDate());
        return commands.run("landlord correction", () -> correctLocked(leadId, actor, command, phone -> new Typed(fullName, phone,
                command.documentType(), command.documentDate(), fileReference, command.expectedVersion())));
    }

    private static Typed typed(LandlordEvidenceCommand command) {
        Typed typed = new Typed(LandlordText.fullName(command.fullName()), LandlordText.phone(command.phone()),
                command.documentType(), command.documentDate(), LandlordText.fileReference(command.fileReference()),
                command.expectedVersion());
        requireDocumentDate(typed.documentDate());
        return typed;
    }

    private static void requireDocumentDate(LocalDate date) {
        if (date.isBefore(EARLIEST_DOCUMENT) || date.isAfter(IntakeCommandSupport.today(IntakeCommandSupport.now()))) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, List.of(DATE_FIELD));
        }
    }

    /** Before any lock, so scalars only; the command asks the same again under its locks. */
    private void countAttempt(String leadId, IntakeActor actor) {
        LeadVisibilityFacts lead = leads.facts(leadId, actor.viewer())
                .orElseThrow(() -> new IntakeRefusedException(IntakeError.NOT_FOUND));
        support.requireAssignee(lead.assignedUserIdOrNull(), actor);
        attempts.requireWithinLimits(actor.userId(), leadId, IntakeCommandSupport.now());
    }

    /** A record that changed under the first attempt ends it; the second one starts from what the rows hold by then. */
    private Outcome recordedOrRefused(String leadId, IntakeActor actor, Typed typed) {
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                return commands.run("landlord record", () -> recordLocked(leadId, actor, typed));
            } catch (RecordingRefusedException e) {
                return e.outcome;
            } catch (LandlordRecordMovedException | LandlordPhoneTakenException e) {
                // Its transaction is rolled back
            }
        }
        throw new IntakeRefusedException(IntakeError.CONCURRENT_MODIFICATION);
    }

    private Outcome recordLocked(String leadId, IntakeActor actor, Typed typed) {
        IntakeLead lead = support.lockVisibleLead(leadId, actor);
        Instant now = IntakeCommandSupport.now();
        support.requireAssignee(lead, actor);
        IntakeState state = support.lockedState(lead, now);
        ownerPaths.requireTakesEvidence(state);
        requireRecordable(state);
        support.requireGate(state);
        support.requireVersion(state, typed.expectedVersion());
        // A phone the port leaves out counts as a staff phone (BR-24)
        if (!Boolean.FALSE.equals(staffContacts.standings(Set.of(typed.phone())).get(typed.phone()))) {
            throw new RecordingRefusedException(Outcome.refused(
                    new IntakeRefusedException(IntakeError.LANDLORD_CONTACT_NOT_ACCEPTED, List.of(PHONE_FIELD)), state, null));
        }
        support.lockUndecidedCases(state.rowIds());
        if (!locks.tryNumber(typed.phone())) {
            throw new IntakeRefusedException(IntakeError.CONCURRENT_MODIFICATION);
        }
        Set<String> before = proofs.recordsInForceOnLead(leadId);
        LandlordPartyId ofResult = ownerPaths.landlordOfResult(state).orElse(null);
        LandlordPartyId bound = caseAnswers.boundRecord(state, typed.phone()).orElse(null);
        LandlordParty party;
        try {
            party = bound != null ? records.bound(bound, before)
                    : records.findOrCreate(state.currentOrNull().getId(), leadId, typed.fullName(), typed.phone(),
                            actor.userId(), ofResult, before, now);
        } catch (IntakeRefusedException e) {
            throw new RecordingRefusedException(Outcome.refused(e, state, ofResult));
        }
        // Until the record is held, another lead can change who the other side's owner is, or end the stop of this lead's home
        if (!Objects.equals(bound, caseAnswers.boundRecord(state, typed.phone()).orElse(null)) || goesOnWith(state)) {
            throw new LandlordRecordMovedException();
        }
        OwnerProof evidence = store(state, typed, party, actor, now);
        support.event(evidence.getIntakeId(), actor, IntakeEventAction.LANDLORD_EVIDENCE, now);
        records.discardUnused(before, leadId, actor.userId(), now);
        return Outcome.recorded(assembler.block(evaluator.read(lead, now), actor, now));
    }

    /**
     * Accepted evidence that the lead's work still goes on with is a manager's to correct; one whose call a later stop of the
     * home took away is recorded again. Without a current row there is nothing to prove.
     */
    private void requireRecordable(IntakeState state) {
        if (state.currentOrNull() == null || state.currentOrNull().getSelection().isEmpty()) {
            throw new IntakeRefusedException(IntakeError.INTAKE_STATE);
        }
        if (goesOnWith(state)) {
            throw new IntakeRefusedException(IntakeError.LANDLORD_ALREADY_CHECKED);
        }
    }

    /** Accepted evidence that the lead's work goes on with, by the stop times at the moment of the question. */
    private boolean goesOnWith(IntakeState state) {
        return state.proofLive() && stops.held(state, state.proofOrNull());
    }

    /**
     * The landlord stays who they are, so the new evidence is of the same record and has its phone for whoever reads it. It is no
     * work of the lead and leaves no event: who corrects may still check the landlord elsewhere (spec 4.4, PL-10).
     */
    private IntakeBlockView correctLocked(String leadId, IntakeActor actor, LandlordCorrectionCommand command,
                                          Function<String, Typed> typedWithPhone) {
        IntakeLead lead = support.lockVisibleLead(leadId, actor);
        IntakeState state = support.lockedState(lead, IntakeCommandSupport.now());
        if (proofs.findOnLead(leadId, command.proofId()).filter(OwnerProof::isPaper).isEmpty()) {
            throw new IntakeRefusedException(IntakeError.NOT_FOUND);
        }
        OwnerProof shown = state.proofOrNull();
        if (!state.proofLive() || !shown.isPaper() || !shown.accepted()) {
            throw new IntakeRefusedException(IntakeError.INTAKE_STATE);
        }
        if (!shown.getId().equals(command.proofId())) {
            throw new IntakeRefusedException(IntakeError.CONCURRENT_MODIFICATION);
        }
        support.requireGate(state);
        support.requireVersion(state, command.expectedVersion());
        List<String> ending = withThatOfTheResult(state, shown);
        for (String proofId : ending) {
            lockWaits.boundWait();
            proofs.lockById(proofId);
        }
        support.lockUndecidedCases(state.rowIds());
        LandlordParty party = records.lock(LandlordPartyId.of(shown.owner().id())).orElseThrow();
        List<OwnerProof> held = proofs.findByIds(ending);
        requireCorrectable(held.stream().filter(proof -> proof.getId().equals(shown.getId())).findFirst().orElseThrow(), party,
                command.landlordVersion());

        // After the last lock, so what another command stored before this one ended earlier than the correction
        Instant now = IntakeCommandSupport.now();
        for (OwnerProof proof : held) {
            proof.corrected(now);
            proofs.save(proof);
        }
        OwnerProof evidence = store(state, typedWithPhone.apply(party.getPhone()), party, actor, now);
        records.evidenceCorrected(party, evidence, actor.userId(), now);
        if (state.currentOrNull().getStatus() == IntakeStatus.COMPLETED) {
            lockWaits.boundWait();
            ownerships.unverifyOwner(PropertyId.of(state.currentOrNull().getResultPropertyId()), party.getId(),
                    IntakeCommandSupport.today(now));
        }
        return assembler.block(evaluator.read(lead, now), actor, now);
    }

    /** Until it is restored a result can name older evidence: other leads read the stop of its home there. In the order of ids. */
    private List<String> withThatOfTheResult(IntakeState state, OwnerProof shown) {
        Optional<String> named = Optional.of(state.currentOrNull()).filter(row -> row.getStatus() == IntakeStatus.COMPLETED)
                .flatMap(row -> proofs.findById(row.getProofId())).filter(OwnerProof::isPaper).map(OwnerProof::getId);
        return Stream.concat(Stream.of(shown.getId()), named.stream()).distinct().sorted().toList();
    }

    /** As both are once the record is held: a stop of everything on another lead ends evidence without a lock on this one. */
    private static void requireCorrectable(OwnerProof evidence, LandlordParty party, long landlordVersion) {
        if (!evidence.inForce() || !evidence.accepted() || !evidence.sameCounter(party.getStops())) {
            throw new IntakeRefusedException(IntakeError.INTAKE_STATE);
        }
        if (party.getVersion() != landlordVersion) {
            throw new IntakeRefusedException(IntakeError.CONCURRENT_MODIFICATION);
        }
        // After a release nobody could check the new evidence
        if (party.getPhone() == null) {
            throw new IntakeRefusedException(IntakeError.LANDLORD_RECHECK_PENDING);
        }
    }

    /** What stood on the row ends first, flushed, because a row has one proof in force; a completed row keeps its status. */
    private OwnerProof store(IntakeState state, Typed typed, LandlordParty party, IntakeActor actor, Instant now) {
        InventoryIntake row = support.settle(state, now);
        support.voidWork(row.getId(), now);
        if (row.getStatus() == IntakeStatus.OWNER_CONFIRMED || row.getStatus() == IntakeStatus.CASE_OPEN) {
            support.closeUndecidedCases(row.getId());
            row.backToDraft(now);
        }
        PaperEvidence evidence = new PaperEvidence(party.getId().getValue(), party.getStops(), typed.documentType(),
                typed.documentDate(), typed.fileReference(), typed.fullName(), typed.phone(), actor.userId(), now, null, List.of(),
                null, null, null, null, null, null, null);
        ProofBinding binding = new ProofBinding(row.getLeadId(), row.getIntentCycle(), row.getSourceChecklistId(),
                row.scopeHash());
        OwnerProof recorded = OwnerProof.recorded(ulidGenerator.generateId(), row.getId(), binding, evidence);
        proofs.save(recorded);
        row.awaitOwner(now);
        intakes.update(row);
        return recorded;
    }

    /** The refusal goes out even when its row cannot be stored: one line then says so, without an id. */
    private void logRefusal(String leadId, IntakeActor actor, Outcome outcome) {
        String action = outcome.refusalOrNull().error() == IntakeError.LANDLORD_NOT_OF_RESULT ? "LANDLORD_NOT_OF_RESULT"
                : "LANDLORD_PHONE_REFUSED";
        try {
            commands.run(LandlordAttemptChecks.LOG_ROW, () -> {
                trail.recordLandlordAccess(actor.userId(), leadId, outcome.intakeIdOrNull(), outcome.partyIdOrNull(), action,
                        IntakeCommandSupport.now());
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("The access log row {} was not stored: {}", action, e.getClass().getSimpleName());
        }
    }

    /** Carries a refusal that leaves a log row out of its transaction, which it rolls back; it reaches nobody else. */
    private static final class RecordingRefusedException extends RuntimeException {

        private final transient Outcome outcome;

        private RecordingRefusedException(Outcome outcome) {
            super(null, null, false, false);
            this.outcome = outcome;
        }
    }

    /** What was typed, in its stored form. */
    private record Typed(String fullName, String phone, PaperDocumentType documentType, LocalDate documentDate,
                         String fileReference, Long expectedVersion) {

        @Override
        public String toString() {
            return "Typed[" + expectedVersion + "]";
        }
    }

    /**
     * @param refusalOrNull a refusal that leaves a log row; the transaction it came from is rolled back
     * @param partyIdOrNull the record of the lead's result, when the refusal is about it
     */
    private record Outcome(IntakeBlockView blockOrNull, IntakeRefusedException refusalOrNull, String intakeIdOrNull,
                           String partyIdOrNull) {

        static Outcome recorded(IntakeBlockView block) {
            return new Outcome(block, null, null, null);
        }

        static Outcome refused(IntakeRefusedException refusal, IntakeState state, LandlordPartyId partyOrNull) {
            return new Outcome(null, refusal, state.currentOrNull().getId(), partyOrNull == null ? null : partyOrNull.getValue());
        }
    }
}
