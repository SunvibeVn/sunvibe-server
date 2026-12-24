package vn.sunvibe.property.core.application.shared.external.user;

import java.util.Set;

/**
 * Who may still check a landlord, owned by auth-service; the adapter lives in the app module (ADR-009). It joins the
 * caller's transaction.
 */
public interface CheckerDirectoryPort {

    /**
     * Ids of the accounts that may check a landlord now; empty reads as nobody left (property-create paper-owner spec 4.6).
     * Unmodifiable. A failing read reaches the caller as its exception.
     */
    Set<String> activeCheckers();
}
