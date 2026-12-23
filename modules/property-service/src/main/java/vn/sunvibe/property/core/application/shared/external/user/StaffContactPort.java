package vn.sunvibe.property.core.application.shared.external.user;

import java.util.Map;
import java.util.Set;

/**
 * Whether phones belong to staff accounts, owned by auth-service; the adapter lives in the app module (ADR-009). A
 * landlord record never holds the phone of a staff member (property-create BR-24). It joins the caller's transaction.
 */
public interface StaffContactPort {

    /** The most phones one call takes; a caller with more splits its set. */
    int MAX_PHONES = 250;

    /**
     * Every phone asked, true when it is a staff phone or the provider left it out (property-create BR-24). Phones are +84
     * and 9 digits. A failing read reaches the caller as its exception.
     *
     * @throws IllegalArgumentException for more than {@link #MAX_PHONES} or a value of another form, a null included; the
     *                                  message holds no value
     */
    Map<String, Boolean> standings(Set<String> phones);
}
