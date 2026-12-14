package vn.sunvibe.listing.core.application.shared.external.security;

/**
 * Port - the keyed hashes a report keeps instead of the caller's address and browser (listing-detail E07-S2 spec
 * E07S2-D4): HMAC-SHA256 as 64 lower-case hex characters, under inputs of their own so they cannot be linked to another
 * module's hashes. The raw values are never stored or logged.
 */
public interface ListingReportHashPort {

    /** The hash of the raw remote address, as the server saw it. */
    String hashAddress(String address);

    /** The hash of the {@code User-Agent} header, or null when the request has none. */
    String hashUserAgent(String userAgentOrNull);
}
