package vn.sunvibe.property.core.application.shared.external.lead;

import java.util.Optional;

/**
 * What a landlord check needs to know about a lead's phone, owned by acquisition-service; the adapter lives in the app
 * module (ADR-009). It joins the caller's transaction.
 */
public interface LeadPhonePort {

    /**
     * Whether this phone is the lead's, and whether the lead's phone is a staff phone. Empty when the lead has no answer:
     * an accept refuses then, a release marks the lead (property-create paper-owner spec 4.6, 7.5, PL-23). The lead's
     * phone itself is never answered. A failing read reaches the caller as its exception.
     *
     * @param phoneOrNull +84 and 9 digits; null is no lead's phone
     */
    Optional<LeadPhoneFacts> facts(String leadId, String phoneOrNull);
}
