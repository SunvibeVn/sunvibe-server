package vn.sunvibe.auth.core.application.usecase.staff;

import java.util.List;

/**
 * The accounts that count as active Sunvibe staff: they may sign in and hold a staff role (auth-roles BR-7). Published
 * for listing's photographers (listing-publish E06-S11 spec 5.7): the app module adapts it to listing-service's port, so
 * the modules do not depend on each other.
 * <p>
 * Callable only by listing's already-authorized photo operations; the names reach HTTP only through listing's
 * photographers endpoint, for the Sale in charge of the listing, and never reach a log.
 */
public interface ActiveStaffAccountUseCase {

    /**
     * True if the account exists (not soft-deleted), may sign in (not locked, terminated or deleted) and holds a role of
     * {@code RoleName.STAFF}. An unknown, soft-deleted, blank or null id gives false and never throws.
     */
    boolean isActiveStaff(String userId);

    /**
     * Every account for which {@link #isActiveStaff} is true, once each, sorted by full name (Vietnamese collation,
     * accents ignored) then user id. At most 500 accounts: the first 500 in that order.
     */
    List<ActiveStaffAccount> listActiveStaff();
}
