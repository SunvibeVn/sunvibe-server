package vn.sunvibe.property.core.application.usecase.intake;

import vn.sunvibe.property.core.application.command.LandlordContactChangeCommand;
import vn.sunvibe.property.core.application.command.LandlordContactCheckCommand;
import vn.sunvibe.property.core.application.command.LandlordLeadPhoneCommand;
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

    /**
     * For a checker who had no part in the landlord's record and did not release its phone: the own phone of this lead, which the
     * release had taken away, counts as an independent number again. The contact goes on waiting for its check.
     */
    LandlordView restoreLeadPhone(String leadId, IntakeActor actor, LandlordLeadPhoneCommand command);

    /**
     * For a checker who had no part in the landlord's record: they reached the landlord after the contact changed, and it is
     * verified from now on. Every home whose evidence still stands goes on. With STAFF_SENT_LEAD they only keep that staff sent
     * the lead.
     */
    LandlordView check(String leadId, IntakeActor actor, LandlordContactCheckCommand command);
}
