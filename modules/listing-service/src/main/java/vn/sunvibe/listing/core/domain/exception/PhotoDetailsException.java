package vn.sunvibe.listing.core.domain.exception;

import vn.sunvibe.listing.core.domain.model.photo.PhotoViolation;

import java.util.List;

/**
 * The details of a photo break a rule (listing-publish US-3 AC-2, E-7; E06-S11 spec 4.2 check 14, 4.3 row 21): every
 * violation, in order, and never a value the caller sent.
 */
public class PhotoDetailsException extends RuntimeException {

    private final List<PhotoViolation> violations;

    public PhotoDetailsException(List<PhotoViolation> violations) {
        super("The photo's details were refused.");
        this.violations = List.copyOf(violations);
    }

    public List<PhotoViolation> violations() {
        return violations;
    }
}
