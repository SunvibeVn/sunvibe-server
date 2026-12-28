package vn.sunvibe.property.core.application.usecase.intake;

import vn.sunvibe.property.core.application.command.LandlordContactChangeCommand;

/**
 * Use Case Interface - what a manager does about the contact of a landlord whose evidence was accepted (property-create BR-29).
 * Each command names accepted evidence of the lead and answers what {@link LandlordReadUseCase} would, with its access log row.
 */
public interface LandlordContactUseCase {

    /** The new name or phone waits until somebody independent has checked it; every home of the landlord pauses until then. */
    LandlordView change(String leadId, IntakeActor actor, LandlordContactChangeCommand command);
}
