package vn.sunvibe.auth.core.application.usecase.staff;

import java.util.Set;

/**
 * The manager accounts that may act now (property-create paper-owner spec 4.6, 7.5). Published for property-service: the
 * app module adapts it to that module's port, so the modules do not depend on each other.
 * <p>
 * Viewer-less (ADR-009; ViewerlessReadArchTest): only an adapter in {@code vn.sunvibe.integration} calls it, for a contact
 * change or a release of a landlord whose caller property-service has already checked. Never over HTTP.
 */
public interface ActiveManagerAccountUseCase {

    /**
     * Ids of the accounts that may sign in (not locked, terminated or deleted), are not soft-deleted and hold
     * SALES_MANAGER, ADMIN or SUPER_ADMIN; at most 500, once each, unmodifiable.
     */
    Set<String> activeManagers();
}
