package vn.sunvibe.listing.core.application.exception;

/**
 * A limited caller's list cursor names no listing that caller may read now: unknown, another Sale's, or one whose
 * standing E05 no longer returns (listing-publish E06-S16a spec E06S16a-D4). Answered exactly as a malformed cursor, so it
 * tells nothing of the listing; its message holds no cursor.
 */
public class ListingCursorException extends RuntimeException {

    public ListingCursorException() {
        super("The cursor is not valid.");
    }
}
