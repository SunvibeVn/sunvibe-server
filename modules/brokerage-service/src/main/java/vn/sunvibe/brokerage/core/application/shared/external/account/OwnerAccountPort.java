package vn.sunvibe.brokerage.core.application.shared.external.account;

/**
 * Two questions about one account, owned by auth-service; the adapter lives in the app module (ADR-009) and joins the
 * caller's transaction. Neither stands for the other: an account that is locked has not become a staff account, and an
 * account that is not staff may still be locked.
 */
public interface OwnerAccountPort {

    /**
     * Asked about a signed-in caller only, before they read or answer their own agreements (brokerage-agreement US-2
     * AC-1): the account can sign in and holds no staff role.
     */
    boolean eligibleOwner(String userId);

    /**
     * Asked about the landlord of a home only (brokerage-agreement BR-4): the account exists and holds no staff role,
     * whether it can sign in or not. Property-service judges a locked or deleted account and answers with its own stop.
     * Never asked about a landlord record, which has no account, or about a landlord that is not known.
     */
    boolean nonStaffAccount(String userId);
}
