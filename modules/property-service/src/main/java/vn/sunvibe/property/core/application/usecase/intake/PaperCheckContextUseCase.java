package vn.sunvibe.property.core.application.usecase.intake;

/** Use Case Interface - what an independent manager reads before calling or meeting a landlord (property-create BR-26). */
public interface PaperCheckContextUseCase {

    /**
     * Writes a row of the access log with the landlord record it showed; a caller who may not check this lead gets a refusal,
     * which leaves a row too when the lead has evidence on paper.
     */
    PaperCheckContext read(String leadId, IntakeActor actor);
}
