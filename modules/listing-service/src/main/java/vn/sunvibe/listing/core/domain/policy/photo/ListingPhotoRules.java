package vn.sunvibe.listing.core.domain.policy.photo;

import vn.sunvibe.listing.core.domain.model.photo.PhotoRule;
import vn.sunvibe.listing.core.domain.model.photo.PhotoViolation;
import vn.sunvibe.listing.core.domain.policy.listing.ListingTextRules;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * The details a listing photo must have (listing-publish US-3 AC-2, BR-2, BR-5; E06-S11 spec 4.2 check 14): taken today
 * or in the 60 days before, by active Sunvibe staff, with a caption that passes the machine check of listing text. Every
 * violation once, in this order: the capture date, the photographer, then the caption's rules in {@code RevisionRule}
 * order. Dates are Vietnam dates: the caller passes {@code FreshnessPolicy.today(now)}.
 */
public final class ListingPhotoRules {

    /** listing-publish US-3 AC-4, BR-5: at most 20 photos per revision. */
    public static final int MAX_PHOTOS = 20;
    /** listing-publish US-3 AC-2: taken at most 60 days before the upload date. */
    public static final int CAPTURE_WINDOW_DAYS = 60;

    private ListingPhotoRules() {
    }

    public static List<PhotoViolation> violations(LocalDate capturedOn, boolean photographerActive, String captionOrNull,
                                                  LocalDate today) {
        List<PhotoViolation> violations = new ArrayList<>();
        if (capturedOn.isAfter(today)) {
            violations.add(PhotoViolation.capturedOn(PhotoRule.IN_FUTURE));
        } else if (capturedOn.isBefore(today.minusDays(CAPTURE_WINDOW_DAYS))) {
            violations.add(PhotoViolation.capturedOn(PhotoRule.TOO_EARLY));
        }
        if (!photographerActive) {
            violations.add(PhotoViolation.photographer());
        }
        ListingTextRules.broken(captionOrNull).forEach(rule -> violations.add(PhotoViolation.caption(rule)));
        return List.copyOf(violations);
    }
}
