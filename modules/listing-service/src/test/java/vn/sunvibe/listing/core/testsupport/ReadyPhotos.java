package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.media.common.VariantKind;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * READY photos of one listing and their live public copies, put into the in-memory repositories as if earlier commands had
 * written them (listing-publish E06-S14). Photo {@code n} was taken on day n of November 2026, has a caption of its own and
 * stands at place n of its revisions; its public copy is {@link #imageId}.
 */
public final class ReadyPhotos {

    public static final Instant CREATED = Instant.parse("2026-11-28T02:00:00Z");
    public static final int PREVIEW_WIDTH = 1_600;
    public static final int THUMBNAIL_WIDTH = 400;

    private final String listingId;
    private final InMemoryListingPhotoRepository photos;
    private final InMemoryListingPhotoCopyRepository copies;

    public ReadyPhotos(String listingId, InMemoryListingPhotoRepository photos,
                       InMemoryListingPhotoCopyRepository copies) {
        this.listingId = listingId;
        this.photos = photos;
        this.copies = copies;
    }

    public static String photoId(int number) {
        return PhotoFixtures.photoId(number);
    }

    public static String imageId(int number) {
        return String.format("%032x", number);
    }

    public static String caption(int number) {
        return "Ảnh số " + number;
    }

    public static LocalDate capturedOn(int number) {
        return LocalDate.of(2026, 11, number);
    }

    public static int previewHeight(int number) {
        return 1_000 + number;
    }

    public static int thumbnailHeight(int number) {
        return 200 + number;
    }

    /** The photo in the revision; the same photo may be in more than one. */
    public void in(int revisionNo, int number, SpaceLabel label, boolean cover) {
        RevisionPhotoEntry entry = new RevisionPhotoEntry(listingId, revisionNo, photoId(number), CREATED, null, null,
                number, cover);
        if (photos.stored(photoId(number)).isPresent()) {
            photos.put(photos.stored(photoId(number)).orElseThrow(), entry);
            return;
        }
        photos.put(ListingPhoto.load(photoId(number), listingId, PhotoFixtures.SALE, PhotoFixtures.uploadKey(number),
                PhotoFixtures.SALE, capturedOn(number), label, caption(number), true, true, true, PhotoFixtures.SIZE,
                PhotoFixtures.SHA256, PhotoStatus.RECEIVED, CREATED, CREATED.plus(ListingPhoto.UPLOAD_WINDOW), null, null,
                CREATED.plusSeconds(60), photoId(number) + "/T" + number, null, null), entry);
        photos.finishReady(photoId(number), CREATED.plusSeconds(180), variants(number));
    }

    /** The live public copies of those photos, each with its image row of the revision. */
    public void live(int revisionNo, int... numbers) {
        List<String> imageIds = Arrays.stream(numbers).mapToObj(ReadyPhotos::imageId).toList();
        for (int number : numbers) {
            copies.put(new PhotoCopy(imageId(number), photoId(number), listingId, PhotoCopyState.LIVE, 1, CREATED,
                    "lease-" + number, CREATED.plusSeconds(120), CREATED.plusSeconds(20), null, null, 0), null);
        }
        copies.linkImages(listingId, revisionNo, imageIds);
    }

    /** The file the private store holds of the photo in that size, as its row describes it. */
    public static byte[] file(int number, VariantKind kind) {
        byte[] content = new byte[(kind == VariantKind.PREVIEW ? 200_000 : 20_000) + number];
        Arrays.fill(content, (byte) number);
        return content;
    }

    public static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<ListingPhotoVariant> variants(int number) {
        byte[] preview = file(number, VariantKind.PREVIEW);
        byte[] thumbnail = file(number, VariantKind.THUMBNAIL);
        return List.of(
                new ListingPhotoVariant(VariantKind.PREVIEW, 1, sha256(preview), preview.length, PREVIEW_WIDTH,
                        previewHeight(number), "1.0", CREATED),
                new ListingPhotoVariant(VariantKind.THUMBNAIL, 1, sha256(thumbnail), thumbnail.length, THUMBNAIL_WIDTH,
                        thumbnailHeight(number), "1.0", CREATED),
                new ListingPhotoVariant(VariantKind.FULL, 1, String.format("%064x", number), 900_000L + number, 2_400,
                        1_500 + number, "1.0", CREATED));
    }
}
