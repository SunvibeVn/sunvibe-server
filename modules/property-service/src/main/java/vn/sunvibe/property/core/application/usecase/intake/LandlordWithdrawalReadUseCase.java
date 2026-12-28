package vn.sunvibe.property.core.application.usecase.intake;

/** Use Case Interface - what staff read before they record a withdrawal on a lead (property-create paper-owner spec 7.1). */
public interface LandlordWithdrawalReadUseCase {

    /** @param proofIdOrNull for a manager: another accepted evidence of the lead than the latest one */
    LandlordWithdrawalsView read(String leadId, IntakeActor actor, String proofIdOrNull);
}
