package vn.sunvibe.listing.core.application.usecase;

import java.time.Instant;

/**
 * Use Case - the system archive of a listing whose own agreement ended (listing-publish US-9 AC-1; E06-S9 spec
 * E06S9-D8): stored as archived with the reason group {@code AGREEMENT_ENDED}, no actor and no note. Its callers are
 * E05's event consumer ({@code ListingSignalService}) and the listing job ({@code ListingEvaluationService}); no
 * controller reaches it (a {@code ListingLayerArchTest} rule). Each method joins its caller's transaction, or runs in its
 * own when called without one.
 */
public interface ListingAgreementEndUseCase {

    /**
     * The unit's listings not stored as archived whose agreement E05 answers ended, each archived in id order, in the
     * caller's transaction; answers how many it archived.
     */
    int archiveEndedOfUnit(String unitId, Instant now);

    /**
     * Read only: at most {@code limit} listings not stored as archived after the cursor, in id order, with the ids of
     * those whose agreement E05 answers ended at the instant of the caller's run.
     *
     * @throws IllegalArgumentException a limit outside 1 to 250
     */
    EndedListingsPage endedAfter(String afterIdOrNull, int limit, Instant now);

    /**
     * The listing archived by the system when E05 answers its agreement ended, under the listing row's lock; answers
     * whether it archived. An unknown listing, a stored archive, a standing not ended or no standing at all store nothing.
     */
    boolean archiveIfEnded(String listingId, Instant now);
}
