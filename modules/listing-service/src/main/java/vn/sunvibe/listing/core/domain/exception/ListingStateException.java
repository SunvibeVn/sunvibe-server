package vn.sunvibe.listing.core.domain.exception;

/**
 * A stop command does not apply to the listing's stored state (listing section 3.2; listing-publish US-8, BR-12; E06-S8
 * spec E06S8-D5 step 10, D11): a pause outside Published, a resume outside Paused, an urgent unpublish outside
 * Unpublished, Published and Paused, a reinstatement outside Urgently unpublished. Answered 409
 * {@code LISTING_STATE_CONFLICT}.
 */
public class ListingStateException extends RuntimeException {

    public ListingStateException() {
        super("The command does not apply to the listing's state.");
    }
}
