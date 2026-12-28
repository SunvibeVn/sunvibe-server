package vn.sunvibe.property.core.application.usecase.intake;

/** Use Case Interface - what an independent manager reads before calling or meeting a landlord (property-create BR-26). */
public interface PaperCheckContextUseCase {

    /**
     * Writes a row of the access log with the landlord record it showed; a caller who may not check this lead gets a refusal,
     * which leaves a row too when the lead has evidence on paper.
     *
     * @param proofIdOrNull the evidence of this lead to show, which waits or was accepted and not cancelled; null for the one that
     *                      waits, else the latest acceptance
     */
    PaperCheckContext read(String leadId, IntakeActor actor, String proofIdOrNull);
}
