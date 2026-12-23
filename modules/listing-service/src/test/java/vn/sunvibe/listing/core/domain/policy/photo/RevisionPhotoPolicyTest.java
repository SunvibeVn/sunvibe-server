package vn.sunvibe.listing.core.domain.policy.photo;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.testsupport.PhotoFixtures;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which photos a revision has (listing-publish BR-5; E06-S13 spec 5.3): one rule for every reader. */
class RevisionPhotoPolicyTest {

    private static final Instant CREATED = Instant.parse("2026-12-22T08:00:00Z");
    private static final Instant BEFORE_DEADLINE = CREATED.plusSeconds(1_800);
    private static final Instant PAST_DEADLINE = CREATED.plus(ListingPhoto.UPLOAD_WINDOW);

    private final ListingPhoto awaiting = PhotoFixtures.awaiting(1, CREATED);
    private final ListingPhoto uploading = PhotoFixtures.claimed(2, CREATED, "T2", PAST_DEADLINE.plusSeconds(60));
    private final ListingPhoto received = PhotoFixtures.received(3, CREATED);
    private final ListingPhoto rejected = PhotoFixtures.finished(4, PhotoStatus.REJECTED,
            PhotoRejectionReason.values()[0], CREATED);

    @Test
    void belongs_draft_livePhotosOnly() {
        assertTrue(RevisionPhotoPolicy.belongs(RevisionStatus.DRAFT, awaiting, BEFORE_DEADLINE), "may still come");
        assertFalse(RevisionPhotoPolicy.belongs(RevisionStatus.DRAFT, awaiting, PAST_DEADLINE), "expired");
        assertTrue(RevisionPhotoPolicy.belongs(RevisionStatus.DRAFT, uploading, PAST_DEADLINE), "its upload runs");
        assertTrue(RevisionPhotoPolicy.belongs(RevisionStatus.DRAFT, received, PAST_DEADLINE), "received");
        assertTrue(RevisionPhotoPolicy.belongs(RevisionStatus.DRAFT, rejected, PAST_DEADLINE), "refused");
    }

    /** From the submission on an expired record without bytes is no photo of the revision, nor is one still to come. */
    @ParameterizedTest
    @EnumSource(value = RevisionStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "DRAFT")
    void belongs_everyOtherStatus_photosWithContent(RevisionStatus status) {
        assertFalse(RevisionPhotoPolicy.belongs(status, awaiting, BEFORE_DEADLINE), "no bytes yet");
        assertFalse(RevisionPhotoPolicy.belongs(status, awaiting, PAST_DEADLINE), "expired");
        assertFalse(RevisionPhotoPolicy.belongs(status, uploading, BEFORE_DEADLINE), "its upload runs");
        assertTrue(RevisionPhotoPolicy.belongs(status, received, PAST_DEADLINE), "received");
        assertTrue(RevisionPhotoPolicy.belongs(status, rejected, PAST_DEADLINE), "refused");
    }
}
