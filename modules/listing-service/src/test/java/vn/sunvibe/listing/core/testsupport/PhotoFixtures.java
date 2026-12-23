package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.ListingPhotoSettings;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** A listing, its agreement's answers and its photos for the listing-publish E06-S11 service tests. */
public final class PhotoFixtures {

    public static final String LISTING = "01JLISTING0000000000000001";
    public static final String OTHER_LISTING = "01JLISTING0000000000000002";
    public static final String AGREEMENT = "01AGREEMENT";
    public static final String UNIT = "01UNIT";
    public static final String SALE = "01SALE";
    public static final long VERSION = 3L;
    public static final ListingViewer SALE_VIEWER = new ListingViewer(SALE, Set.of("ROLE_SALE"));
    public static final ListingViewer OTHER_SALE = new ListingViewer("01OTHERSALE", Set.of("ROLE_SALE"));
    public static final long SIZE = 1_234L;
    public static final String SHA256 = "a".repeat(64);
    public static final LocalDate CAPTURED_ON = LocalDate.parse("2026-11-01");

    private PhotoFixtures() {
    }

    /** Images are served, as every committed profile has it. */
    public static ListingPhotoSettings settings(boolean uploadEnabled) {
        return settings(uploadEnabled, true);
    }

    public static ListingPhotoSettings settings(boolean uploadEnabled, boolean servingEnabled) {
        return new ListingPhotoSettings(uploadEnabled, servingEnabled, ListingPhotoSettings.StoreKind.NONE, null, null,
                new ListingPhotoSettings.S3(null, "auto", null, null, null, null), 1);
    }

    public static Listing listing(String listingId, ListingState state, ListingRevision... revisions) {
        return Listing.load(listingId, RevisionFixtures.CODE, UNIT, TransactionType.LONG_TERM_RENT, AGREEMENT, state,
                SALE, RevisionFixtures.CREATED, RevisionFixtures.CREATED, VERSION, List.of(revisions));
    }

    public static AgreementStandingFacts standing(boolean ended, String assigneeId) {
        return new AgreementStandingFacts(AGREEMENT, UNIT, TransactionType.LONG_TERM_RENT.code(), ended, assigneeId);
    }

    /** E05's answer under its share lock; the photo flags are the review's. */
    public static AdvertisingAnswerFacts answer() {
        return new AdvertisingAnswerFacts(UNIT, AGREEMENT, false, true, List.of());
    }

    public static AdvertisingReviewFacts review(boolean interior, boolean exterior) {
        return new AdvertisingReviewFacts(UNIT, AGREEMENT, false, true, List.of(), null, interior, exterior, null, null,
                null);
    }

    public static String photoId(int number) {
        return "01JPHOTO" + String.format("%018d", number);
    }

    public static String uploadKey(int number) {
        return "01JUPLOAD" + String.format("%017d", number);
    }

    /** A photo of {@link #LISTING} by {@link #SALE}, of the bedroom, whose bytes are still to come. */
    public static ListingPhoto awaiting(int number, Instant createdAt) {
        return photo(number, SALE, CAPTURED_ON, SpaceLabel.BEDROOM, createdAt, null, null);
    }

    /** {@link #awaiting} held by one content upload until the instant. */
    public static ListingPhoto claimed(int number, Instant createdAt, String token, Instant claimedUntil) {
        return photo(number, SALE, CAPTURED_ON, SpaceLabel.BEDROOM, createdAt, token, claimedUntil);
    }

    public static ListingPhoto photo(int number, String uploadedBy, LocalDate capturedOn, SpaceLabel label,
                                     Instant createdAt, String claimTokenOrNull, Instant claimedUntilOrNull) {
        return ListingPhoto.load(photoId(number), LISTING, uploadedBy, uploadKey(number), SALE, capturedOn, label, null,
                true, true, true, SIZE, SHA256, PhotoStatus.AWAITING_CONTENT, createdAt,
                createdAt.plus(ListingPhoto.UPLOAD_WINDOW), claimTokenOrNull, claimedUntilOrNull, null, null, null, null);
    }

    /** {@link #awaiting} whose bytes came one minute after the create. */
    public static ListingPhoto received(int number, Instant createdAt) {
        return ListingPhoto.load(photoId(number), LISTING, SALE, uploadKey(number), SALE, CAPTURED_ON,
                SpaceLabel.BEDROOM, null, true, true, true, SIZE, SHA256, PhotoStatus.RECEIVED, createdAt,
                createdAt.plus(ListingPhoto.UPLOAD_WINDOW), null, null, createdAt.plusSeconds(60),
                photoId(number) + "/T" + number, null, null);
    }

    /** The file of {@link #received} as a received photo of {@link #OTHER_LISTING}. */
    public static ListingPhoto receivedElsewhere(int number, Instant createdAt) {
        return ListingPhoto.load(photoId(number), OTHER_LISTING, SALE, uploadKey(number), SALE, CAPTURED_ON,
                SpaceLabel.BEDROOM, null, true, true, true, SIZE, SHA256, PhotoStatus.RECEIVED, createdAt,
                createdAt.plus(ListingPhoto.UPLOAD_WINDOW), null, null, createdAt.plusSeconds(60),
                photoId(number) + "/T" + number, null, null);
    }

    /** {@link #received} whose processing ended two minutes after the receipt. */
    public static ListingPhoto finished(int number, PhotoStatus status, PhotoRejectionReason reasonOrNull,
                                        Instant createdAt) {
        return ListingPhoto.load(photoId(number), LISTING, SALE, uploadKey(number), SALE, CAPTURED_ON,
                SpaceLabel.BEDROOM, null, true, true, true, SIZE, SHA256, status, createdAt,
                createdAt.plus(ListingPhoto.UPLOAD_WINDOW), null, null, createdAt.plusSeconds(60),
                photoId(number) + "/T" + number, reasonOrNull, createdAt.plusSeconds(180));
    }

    /** The photo's membership of revision 1, added when the photo was created. */
    public static RevisionPhotoEntry member(ListingPhoto photo) {
        return RevisionPhotoEntry.added(photo.listingId(), 1, photo.id(), photo.createdAt());
    }

    /** {@link #member} taken out one second later. */
    public static RevisionPhotoEntry removedMember(ListingPhoto photo) {
        return new RevisionPhotoEntry(photo.listingId(), 1, photo.id(), photo.createdAt(),
                photo.createdAt().plusSeconds(1), SALE);
    }
}
