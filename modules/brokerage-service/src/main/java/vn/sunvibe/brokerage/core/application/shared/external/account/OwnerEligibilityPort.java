package vn.sunvibe.brokerage.core.application.shared.external.account;

import java.util.Collection;
import java.util.Set;

/**
 * Which landlords of a set of homes hold no staff role (brokerage-agreement BR-4), owned by auth-service; the adapter lives
 * in the app module (ADR-009). One set read, joining the caller's transaction; nothing is written. Whether an account may
 * sign in is asked of one caller at a time, through {@link OwnerAccountPort#eligibleOwner}, and never of a set.
 */
public interface OwnerEligibilityPort {

    /**
     * The ids of those accounts that exist and hold no staff role, whether they can sign in or not; an id with no account
     * is left out, as {@link OwnerAccountPort#nonStaffAccount} refuses it. The id of a landlord record is never asked about.
     */
    Set<String> nonStaffAccounts(Collection<String> userIds);
}
