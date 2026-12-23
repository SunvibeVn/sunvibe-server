package vn.sunvibe.listing.core.domain.policy.photo;

import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;

import java.time.Instant;

/**
 * Which of a revision's memberships not removed are its photos (listing-publish BR-5; E06-S13 spec 5.3): the photo list,
 * both sides of the live difference and the photos a return names all ask this one rule.
 */
public final class RevisionPhotoPolicy {

    private RevisionPhotoPolicy() {
    }

    /**
     * A Draft has its live photos: one whose bytes never came leaves it when its time is over. From the submission on
     * only the photos whose bytes arrived belong to the revision (E06-S11 spec 4.5, E06-S12 spec 3.6).
     */
    public static boolean belongs(RevisionStatus status, ListingPhoto photo, Instant now) {
        return status == RevisionStatus.DRAFT ? photo.isLive(now) : photo.hasContent();
    }
}
