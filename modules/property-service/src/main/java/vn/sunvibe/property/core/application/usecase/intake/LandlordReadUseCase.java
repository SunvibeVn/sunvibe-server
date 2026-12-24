package vn.sunvibe.property.core.application.usecase.intake;

/** Use Case Interface - the landlord of a lead's evidence on paper, for staff who can see the lead (property-create US-11). */
public interface LandlordReadUseCase {

    /** Writes a row of the access log with the record it showed, or without one. */
    LandlordView read(String leadId, IntakeActor actor, String proofIdOrNull);
}
