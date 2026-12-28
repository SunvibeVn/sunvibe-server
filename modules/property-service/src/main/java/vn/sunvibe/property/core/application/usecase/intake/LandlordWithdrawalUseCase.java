package vn.sunvibe.property.core.application.usecase.intake;

import vn.sunvibe.property.core.application.command.LandlordWithdrawalCommand;

/**
 * Use Case Interface - what a landlord ends, as staff record it on a lead (property-create paper-owner spec 4.7, BR-30). It is
 * stored whatever the path, the gate or the switches say, and as often as it is said.
 */
public interface LandlordWithdrawalUseCase {

    LandlordWithdrawalResult withdraw(String leadId, IntakeActor actor, LandlordWithdrawalCommand command);
}
