package vn.sunvibe.auth.core.application.usecase.role;

/**
 * An account as a proof of ownership and a brokerage agreement read it (property-create intake D5-10, brokerage-agreement
 * BR-4). {@code signInLosses} counts every loss of sign-in, so a proof stays live only while the count it stored is the
 * current one; it is -1 for an account with no row.
 *
 * @param eligible        the account may sign in and holds no staff or admin role
 * @param nonStaffAccount the account has a row and holds no staff or admin role, whatever its status; a landlord is judged
 *                        by it, never a caller who signs in
 */
public record OwnerStanding(boolean eligible, boolean nonStaffAccount, int signInLosses) {
}
