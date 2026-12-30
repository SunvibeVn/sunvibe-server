package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.application.command.PaperCancellationCommand;
import vn.sunvibe.property.core.application.command.PaperCheckCommand;
import vn.sunvibe.property.core.application.command.PaperRefusalCommand;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.service.intake.LandlordReturnChecks.StoppedHomes;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.application.usecase.intake.PaperCheckUseCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy;
import vn.sunvibe.property.core.domain.policy.party.LandlordReturnPolicy;
import vn.sunvibe.property.core.domain.policy.party.LandlordReturnPolicy.Statement;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.CheckInput;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Use Case Implementation - what a checker decides about evidence on paper (property-create paper-owner spec 4.4, 5.2, 6). The
 * locks are taken in the order lead, intakes, evidence, undecided cases, landlord record. No surrounding transaction on
 * purpose: a refusal that leaves an access log row writes it in a second one, after the command has ended. Nobody is told
 * anything, and no intake event makes a checker somebody who worked the lead.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaperCheckService implements PaperCheckUseCase {

    private static final String DOCUMENT_TYPE_FIELD = "documentType";
    private static final String PHONE_FIELD = "phone";
    private static final String REASON_FIELD = "reason";

    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;
    private final IntakeCommandSupport support;
    private final IntakeEvaluator evaluator;
    private final IntakeBlockAssembler assembler;
    private final LandlordCheckerChecks checkers;
    private final LandlordRecordChecks recordChecks;
    private final LandlordStopChecks stops;
    private final LandlordReturnChecks returns;
    private final LandlordRecordSteps recordSteps;
    private final CaseAnswerSteps caseAnswers;
    private final LandlordAttemptChecks attempts;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;

    @Override
    public IntakeBlockView accept(String leadId, IntakeActor actor, PaperCheckCommand command) {
        String basis = LandlordText.basis(command.basis());
        CheckInput input = LandlordRecordChecks.stated(command.method(), command.contactedAt(), command.numbersUsed(),
                command.leadSentBy(), command.nameMatchesPaper(), command.questionVersion());
        return run("paper acceptance", leadId, actor, () -> acceptLocked(leadId, actor, command, input, basis));
    }

    @Override
    public IntakeBlockView refuse(String leadId, IntakeActor actor, PaperRefusalCommand command) {
        String basis = LandlordText.basis(command.basis());
        return run("paper refusal", leadId, actor, () -> refuseLocked(leadId, actor, command, basis));
    }

    @Override
    public IntakeBlockView cancel(String leadId, IntakeActor actor, PaperCancellationCommand command) {
        String basis = LandlordText.basis(command.basis());
        return run("paper cancellation", leadId, actor, () -> cancelLocked(leadId, actor, command, basis));
    }

    private IntakeBlockView run(String name, String leadId, IntakeActor actor, Supplier<Outcome> command) {
        Outcome outcome = commands.run(name, command);
        if (outcome.refusalOrNull() == null) {
            return outcome.blockOrNull();
        }
        logRefusal(leadId, actor, outcome);
        throw outcome.refusalOrNull();
    }

    private Outcome acceptLocked(String leadId, IntakeActor actor, PaperCheckCommand command, CheckInput input, String basis) {
        Opened opened = open(leadId, actor, command.proofId());
        Instant now = opened.now();
        Optional<Outcome> keptOut = keptOut(actor, opened);
        if (keptOut.isPresent()) {
            return keptOut.get();
        }
        IntakeState state = opened.state();
        if (state.currentOrNull() == null || !state.proofLive() || !state.proofOrNull().waitsForCheck()) {
            throw refused(IntakeError.INTAKE_STATE);
        }
        Held held = hold(state, state.proofOrNull());
        keptOut = keptOut(actor, opened);
        if (keptOut.isPresent()) {
            return keptOut.get();
        }
        OwnerProof proof = held.proof();
        LandlordParty party = held.party();
        if (!proof.waitsForCheck() || !proof.sameCounter(party.getStops())) {
            throw refused(IntakeError.INTAKE_STATE);
        }
        support.requireGate(state);
        if (!proof.getId().equals(command.proofId())) {
            throw refused(IntakeError.CONCURRENT_MODIFICATION);
        }
        support.requireVersion(state, command.expectedVersion());
        requireVersion(party, command.landlordVersion());
        if (proof.evidenceOrNull().documentType() == PaperDocumentType.AUTHORIZATION) {
            throw refused(IntakeError.PAPER_CHECK_INCOMPLETE, DOCUMENT_TYPE_FIELD);
        }
        if (party.getRecheckSince() != null) {
            throw refused(IntakeError.LANDLORD_RECHECK_PENDING);
        }
        if (recordChecks.phoneNotAccepted(party)) {
            return new Outcome(null, refused(IntakeError.LANDLORD_CONTACT_NOT_ACCEPTED, PHONE_FIELD), proof);
        }
        // Null after a release: nobody could have called the landlord on it. The phone of a correction was typed by nobody
        if (party.getPhone() == null || !party.getPhone().equals(proof.evidenceOrNull().typedPhoneOrNull())
                && !recordChecks.correction(proof) && !caseAnswers.binds(state, proof)) {
            throw refused(IntakeError.LANDLORD_PHONE_DIFFERS);
        }
        StoppedHomes stopped = returns.of(state, party);
        String homeOrNull = stopped.meantOrNull(command.stoppedPropertyCodeOrNull());
        List<String> aboutHome = LandlordReturnPolicy.violations(new Statement(stopped.ownHome(),
                command.stoppedPropertyCodeOrNull() != null, homeOrNull != null, command.stillWantsAdvertisingOrNull()));
        LandlordRecordChecks.requireEnough(input, recordChecks.leadPhone(leadId, party), now,
                stops.earliestAfter(state, proof).orElse(null), aboutHome);
        // Last, because it asks another module: what other leads built on the home would go on against the landlord's word
        if (Boolean.FALSE.equals(command.stillWantsAdvertisingOrNull()) && returns.agreementOpen(homeOrNull)) {
            throw refused(IntakeError.LANDLORD_AGREEMENT_OPEN);
        }
        store(state, held, input, basis, actor, now);
        return Outcome.done(assembler.block(evaluator.read(state.lead(), now), actor, now));
    }

    /** A completed row stays completed and keeps the evidence it was completed with. */
    private void store(IntakeState state, Held held, CheckInput input, String basis, IntakeActor actor, Instant now) {
        ContactCheck check = LandlordRecordChecks.asStored(input);
        InventoryIntake row = support.settle(state, now);
        recordSteps.accept(held.party(), held.proof(), basis, check, actor.userId(), now);
        held.proof().acceptEvidence(check, actor.userId(), basis, now);
        proofs.save(held.proof());
        row.confirmOwner(now);
        intakes.update(row);
    }

    /** The short guard list of spec 4.4: whatever became of the path, the gate or the row, wrong evidence can be refused. */
    private Outcome refuseLocked(String leadId, IntakeActor actor, PaperRefusalCommand command, String basis) {
        Opened opened = open(leadId, actor, command.proofId());
        Instant now = opened.now();
        Optional<Outcome> keptOut = keptOut(actor, opened);
        if (keptOut.isPresent()) {
            return keptOut.get();
        }
        Held held = hold(opened.state(), opened.proof());
        keptOut = keptOut(actor, opened);
        if (keptOut.isPresent()) {
            return keptOut.get();
        }
        OwnerProof proof = held.proof();
        if (!proof.waitsForCheck()) {
            throw refused(IntakeError.INTAKE_STATE);
        }
        InventoryIntake row = rowOf(opened.state(), proof);
        requireVersion(row, command.expectedVersion());
        if (PaperCheckPolicy.counts(command.reason())
                && PaperCheckPolicy.countingRefusalUsed(proofs.findByLeadId(leadId), actor.userId())) {
            throw refused(IntakeError.OWNER_CHECK_NOT_ALLOWED);
        }
        if (command.reason() == PaperRefusalReason.PHONE_OUTDATED && !phoneOutdated(opened.state(), proof, held.party())) {
            throw refused(IntakeError.PAPER_CHECK_INCOMPLETE, REASON_FIELD);
        }
        proof.refuseEvidence(command.reason(), command.leadSentBy(), actor.userId(), basis, now);
        proofs.save(proof);
        support.settle(opened.state(), now);
        support.letGo(row, now);
        recordSteps.discardUnused(Set.of(proof.owner().id()), leadId, actor.userId(), now);
        return Outcome.done(assembler.block(evaluator.read(opened.state().lead(), now), actor, now));
    }

    /**
     * Whether the typed phone is there and no longer the record's (property-create paper-owner spec 4.4): of one that was erased
     * nobody can say it, and an answer that binds the evidence takes the record's phone anyway (PL-40).
     */
    private boolean phoneOutdated(IntakeState state, OwnerProof proof, LandlordParty party) {
        String typed = proof.evidenceOrNull().typedPhoneOrNull();
        return typed != null && !typed.equals(party.getPhone()) && !caseAnswers.binds(state, proof);
    }

    private static InventoryIntake rowOf(IntakeState state, OwnerProof proof) {
        return state.rows().stream().filter(row -> row.getId().equals(proof.getIntakeId())).findFirst().orElseThrow();
    }

    private static void requireVersion(InventoryIntake row, long expected) {
        if (!CurrentRowPolicy.versionMatches(expected, row.getVersion())) {
            throw refused(IntakeError.CONCURRENT_MODIFICATION);
        }
    }

    /** Only while nothing was built with it: a completed row, on whatever lead, names what it was completed with for good. */
    private Outcome cancelLocked(String leadId, IntakeActor actor, PaperCancellationCommand command, String basis) {
        Opened opened = open(leadId, actor, command.proofId());
        Instant now = opened.now();
        Optional<Outcome> keptOut = keptOutOfCancelling(actor, opened);
        if (keptOut.isPresent()) {
            return keptOut.get();
        }
        Held held = hold(opened.state(), opened.proof());
        keptOut = keptOutOfCancelling(actor, opened);
        if (keptOut.isPresent()) {
            return keptOut.get();
        }
        OwnerProof proof = held.proof();
        InventoryIntake row = rowOf(opened.state(), proof);
        if (!proof.accepted() || row.getStatus() == IntakeStatus.COMPLETED || intakes.completedRowNames(proof.getId())) {
            throw refused(IntakeError.INTAKE_STATE);
        }
        requireVersion(row, command.expectedVersion());
        requireVersion(held.party(), command.landlordVersion());
        boolean stood = proof.inForce();
        proof.cancelAcceptance(actor.userId(), basis, now);
        proofs.save(proof);
        if (stood) {
            support.settle(opened.state(), now);
            support.letGo(row, now);
        }
        recordSteps.afterCancellation(held.party(), proof, basis, actor.userId(), now);
        recordSteps.discardUnused(Set.of(proof.owner().id()), leadId, actor.userId(), now);
        return Outcome.done(assembler.block(evaluator.read(opened.state().lead(), now), actor, now));
    }

    /**
     * What the commands open with: a lead the caller sees, and evidence on it. The time of the command is taken once the lead is
     * held, so evidence ends no earlier than the work that went before.
     */
    private Opened open(String leadId, IntakeActor actor, String proofId) {
        IntakeLead lead = support.lockVisibleLead(leadId, actor);
        Instant now = IntakeCommandSupport.now();
        IntakeState state = support.lockedState(lead, now);
        OwnerProof proof = proofs.findOnLead(leadId, proofId).orElseThrow(() -> refused(IntakeError.NOT_FOUND));
        return new Opened(state, proof, now);
    }

    /**
     * What a caller is answered who had a part in the lead, the evidence or its contact, or in a side of a ruled pair in which the
     * lead waits (PL-47); empty for everybody else. Asked before anything about the evidence is answered, and again once the
     * record is held: until then a command on another lead may end what verified a contact (spec 6.2).
     */
    private Optional<Outcome> keptOut(IntakeActor actor, Opened opened) {
        if (!checkers.mayCheck(actor, opened.state().lead(), opened.proof())) {
            return Optional.of(denied(opened, IntakeError.OWNER_CHECK_NOT_ALLOWED));
        }
        if (!opened.proof().isPaper()) {
            throw refused(IntakeError.OWNER_PATH_CLOSED);
        }
        return checkers.independentOfFirstSides(actor, opened.state().rows()) ? Optional.empty()
                : Optional.of(denied(opened, IntakeError.CASE_NOT_ALLOWED));
    }

    /** The same for a cancellation, which would undo what any decision that names the intake rests on (PL-17). */
    private Optional<Outcome> keptOutOfCancelling(IntakeActor actor, Opened opened) {
        return keptOut(actor, opened).or(() -> checkers.independentOfBothSides(actor, opened.proof().getIntakeId())
                ? Optional.empty() : Optional.of(denied(opened, IntakeError.CASE_NOT_ALLOWED)));
    }

    /** The evidence and the undecided cases, then the landlord record; what a command decides on is read once all are held. */
    private Held hold(IntakeState state, OwnerProof evidence) {
        lockWaits.boundWait();
        proofs.lockById(evidence.getId()).orElseThrow();
        support.lockUndecidedCases(state.rowIds());
        LandlordParty party = recordSteps.lock(LandlordPartyId.of(evidence.owner().id())).orElseThrow();
        return new Held(proofs.findById(evidence.getId()).orElseThrow(), party);
    }

    private static void requireVersion(LandlordParty party, long expected) {
        if (party.getVersion() != expected) {
            throw refused(IntakeError.CONCURRENT_MODIFICATION);
        }
    }

    /** The row names the evidence the caller tried to check, or on an account's proof the lead's latest evidence on paper. */
    private Outcome denied(Opened opened, IntakeError error) {
        OwnerProof tried = opened.proof();
        return new Outcome(null, refused(error), tried.isPaper() ? tried
                : proofs.latestPaperOnLead(opened.state().lead().leadId()).orElse(null));
    }

    /** The refusal goes out even when its row cannot be stored: one line then says so, without an id. */
    private void logRefusal(String leadId, IntakeActor actor, Outcome outcome) {
        OwnerProof evidence = outcome.evidenceOrNull();
        if (evidence == null) {
            return;
        }
        boolean staffPhone = outcome.refusalOrNull().error() == IntakeError.LANDLORD_CONTACT_NOT_ACCEPTED;
        try {
            commands.run(LandlordAttemptChecks.LOG_ROW, () -> {
                Instant now = IntakeCommandSupport.now();
                if (staffPhone) {
                    attempts.logRefusedPhone(actor.userId(), leadId, evidence, now);
                } else {
                    attempts.logDenial(actor.userId(), leadId, evidence, now);
                }
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("The access log row {} was not stored: {}", staffPhone ? LandlordAttemptChecks.PHONE_REFUSED
                    : LandlordAttemptChecks.CHECK_DENIED, e.getClass().getSimpleName());
        }
    }

    private static IntakeRefusedException refused(IntakeError error, String... fields) {
        return new IntakeRefusedException(error, List.of(fields));
    }

    private record Opened(IntakeState state, OwnerProof proof, Instant now) {
    }

    private record Held(OwnerProof proof, LandlordParty party) {
    }

    /**
     * @param refusalOrNull  a refusal that leaves an access log row; its transaction wrote nothing
     * @param evidenceOrNull what that row names; null when the lead never had evidence on paper, and then there is none
     */
    private record Outcome(IntakeBlockView blockOrNull, IntakeRefusedException refusalOrNull, OwnerProof evidenceOrNull) {

        static Outcome done(IntakeBlockView block) {
            return new Outcome(block, null, null);
        }
    }
}
