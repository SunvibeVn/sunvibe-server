package vn.sunvibe.property.core.application.usecase.intake;

import vn.sunvibe.property.core.application.command.OldConfirmationAnswerCommand;

/**
 * Use Case - an independent checker stores what the landlord on paper says about the accounts that once confirmed the lead
 * (property-create paper-owner spec 4.7, 7.1, PL-49). Whoever may not check the evidence, or the lead's latest one, is refused, and
 * the refusal leaves an access log row.
 */
public interface OldConfirmationAnswerUseCase {

    /**
     * One answer for all of those accounts: a yes ends what they can still stop on this lead, a no or a doubt gives it back. The
     * block is the one of before; what was stored shows in the check context alone.
     */
    IntakeBlockView answer(String leadId, IntakeActor actor, OldConfirmationAnswerCommand command);
}
