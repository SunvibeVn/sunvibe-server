package vn.sunvibe.brokerage.core.testsupport;

import vn.sunvibe.brokerage.core.application.shared.external.account.OwnerAccountPort;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The owner standing of each user (not eligible and a staff account unless set); each read, whichever of the two questions
 * it asks, is recorded into the shared call list as {@code "account <user>"}.
 */
public final class RecordingOwnerAccountPort implements OwnerAccountPort {

    private final List<String> calls;
    private final Set<String> eligible = new HashSet<>();
    private final Set<String> nonStaff = new HashSet<>();

    public RecordingOwnerAccountPort(List<String> calls) {
        this.calls = calls;
    }

    /** Both answers at once: true for an account that may sign in and is not staff, false for a staff account. */
    public RecordingOwnerAccountPort answer(String userId, boolean answer) {
        set(eligible, userId, answer);
        set(nonStaff, userId, answer);
        return this;
    }

    /** An account that holds no staff role and cannot sign in: locked, terminated or deleted. */
    public RecordingOwnerAccountPort cannotSignIn(String userId) {
        set(eligible, userId, false);
        set(nonStaff, userId, true);
        return this;
    }

    @Override
    public boolean eligibleOwner(String userId) {
        calls.add("account " + userId);
        return eligible.contains(userId);
    }

    @Override
    public boolean nonStaffAccount(String userId) {
        calls.add("account " + userId);
        return nonStaff.contains(userId);
    }

    private static void set(Set<String> accounts, String userId, boolean member) {
        if (member) {
            accounts.add(userId);
        } else {
            accounts.remove(userId);
        }
    }
}
