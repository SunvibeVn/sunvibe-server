package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.security.ListingReportHashPort;

import java.util.ArrayList;
import java.util.List;

/**
 * Fixed hashes for the service tests: {@code "a" x 64} for an address, {@code "b" x 64} for a user agent (null for
 * none), each call recorded in order.
 */
public class RecordingListingReportHashPort implements ListingReportHashPort {

    public static final String ADDRESS_HASH = "a".repeat(64);
    public static final String USER_AGENT_HASH = "b".repeat(64);

    private final List<String> addresses = new ArrayList<>();
    private final List<String> userAgents = new ArrayList<>();

    @Override
    public String hashAddress(String address) {
        addresses.add(address);
        return ADDRESS_HASH;
    }

    @Override
    public String hashUserAgent(String userAgentOrNull) {
        userAgents.add(userAgentOrNull);
        return userAgentOrNull == null ? null : USER_AGENT_HASH;
    }

    /** The addresses hashed, in order. */
    public List<String> addresses() {
        return List.copyOf(addresses);
    }

    /** The user agents hashed, in order (a null entry for a call without one). */
    public List<String> userAgents() {
        return new ArrayList<>(userAgents);
    }
}
