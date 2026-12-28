package vn.sunvibe.property.core.application.usecase.intake;

import vn.sunvibe.property.core.application.command.LandlordContactChangeCommand;
import vn.sunvibe.property.core.application.command.LandlordPhoneReleaseCommand;

/**
 * Use Case Interface - what a manager does about the contact of a landlord whose evidence was accepted (property-create BR-29).
 * Each command names accepted evidence of the lead and answers what {@link LandlordReadUseCase} would, with its access log row.
 */
public interface LandlordContactUseCase {

    /** The new name or phone waits until somebody independent has checked it; every home of the landlord pauses until then. */
    LandlordView change(String leadId, IntakeActor actor, LandlordContactChangeCommand command);

    /**
     * The phone is free for another landlord, and what waited for a check goes with it; every home pauses until a new contact was
     * checked. The own phone of a lead that is the released one, or that nobody can say anything about, counts no more.
     */
    LandlordView release(String leadId, IntakeActor actor, LandlordPhoneReleaseCommand command);
}
