package vn.sunvibe.property.core.application.usecase.intake;

import vn.sunvibe.property.core.application.command.LandlordEvidenceCommand;

/** Use Case Interface - the assignee records what the paper of a landlord without an account says (property-create US-11). */
public interface LandlordEvidenceUseCase {

    /**
     * The evidence waits for a check afterwards and opens nothing by itself. The answer is the same whether the phone is known
     * or new (US-11 AC-4).
     */
    IntakeBlockView record(String leadId, IntakeActor actor, LandlordEvidenceCommand command);
}
