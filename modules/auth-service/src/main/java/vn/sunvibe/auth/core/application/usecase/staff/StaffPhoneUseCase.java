package vn.sunvibe.auth.core.application.usecase.staff;

import java.util.Map;
import java.util.Set;

/**
 * Which phones belong to staff accounts (property-create BR-24; paper-owner spec 7.5). Published for property-service: the
 * app module adapts it to that module's port, so the modules do not depend on each other.
 * <p>
 * Viewer-less (ADR-009; ViewerlessReadArchTest): only an adapter in {@code vn.sunvibe.integration} calls it, for a landlord
 * command of property-service that has already checked its caller, or by a readiness read, also an anonymous one, that
 * shows none of these values. Never over HTTP, and no phone reaches a log or a message.
 */
public interface StaffPhoneUseCase {

    /** The most phones one call takes. */
    int MAX_PHONES = 250;

    /**
     * For every phone asked, whether an account that is not soft-deleted and holds a role of {@code RoleName.STAFF} has it,
     * whatever the account's status. A phone kept only as a legacy username, in any typed form, counts too. One statement;
     * none for an empty set.
     *
     * @param phones +84 and 9 digits each
     * @throws IllegalArgumentException for more than {@link #MAX_PHONES} or a value that is not +84 and 9 digits, before any
     *                                  read; the message holds no value
     */
    Map<String, Boolean> staffPhones(Set<String> phones);
}
