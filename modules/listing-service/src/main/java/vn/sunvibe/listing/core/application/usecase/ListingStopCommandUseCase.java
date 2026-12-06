package vn.sunvibe.listing.core.application.usecase;

import vn.sunvibe.listing.core.application.command.ListingArchiveCommand;
import vn.sunvibe.listing.core.application.command.ListingPauseCommand;
import vn.sunvibe.listing.core.application.command.ListingReinstateCommand;
import vn.sunvibe.listing.core.application.command.ListingResumeCommand;
import vn.sunvibe.listing.core.application.command.ListingTakedownCommand;
import vn.sunvibe.listing.core.application.exception.ListingNotFoundException;
import vn.sunvibe.listing.core.application.exception.ListingRefusedException;
import vn.sunvibe.listing.core.application.exception.ReviewerNotIndependentException;
import vn.sunvibe.listing.core.application.query.ListingStateChangeResult;
import vn.sunvibe.listing.core.domain.exception.ListingChangedException;
import vn.sunvibe.listing.core.domain.exception.ListingStateException;

/**
 * Use Case - the stop commands of a listing (listing-publish US-8; E06-S8 spec E06S8-D5): pause, resume, urgent unpublish
 * and reinstatement. Each takes effect in one guarded write that moves the listing's data version by one and appends
 * the listing's event; a refusal writes nothing.
 *
 * <p>Each may throw {@link ListingNotFoundException} (unknown or malformed listing, or a caller outside the command's
 * scope: one answer for all), {@link ListingRefusedException} {@code LISTING_ARCHIVED} (stored, or the agreement ended),
 * {@link ListingChangedException} (a stale data version, or another command moved it between the command's reads) and
 * {@link ListingStateException} (the command does not apply to the listing's state); an {@link IllegalStateException}
 * is a defect or an E05 or property code listing does not know, nothing written.
 */
public interface ListingStopCommandUseCase {

    /** A Published listing paused by its assigned Sale or a manager (US-8 AC-1). */
    ListingStateChangeResult pause(ListingPauseCommand command, ListingViewer viewer);

    /** A Paused listing resumed by its assigned Sale or a manager; the waiting Approved revision tried (US-8 AC-2). */
    ListingStateChangeResult resume(ListingResumeCommand command, ListingViewer viewer);

    /** An Unpublished, Published or Paused listing urgently unpublished by its Sale, a manager or a reviewer (US-8 AC-3). */
    ListingStateChangeResult takeDown(ListingTakedownCommand command, ListingViewer viewer);

    /**
     * An urgently unpublished listing reinstated to the state it left by an independent listing reviewer (US-8 AC-4).
     *
     * @throws org.springframework.security.access.AccessDeniedException the caller holds no listing reviewer role, before
     *                                         any read (E06-S9 spec E06S9-D15)
     * @throws ReviewerNotIndependentException the caller is an author of the Live revision or the assigned Sale
     */
    ListingStateChangeResult reinstate(ListingReinstateCommand command, ListingViewer viewer);

    /**
     * A listing in any unarchived state archived by its assigned Sale or a manager with a reason group and an optional
     * note (US-9 AC-2; E06-S9 spec E06S9-D2 to D7): its revisions not yet live cancelled, its public row deleted, its open
     * pause and takedown kept.
     */
    ListingStateChangeResult archive(ListingArchiveCommand command, ListingViewer viewer);
}
