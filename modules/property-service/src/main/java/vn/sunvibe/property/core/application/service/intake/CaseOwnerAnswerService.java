package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.application.command.CaseOwnerAnswerCommand;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.usecase.intake.CaseOwnerAnswerUseCase;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseView;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy.Rule;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Use Case Implementation - answers about the two owners of a decided case (property-create paper-owner spec 4.10, 7.1,
 * PL-36, PL-37). It takes the locks of a decision, then those of the landlord records.
 */
@Service
@RequiredArgsConstructor
public class CaseOwnerAnswerService implements CaseOwnerAnswerUseCase {

    private final CommandTransaction commands;
    private final LockWaitPort lockWaits;
    private final DuplicateCaseDomainRepository cases;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final IntakeEvaluator evaluator;
    private final IntakeCommandSupport support;
    private final CaseAnswerChecks checks;
    private final CaseAnswerSteps steps;
    private final InventoryCaseAssembler views;

    @Override
    public InventoryCaseView answer(String caseId, IntakeActor actor, CaseOwnerAnswerCommand command) {
        String basis = LandlordText.basis(command.basis());
        return checks.loggingDenials(actor,
                () -> commands.run("case owner answer", () -> answerLocked(caseId, actor, command, basis)));
    }

    private InventoryCaseView answerLocked(String caseId, IntakeActor actor, CaseOwnerAnswerCommand command, String basis) {
        DuplicateCase scalar = cases.findById(caseId).orElseThrow(() -> refused(IntakeError.NOT_FOUND));
        List<IntakeLead> locked = steps.lockSides(scalar, actor);
        checks.requireNotWorked(scalar, actor, true);
        checks.requireIndependent(scalar, actor);
        lockWaits.boundWait();
        DuplicateCase item = cases.lockById(caseId).orElseThrow(() -> refused(IntakeError.NOT_FOUND));
        // After the last lock of a row that evidence hangs on, so what ended before this answer has an earlier time
        Instant now = IntakeCommandSupport.now();
        if (command.expectedVersion() != item.getVersion()) {
            throw refused(IntakeError.CONCURRENT_MODIFICATION);
        }
        if (!item.decidedAs(CaseOutcome.SAME_ASSET)) {
            throw refused(IntakeError.INTAKE_STATE);
        }
        steps.lockUndecidedCases(locked);
        checks.lockRecords(item);
        checks.requireIndependent(item, actor);

        InventoryIntake waiting = rowOf(CasePolicy.waitingIntake(item));
        CaseFacts facts = evaluator.answerFacts(item);
        OwnerProof about = evidence(waiting, facts, command);
        requireAllowed(CaseOwnerAnswerPolicy.ruleFor(command.answer(), actor.userId(), facts,
                evaluator.pairsHolding(waiting), about, proofs.findInForce(waiting.getId()).orElse(null)));
        OwnerRef other = CaseOwnerAnswerPolicy.otherOwner(facts, about.owner()).orElseThrow();
        CaseOwnerAnswer corrected = CaseOwnerAnswerPolicy.standing(facts, about.owner()).orElse(null);

        steps.endEvidence(item, steps.store(item, about, other, command.answer(), basis, actor.userId(), now), corrected);
        item.answered();
        cases.update(item);
        locked.forEach(lead -> support.settle(evaluator.read(lead, now), now));
        return views.view(item, actor);
    }

    /** The evidence the caller read, if both sides still go by what they saw. */
    private OwnerProof evidence(InventoryIntake waiting, CaseFacts facts, CaseOwnerAnswerCommand command) {
        OwnerProof about = proofs.findOnLead(waiting.getLeadId(), command.proofId())
                .filter(proof -> proof.getIntakeId().equals(waiting.getId()) && proof.getOwnerCheck() == OwnerCheckState.DONE)
                .orElseThrow(() -> refused(IntakeError.NOT_FOUND));
        boolean latest = CaseOwnerAnswerPolicy.latestAcceptance(facts, about.owner())
                .filter(proof -> proof.getId().equals(about.getId())).isPresent();
        if (!latest || !Objects.equals(command.otherProofIdOrNull(), evaluator.otherProof(facts).orElse(null))) {
            throw refused(IntakeError.CONCURRENT_MODIFICATION);
        }
        return about;
    }

    private static void requireAllowed(Rule rule) {
        if (rule == Rule.NO_QUESTION) {
            throw refused(IntakeError.INTAKE_STATE);
        }
        if (rule == Rule.BY_ITS_AUTHOR) {
            throw refused(IntakeError.CASE_NOT_ALLOWED);
        }
    }

    private InventoryIntake rowOf(String intakeId) {
        return intakes.findById(intakeId).orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }

    private static IntakeRefusedException refused(IntakeError error) {
        return new IntakeRefusedException(error);
    }
}
