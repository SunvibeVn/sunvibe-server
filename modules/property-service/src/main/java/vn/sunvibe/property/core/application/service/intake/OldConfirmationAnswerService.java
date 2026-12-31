package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.application.command.OldConfirmationAnswerCommand;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.service.intake.AccountConfirmationChecks.OfLead;
import vn.sunvibe.property.core.application.service.intake.PaperCheckSteps.Held;
import vn.sunvibe.property.core.application.service.intake.PaperCheckSteps.Opened;
import vn.sunvibe.property.core.application.service.intake.PaperCheckSteps.Outcome;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.application.usecase.intake.OldConfirmationAnswerUseCase;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.policy.intake.OldConfirmationPolicy;
import vn.sunvibe.property.core.domain.policy.intake.OldConfirmationPolicy.AnswerInput;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.LeadPhone;
import vn.sunvibe.property.core.domain.repository.OldConfirmationAnswerDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Use Case Implementation - the landlord's answer about old confirmations (property-create paper-owner spec 4.7, 6, PL-49). It
 * takes the locks of a refusal of evidence and writes one row: no proof, no version, no event and no notice changes with it. No
 * surrounding transaction on purpose: the access log row of a caller who may not answer is written in a second one, after the
 * command has ended.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OldConfirmationAnswerService implements OldConfirmationAnswerUseCase {

    private final CommandTransaction commands;
    private final PaperCheckSteps steps;
    private final AccountConfirmationChecks confirmations;
    private final LandlordRecordChecks recordChecks;
    private final LandlordAttemptChecks attempts;
    private final IntakeEvaluator evaluator;
    private final IntakeBlockAssembler assembler;
    private final OldConfirmationAnswerDomainRepository answers;
    private final IdGenerator<Long> snowflakeGenerator;

    @Override
    public IntakeBlockView answer(String leadId, IntakeActor actor, OldConfirmationAnswerCommand command) {
        String basis = LandlordText.basis(command.basis());
        AnswerInput input = stated(command);
        Outcome outcome = commands.run("answer about old confirmations",
                () -> answerLocked(leadId, actor, command, input, basis));
        if (outcome.refusalOrNull() == null) {
            return outcome.blockOrNull();
        }
        logDenial(leadId, actor, outcome.evidenceOrNull());
        throw outcome.refusalOrNull();
    }

    private static AnswerInput stated(OldConfirmationAnswerCommand command) {
        if (!OldConfirmationPolicy.QUESTION_VERSION.equals(command.questionVersion())) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, List.of("questionVersion"));
        }
        Instant contactedAt = command.contactedAtOrNull();
        AnswerInput input = new AnswerInput(command.answer(), command.methodOrNull(),
                contactedAt == null ? null : contactedAt.truncatedTo(ChronoUnit.MICROS),
                command.numbersUsedOrNull() == null ? null : Set.copyOf(command.numbersUsedOrNull()), command.leadSentBy());
        List<String> misfits = OldConfirmationPolicy.misfits(input);
        if (!misfits.isEmpty()) {
            throw new IntakeRefusedException(IntakeError.VALIDATION_FAILED, misfits);
        }
        return input;
    }

    private Outcome answerLocked(String leadId, IntakeActor actor, OldConfirmationAnswerCommand command, AnswerInput input,
                                 String basis) {
        Opened opened = steps.open(leadId, actor, command.proofId());
        Instant now = opened.now();
        Optional<Outcome> keptOut = keptOut(actor, opened);
        if (keptOut.isPresent()) {
            return keptOut.get();
        }
        Held held = steps.hold(opened.state(), opened.proof());
        keptOut = keptOut(actor, opened);
        if (keptOut.isPresent()) {
            return keptOut.get();
        }
        OfLead ofLead = confirmations.read(leadId);
        IntakeError nothingToStore = input.answer() == OldConfirmationReply.AGREED
                ? confirmations.whyNoYes(opened.state(), held.proof(), held.party(), ofLead)
                : confirmations.canBeUndone(ofLead) ? null : IntakeError.INTAKE_STATE;
        if (nothingToStore != null) {
            throw new IntakeRefusedException(nothingToStore);
        }
        if (input.answer() != OldConfirmationReply.IN_DOUBT) {
            requireEnough(input, leadId, held, ofLead, now);
        }
        answers.insert(new OldConfirmationAnswer(snowflakeGenerator.generateId(), leadId, held.proof().getId(), input.answer(),
                command.confirmedBy(), input.contactedAtOrNull(), input.methodOrNull(),
                input.numbersUsedOrNull() == null ? List.of() : List.copyOf(input.numbersUsedOrNull()), input.leadSentBy(),
                OldConfirmationPolicy.QUESTION_VERSION, basis, actor.userId(), now));
        return Outcome.done(assembler.block(evaluator.read(opened.state().lead(), now), actor, now));
    }

    /** As every checker of the evidence, and with no part in the lead's latest evidence on paper either. */
    private Optional<Outcome> keptOut(IntakeActor actor, Opened opened) {
        return steps.keptOut(actor, opened).or(() -> confirmations.mayAnswer(actor, opened.state().lead(), opened.proof())
                ? Optional.empty() : Optional.of(steps.denied(opened, IntakeError.OWNER_CHECK_NOT_ALLOWED)));
    }

    private void requireEnough(AnswerInput input, String leadId, Held held, OfLead ofLead, Instant now) {
        LeadPhone leadPhone = recordChecks.leadPhone(leadId, held.party());
        List<String> missing = OldConfirmationPolicy.violations(input, leadPhone, now,
                confirmations.callAfterOrNull(ofLead, held.party()), ofLead.managerChecked());
        if (!missing.isEmpty() || OldConfirmationPolicy.restsOnUnknownPhone(input, leadPhone)) {
            throw new IntakeRefusedException(IntakeError.PAPER_CHECK_INCOMPLETE, missing);
        }
    }

    /** The refusal goes out even when its row cannot be stored: one line then says so, without an id. */
    private void logDenial(String leadId, IntakeActor actor, OwnerProof evidenceOrNull) {
        if (evidenceOrNull == null) {
            return;
        }
        try {
            commands.run(LandlordAttemptChecks.LOG_ROW, () -> {
                attempts.logDenial(actor.userId(), leadId, evidenceOrNull, IntakeCommandSupport.now());
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("The access log row {} was not stored: {}", LandlordAttemptChecks.CHECK_DENIED, e.getClass().getSimpleName());
        }
    }
}
