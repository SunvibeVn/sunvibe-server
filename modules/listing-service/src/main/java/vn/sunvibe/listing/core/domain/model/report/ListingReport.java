package vn.sunvibe.listing.core.domain.model.report;

import java.time.Instant;
import java.util.regex.Pattern;

/**
 * One visitor's report of a listing (listing-detail BR-11, US-8; E07-S2 spec 5.1, E07S2-D6, D18): what was reported,
 * of which listing and live revision, by which hashed address, and when. Its content is private (listing BR-13); this
 * slice only stores it, so the aggregate has no {@code load}.
 *
 * <p>The service builds it only from checked values, so a broken invariant is a programming error and throws
 * {@link IllegalArgumentException}, never a caller's 400 (plan E07S2-P9).
 */
public final class ListingReport {

    // HMAC-SHA256 in lower-case hex (E07S2-D4), as the hashes CHECK of listing_reports requires.
    private static final Pattern HASH = Pattern.compile("^[0-9a-f]{64}$");

    private final String id;
    private final String listingId;
    private final Integer liveRevisionNoOrNull;
    private final ListingReportContent content;
    private final String ipHash;
    private final String userAgentHashOrNull;
    private final Instant createdAt;

    private ListingReport(String id, String listingId, Integer liveRevisionNoOrNull, ListingReportContent content,
                          String ipHash, String userAgentHashOrNull, Instant createdAt) {
        if (id == null || id.isBlank() || listingId == null || listingId.isBlank()) {
            throw new IllegalArgumentException("a report needs its id and listing");
        }
        if (liveRevisionNoOrNull != null && liveRevisionNoOrNull < 1) {
            throw new IllegalArgumentException("a report names a live revision numbered from 1, or none");
        }
        if (content == null || createdAt == null) {
            throw new IllegalArgumentException("a report needs its content and time");
        }
        if (ipHash == null || !HASH.matcher(ipHash).matches()) {
            throw new IllegalArgumentException("a report needs the hash of its address");
        }
        if (userAgentHashOrNull != null
                && (content.consentOrNull() == null || !HASH.matcher(userAgentHashOrNull).matches())) {
            // E07S2-D9: the browser is kept only as evidence of a consent
            throw new IllegalArgumentException("a user agent hash is kept only with a consent, in the hash form");
        }
        this.id = id;
        this.listingId = listingId;
        this.liveRevisionNoOrNull = liveRevisionNoOrNull;
        this.content = content;
        this.ipHash = ipHash;
        this.userAgentHashOrNull = userAgentHashOrNull;
        this.createdAt = createdAt;
    }

    /**
     * A new report.
     *
     * @param id                   its ULID
     * @param listingId            the reported listing
     * @param liveRevisionNoOrNull the listing's live revision when reported, or null when it had none
     * @param content              the checked content
     * @param ipHash               the hash of the caller's address, always kept (E07S2-D6)
     * @param userAgentHashOrNull  the hash of the caller's browser, only with a consent and a {@code User-Agent}
     * @param createdAt            the report's time, to the microsecond
     */
    public static ListingReport create(String id, String listingId, Integer liveRevisionNoOrNull,
                                       ListingReportContent content, String ipHash, String userAgentHashOrNull,
                                       Instant createdAt) {
        return new ListingReport(id, listingId, liveRevisionNoOrNull, content, ipHash, userAgentHashOrNull, createdAt);
    }

    public String id() {
        return id;
    }

    public String listingId() {
        return listingId;
    }

    public Integer liveRevisionNoOrNull() {
        return liveRevisionNoOrNull;
    }

    public ListingReportContent content() {
        return content;
    }

    public String ipHash() {
        return ipHash;
    }

    public String userAgentHashOrNull() {
        return userAgentHashOrNull;
    }

    public Instant createdAt() {
        return createdAt;
    }

    /** Where the report came from: only the public page in this slice. */
    public ListingReportSource source() {
        return ListingReportSource.PAGE;
    }
}
