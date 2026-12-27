package vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPhotoEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionPhotoEntity;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.shared.testsupport.StoredColumns;

/**
 * The rows of a listing's photo, column by column (SV-280): each value is one no other column of its type has, so two
 * columns swapped fail here, also when the way out and the way back swap the same two. The three statements about a
 * photo are the exception: a photo is recorded only with all three made, so those columns never differ.
 */
class ListingPhotoEntityMapperTest {

    private static final String SHA256 = "a".repeat(64);
    private static final LocalDate CAPTURED = LocalDate.of(2026, 11, 2);

    private final ListingPhotoEntityMapper mapper = new ListingPhotoEntityMapper();

    @Test
    void photo_withARunningUpload_keepsEachColumn() {
        assertPhoto(expected("id", "photo-1", "listing_id", "listing-1", "uploaded_by", "uploader-1",
                "upload_key", "upload-1", "photographer_id", "photographer-1", "captured_on", CAPTURED,
                "space_label", SpaceLabel.BALCONY, "caption", "caption-1", "taken_at_unit", true,
                "unit_unoccupied", true, "taken_while_permitted", true, "size_bytes", 4_096L, "content_sha256", SHA256,
                "status", PhotoStatus.AWAITING_CONTENT, "created_at", at(1), "upload_deadline", at(2),
                "claim_token", "token-1", "claimed_until", at(3)),
                photo(PhotoStatus.AWAITING_CONTENT, "token-1", at(3), null, null, null, null));
    }

    @Test
    void photo_rejected_keepsEachColumn() {
        assertPhoto(expected("id", "photo-1", "listing_id", "listing-1", "uploaded_by", "uploader-1",
                "upload_key", "upload-1", "photographer_id", "photographer-1", "captured_on", CAPTURED,
                "space_label", SpaceLabel.BALCONY, "caption", "caption-1", "taken_at_unit", true,
                "unit_unoccupied", true, "taken_while_permitted", true, "size_bytes", 4_096L, "content_sha256", SHA256,
                "status", PhotoStatus.REJECTED, "created_at", at(1), "upload_deadline", at(2), "received_at", at(4),
                "quarantine_key", "quarantine-1", "rejection_reason", PhotoRejectionReason.ANIMATED,
                "finished_at", at(5)),
                photo(PhotoStatus.REJECTED, null, null, at(4), "quarantine-1", PhotoRejectionReason.ANIMATED, at(5)));
    }

    /** Write only: the copies are read by queries of their own. */
    @Test
    void variant_writesEachColumnItsOwnValue() {
        assertEquals(expected("photo_id", "photo-1", "variant", VariantKind.PREVIEW, "attempt", 2, "sha256", SHA256,
                "size_bytes", 4_096L, "width", 1_600, "height", 900, "processor_version", "processor-1",
                "created_at", at(1)),
                StoredColumns.of(mapper.toEntity("photo-1", new ListingPhotoVariant(VariantKind.PREVIEW, 2, SHA256,
                        4_096L, 1_600, 900, "processor-1", at(1)))));
    }

    /** {@code not_accepted} belongs to a review, which writes it by a statement of its own. */
    @Test
    void photoOfARevision_keepsEachColumn() {
        Map<String, Object> columns = expected("listing_id", "listing-1", "revision_no", 9, "photo_id", "photo-1",
                "added_at", at(1), "removed_at", at(2), "removed_by", "remover-1", "position", 3, "is_cover", true,
                "not_accepted", false);
        ListingRevisionPhotoEntity row = mapper.toEntity(new RevisionPhotoEntry("listing-1", 9, "photo-1", at(1), at(2),
                "remover-1", 3, true));

        assertEquals(columns, StoredColumns.of(row));
        assertEquals(columns, StoredColumns.of(mapper.toEntity(mapper.toEntry(row))));
    }

    /** What the row holds after the way out, and that reading it and writing it again changes no column. */
    private void assertPhoto(Map<String, Object> columns, ListingPhoto stored) {
        ListingPhotoEntity row = mapper.toEntity(stored);

        assertEquals(columns, StoredColumns.of(row));
        assertEquals(columns, StoredColumns.of(mapper.toEntity(mapper.toPhoto(row))));
    }

    private static ListingPhoto photo(PhotoStatus status, String claimToken, Instant claimedUntil, Instant receivedAt,
                                      String quarantineKey, PhotoRejectionReason rejectionReason, Instant finishedAt) {
        return ListingPhoto.load("photo-1", "listing-1", "uploader-1", "upload-1", "photographer-1", CAPTURED,
                SpaceLabel.BALCONY, "caption-1", true, true, true, 4_096L, SHA256, status, at(1), at(2), claimToken,
                claimedUntil, receivedAt, quarantineKey, rejectionReason, finishedAt);
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
