package vn.sunvibe.property.core.application.usecase.intake;

import vn.sunvibe.property.core.application.command.LandlordCorrectionCommand;
import vn.sunvibe.property.core.application.command.LandlordEvidenceCommand;

/**
 * Use Case Interface - what the paper of a landlord without an account says, as the assignee records it and as a manager
 * corrects it once it was accepted (property-create US-11, BR-29).
 */
public interface LandlordEvidenceUseCase {

    /**
     * The evidence waits for a check afterwards and opens nothing by itself. The answer is the same whether the phone is known
     * or new (US-11 AC-4).
     */
    IntakeBlockView record(String leadId, IntakeActor actor, LandlordEvidenceCommand command);

    /**
     * Accepted evidence was typed wrong: it ends, and new evidence of the same landlord waits for a check by somebody else. The
     * home of the lead's result stops for every lead until then; other homes of the landlord go on.
     */
    IntakeBlockView correct(String leadId, IntakeActor actor, LandlordCorrectionCommand command);
}
