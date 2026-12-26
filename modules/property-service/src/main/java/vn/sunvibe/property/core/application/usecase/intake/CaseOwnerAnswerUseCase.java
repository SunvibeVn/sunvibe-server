package vn.sunvibe.property.core.application.usecase.intake;

import vn.sunvibe.property.core.application.command.CaseOwnerAnswerCommand;

/**
 * Use Case - a manager says whether the two owners of a decided case are one person, or corrects what another one said
 * (property-create paper-owner spec 4.10, 5.2). Whoever had a part in a side, in its evidence or in a landlord's contact is
 * refused, and the refusal leaves an access log row.
 */
public interface CaseOwnerAnswerUseCase {

    /** The answer is stored beside the case; it can end the evidence of the intake that waits. */
    InventoryCaseView answer(String caseId, IntakeActor actor, CaseOwnerAnswerCommand command);
}
