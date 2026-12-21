package vn.sunvibe.listing.core.domain.model.photo;

import vn.sunvibe.listing.core.domain.model.listing.RevisionContent;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Aggregate - ListingPhoto (listing-publish US-3 AC-2, BR-5; E06-S11 spec 3.5, 5.1): one photo of a listing, with who
 * took it, when, what it shows and the uploader's three statements, and how far its upload has come. What was recorded
 * at the create never changes. The upload is claimed by one request at a time under a token; the holder of the current
 * token hands the bytes in, once.
 *
 * <p>The use cases check their answers before they call; a refused move is a defect or a lost race and throws
 * {@link IllegalStateException}. The invariants are the CHECKs of {@code listing_photos}.
 */
public final class ListingPhoto {

    /** listing-publish E06-S11 spec 3.5: a content upload starts within 60 minutes of the create. */
    public static final Duration UPLOAD_WINDOW = Duration.ofMinutes(60);
    /** listing-publish E06-S11 spec 3.5: a claim holds the photo for 15 minutes. */
    public static final Duration CLAIM_TIME = Duration.ofMinutes(15);
    /** listing-publish E06-S11 spec 4.1: 20 MiB, the limit of a survey photo too. */
    public static final long MAX_SIZE_BYTES = 20L * 1024 * 1024;

    private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");

    private final String id;
    private final String listingId;
    private final String uploadedBy;
    private final String uploadKey;
    private final String photographerId;
    private final LocalDate capturedOn;
    private final SpaceLabel spaceLabel;
    private final String captionOrNull;
    private final boolean takenAtUnit;
    private final boolean unitUnoccupied;
    private final boolean takenWhilePermitted;
    private final long sizeBytes;
    private final String contentSha256;
    private final Instant createdAt;
    private final Instant uploadDeadline;
    private PhotoStatus status;
    private String claimTokenOrNull;
    private Instant claimedUntilOrNull;
    private Instant receivedAtOrNull;
    private String quarantineKeyOrNull;

    private ListingPhoto(String id, String listingId, String uploadedBy, String uploadKey, String photographerId,
                         LocalDate capturedOn, SpaceLabel spaceLabel, String captionOrNull, boolean takenAtUnit,
                         boolean unitUnoccupied, boolean takenWhilePermitted, long sizeBytes, String contentSha256,
                         PhotoStatus status, Instant createdAt, Instant uploadDeadline, String claimTokenOrNull,
                         Instant claimedUntilOrNull, Instant receivedAtOrNull, String quarantineKeyOrNull) {
        if (isBlank(id) || isBlank(listingId) || isBlank(uploadedBy) || isBlank(uploadKey) || isBlank(photographerId)) {
            throw new IllegalArgumentException("a photo needs its id, listing, uploader, upload key and photographer");
        }
        if (capturedOn == null || spaceLabel == null || status == null || createdAt == null || uploadDeadline == null) {
            throw new IllegalArgumentException("a photo needs its capture date, label, status and times");
        }
        if (captionOrNull != null && (captionOrNull.isEmpty() || !RevisionContent.captionStorable(captionOrNull))) {
            throw new IllegalArgumentException("a photo's caption is stored only in its checked form");
        }
        if (!takenAtUnit || !unitUnoccupied || !takenWhilePermitted) {
            throw new IllegalArgumentException("a photo is recorded only with its three statements made");
        }
        if (sizeBytes < 1 || sizeBytes > MAX_SIZE_BYTES || contentSha256 == null
                || !SHA256.matcher(contentSha256).matches()) {
            throw new IllegalArgumentException("a photo needs a size of 1 byte to 20 MiB and its SHA-256");
        }
        boolean received = status == PhotoStatus.RECEIVED;
        if ((claimTokenOrNull == null) != (claimedUntilOrNull == null) || received && claimTokenOrNull != null) {
            throw new IllegalArgumentException("a claim has a token and an end, and a received photo has none");
        }
        if (received != (receivedAtOrNull != null) || received != (quarantineKeyOrNull != null)) {
            throw new IllegalArgumentException("a received photo, and only one, has its receipt time and key");
        }
        this.id = id;
        this.listingId = listingId;
        this.uploadedBy = uploadedBy;
        this.uploadKey = uploadKey;
        this.photographerId = photographerId;
        this.capturedOn = capturedOn;
        this.spaceLabel = spaceLabel;
        this.captionOrNull = captionOrNull;
        this.takenAtUnit = takenAtUnit;
        this.unitUnoccupied = unitUnoccupied;
        this.takenWhilePermitted = takenWhilePermitted;
        this.sizeBytes = sizeBytes;
        this.contentSha256 = contentSha256;
        this.status = status;
        this.createdAt = createdAt;
        this.uploadDeadline = uploadDeadline;
        this.claimTokenOrNull = claimTokenOrNull;
        this.claimedUntilOrNull = claimedUntilOrNull;
        this.receivedAtOrNull = receivedAtOrNull;
        this.quarantineKeyOrNull = quarantineKeyOrNull;
    }

    /** A new photo whose bytes are still to come, from checked details; its upload may start for 60 minutes. */
    public static ListingPhoto create(String id, String listingId, String uploadedBy, String uploadKey,
                                      String photographerId, LocalDate capturedOn, SpaceLabel spaceLabel,
                                      String captionOrNull, boolean takenAtUnit, boolean unitUnoccupied,
                                      boolean takenWhilePermitted, long sizeBytes, String contentSha256, Instant now) {
        return new ListingPhoto(id, listingId, uploadedBy, uploadKey, photographerId, capturedOn, spaceLabel,
                captionOrNull, takenAtUnit, unitUnoccupied, takenWhilePermitted, sizeBytes, contentSha256,
                PhotoStatus.AWAITING_CONTENT, now, now.plus(UPLOAD_WINDOW), null, null, null, null);
    }

    /** Load from database (reconstruct). */
    public static ListingPhoto load(String id, String listingId, String uploadedBy, String uploadKey,
                                    String photographerId, LocalDate capturedOn, SpaceLabel spaceLabel,
                                    String captionOrNull, boolean takenAtUnit, boolean unitUnoccupied,
                                    boolean takenWhilePermitted, long sizeBytes, String contentSha256,
                                    PhotoStatus status, Instant createdAt, Instant uploadDeadline,
                                    String claimTokenOrNull, Instant claimedUntilOrNull, Instant receivedAtOrNull,
                                    String quarantineKeyOrNull) {
        return new ListingPhoto(id, listingId, uploadedBy, uploadKey, photographerId, capturedOn, spaceLabel,
                captionOrNull, takenAtUnit, unitUnoccupied, takenWhilePermitted, sizeBytes, contentSha256, status,
                createdAt, uploadDeadline, claimTokenOrNull, claimedUntilOrNull, receivedAtOrNull, quarantineKeyOrNull);
    }

    /**
     * Whether the photo counts as one of its revision's photos: received, or its upload may still start or is running.
     * {@code countLive} and {@code findDraftPhotos} of the repositories hold the same rule in SQL.
     */
    public boolean isLive(Instant now) {
        return status == PhotoStatus.RECEIVED || !isPastDeadline(now) || hasLiveClaim(now);
    }

    /** Never received, and it cannot be any more: past the deadline without a running upload. */
    public boolean isExpired(Instant now) {
        return !isLive(now);
    }

    /** Whether the time to start the content upload is over. */
    public boolean isPastDeadline(Instant now) {
        return !now.isBefore(uploadDeadline);
    }

    /** Whether a content upload holds the photo now. */
    public boolean hasLiveClaim(Instant now) {
        return claimedUntilOrNull != null && now.isBefore(claimedUntilOrNull);
    }

    /** One content upload takes the photo; a claim that has ended is replaced. */
    public void claim(String token, Instant now) {
        if (isBlank(token)) {
            throw new IllegalArgumentException("a claim needs its token");
        }
        if (status != PhotoStatus.AWAITING_CONTENT || isPastDeadline(now) || hasLiveClaim(now)) {
            throw new IllegalStateException("the photo takes no content upload now");
        }
        claimTokenOrNull = token;
        claimedUntilOrNull = now.plus(CLAIM_TIME);
    }

    /** The holder of the current token hands in the stored bytes; an ended claim nobody replaced still counts. */
    public void receive(String token, Instant receivedAt, String quarantineKey) {
        if (status != PhotoStatus.AWAITING_CONTENT || !holdsClaim(token)) {
            throw new IllegalStateException("only the current content upload receives the photo");
        }
        if (receivedAt == null || isBlank(quarantineKey)) {
            throw new IllegalArgumentException("a received photo needs its receipt time and key");
        }
        status = PhotoStatus.RECEIVED;
        receivedAtOrNull = receivedAt;
        quarantineKeyOrNull = quarantineKey;
        claimTokenOrNull = null;
        claimedUntilOrNull = null;
    }

    /** The upload of that token gives the photo back; another token changes nothing. */
    public void release(String token) {
        if (holdsClaim(token)) {
            claimTokenOrNull = null;
            claimedUntilOrNull = null;
        }
    }

    /** Whether the token is the one of the photo's latest claim, ended or not. */
    public boolean holdsClaim(String token) {
        return token != null && token.equals(claimTokenOrNull);
    }

    /** Whether a create with the same upload key asks for exactly this photo (E06-S11 spec 4.2 check 10). */
    public boolean sameRequest(String listingId, String photographerId, LocalDate capturedOn, SpaceLabel spaceLabel,
                               String captionOrNull, boolean takenAtUnit, boolean unitUnoccupied,
                               boolean takenWhilePermitted, long sizeBytes, String contentSha256) {
        return this.listingId.equals(listingId) && this.photographerId.equals(photographerId)
                && this.capturedOn.equals(capturedOn) && this.spaceLabel == spaceLabel
                && Objects.equals(this.captionOrNull, captionOrNull) && this.takenAtUnit == takenAtUnit
                && this.unitUnoccupied == unitUnoccupied && this.takenWhilePermitted == takenWhilePermitted
                && this.sizeBytes == sizeBytes && this.contentSha256.equals(contentSha256);
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    public String id() {
        return id;
    }

    public String listingId() {
        return listingId;
    }

    public String uploadedBy() {
        return uploadedBy;
    }

    public String uploadKey() {
        return uploadKey;
    }

    public String photographerId() {
        return photographerId;
    }

    public LocalDate capturedOn() {
        return capturedOn;
    }

    public SpaceLabel spaceLabel() {
        return spaceLabel;
    }

    public String captionOrNull() {
        return captionOrNull;
    }

    public boolean takenAtUnit() {
        return takenAtUnit;
    }

    public boolean unitUnoccupied() {
        return unitUnoccupied;
    }

    public boolean takenWhilePermitted() {
        return takenWhilePermitted;
    }

    public long sizeBytes() {
        return sizeBytes;
    }

    public String contentSha256() {
        return contentSha256;
    }

    public PhotoStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant uploadDeadline() {
        return uploadDeadline;
    }

    public String claimTokenOrNull() {
        return claimTokenOrNull;
    }

    public Instant claimedUntilOrNull() {
        return claimedUntilOrNull;
    }

    public Instant receivedAtOrNull() {
        return receivedAtOrNull;
    }

    public String quarantineKeyOrNull() {
        return quarantineKeyOrNull;
    }

    /** listing-publish E06-S11 S11-AC-7: the ids only; a caption never reaches a log through this text. */
    @Override
    public String toString() {
        return "ListingPhoto[id=" + id + ", listingId=" + listingId + ", status=" + status + "]";
    }
}
