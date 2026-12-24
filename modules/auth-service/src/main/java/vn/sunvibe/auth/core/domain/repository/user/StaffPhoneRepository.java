package vn.sunvibe.auth.core.domain.repository.user;

import java.util.Set;

/**
 * The phones of accounts by the roles they hold now, read past the persistence context (property-create paper-owner spec
 * 7.5). One statement for the whole set; an empty input answers without one.
 */
public interface StaffPhoneRepository {

    /**
     * The phones among these that an account with one of these roles has, whatever its status; a soft-deleted account has
     * none. The account's phone is its key or, on a row without a key, the last nine digits of its username.
     *
     * @param phones +84 and 9 digits each
     */
    Set<String> findHeldByAnyRole(Set<String> phones, Set<String> roleNames);
}
