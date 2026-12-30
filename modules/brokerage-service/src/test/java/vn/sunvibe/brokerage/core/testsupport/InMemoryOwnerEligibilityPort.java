package vn.sunvibe.brokerage.core.testsupport;

import vn.sunvibe.brokerage.core.application.shared.external.account.OwnerEligibilityPort;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** The accounts of a set that hold no staff role (none unless set eligible); every call is recorded with its ids. */
public final class InMemoryOwnerEligibilityPort implements OwnerEligibilityPort {

    private final Set<String> eligible = new HashSet<>();
    private final List<String> calls = new ArrayList<>();
    private RuntimeException failure;

    public InMemoryOwnerEligibilityPort eligible(String userId) {
        eligible.add(userId);
        return this;
    }

    public InMemoryOwnerEligibilityPort notEligible(String userId) {
        eligible.remove(userId);
        return this;
    }

    /** Every call from now on throws this failure, as a failing read of auth-service does. */
    public InMemoryOwnerEligibilityPort failWith(RuntimeException failure) {
        this.failure = failure;
        return this;
    }

    @Override
    public Set<String> nonStaffAccounts(Collection<String> userIds) {
        calls.add("nonStaffAccounts " + List.copyOf(userIds));
        if (failure != null) {
            throw failure;
        }
        return userIds.stream().filter(eligible::contains).collect(Collectors.toUnmodifiableSet());
    }

    /** The calls made so far, as "nonStaffAccounts [ids]", in order. */
    public List<String> calls() {
        return List.copyOf(calls);
    }
}
