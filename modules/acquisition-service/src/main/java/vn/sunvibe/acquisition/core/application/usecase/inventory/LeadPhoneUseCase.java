package vn.sunvibe.acquisition.core.application.usecase.inventory;

import java.util.Optional;

/**
 * Use Case - LeadPhoneUseCase
 * <p>
 * The phone of a lead, for the comparison a landlord check needs (property-create paper-owner spec 7.5, ADR-009). It
 * writes nothing and takes no lock.
 * <p>
 * Viewer-less (ViewerlessReadArchTest): only an adapter in {@code vn.sunvibe.integration} calls it, for a check or a
 * contact command of a landlord whose caller property-service has already checked. The adapter compares the phone and
 * never hands it on: not to property-service, not over HTTP, not to a log.
 */
public interface LeadPhoneUseCase {

    /**
     * The phone of the lead, +84 and 9 digits; empty for an unknown lead, an id that is not a ULID or a stored value of
     * another form, so that one odd row cannot make every release of a landlord's phone fail.
     */
    Optional<LeadPhoneView> phoneOf(String leadId);
}
