package vn.sunvibe.listing.core.domain.model.photo;

import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;

/**
 * One rule the details of a photo break (listing-publish US-3 AC-2, E-7; E06-S11 spec 4.2 check 14): the request
 * property and the rule's code only, never the value. Built through the three factories.
 */
public record PhotoViolation(String field, String rule) {

    public PhotoViolation {
        if (field == null || field.isBlank() || rule == null || rule.isBlank()) {
            throw new IllegalArgumentException("a photo violation needs its field and rule");
        }
    }

    /** The capture date is outside its window. */
    public static PhotoViolation capturedOn(PhotoRule rule) {
        return new PhotoViolation("capturedOn", rule.name());
    }

    /** The photographer is not active Sunvibe staff. */
    public static PhotoViolation photographer() {
        return new PhotoViolation("photographerId", PhotoRule.NOT_ACTIVE_STAFF.name());
    }

    /** The caption breaks a machine rule of listing text. */
    public static PhotoViolation caption(RevisionRule rule) {
        return new PhotoViolation("caption", rule.name());
    }
}
