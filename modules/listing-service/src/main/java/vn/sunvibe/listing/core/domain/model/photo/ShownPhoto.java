package vn.sunvibe.listing.core.domain.model.photo;

import java.time.LocalDate;

/**
 * One photo as a page shows it (listing-publish BR-5; E06-S14 spec 3.1). {@code ref} is how its reader names it: the
 * photo's id for staff, the random name of its public copy for the public.
 */
public record ShownPhoto(String ref, SpaceLabel label, boolean cover, String captionOrNull, LocalDate capturedOn) {

    public ShownPhoto {
        if (ref == null || label == null || capturedOn == null) {
            throw new IllegalArgumentException("a shown photo has its reference, its space and its day");
        }
    }

    public ShownPhoto withCover(boolean chosen) {
        return new ShownPhoto(ref, label, chosen, captionOrNull, capturedOn);
    }

    /** Neither a caption nor the name of a public copy reaches a log through this text (SV-388 item 4). */
    @Override
    public String toString() {
        return "ShownPhoto[label=" + label + ", cover=" + cover + "]";
    }
}
