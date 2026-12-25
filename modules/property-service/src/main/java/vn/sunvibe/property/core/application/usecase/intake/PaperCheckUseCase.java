package vn.sunvibe.property.core.application.usecase.intake;

import vn.sunvibe.property.core.application.command.PaperCancellationCommand;
import vn.sunvibe.property.core.application.command.PaperCheckCommand;
import vn.sunvibe.property.core.application.command.PaperRefusalCommand;

/**
 * Use Case - an independent checker decides about a landlord's paper (property-create paper-owner spec 4.4, 5.2). Whoever
 * worked on the lead, on its evidence or on the contact is refused, and the refusal leaves an access log row.
 */
public interface PaperCheckUseCase {

    /** The landlord said yes on the phone or in person: the evidence counts from now on. */
    IntakeBlockView accept(String leadId, IntakeActor actor, PaperCheckCommand command);

    /** The evidence is over; a reason that counts is given once by a person on a lead. */
    IntakeBlockView refuse(String leadId, IntakeActor actor, PaperRefusalCommand command);

    /** The acceptance named the wrong person: it never counts again. Only before the intake is completed. */
    IntakeBlockView cancel(String leadId, IntakeActor actor, PaperCancellationCommand command);
}
