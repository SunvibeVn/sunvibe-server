package vn.sunvibe.listing.core.domain.repository;

import java.time.Instant;

/**
 * Domain Repository Interface - how many photo images a user read in a clock hour, per kind of image (ADR-011 decision 2;
 * listing-publish E06-S13 spec 5.4). A count is a budget, not a log of who saw what: it names no photo. Each method is one
 * statement in the caller's transaction.
 */
public interface ListingPhotoReadCountDomainRepository {

    /** Counts one read. False: the user has had {@code limit} of this kind in this hour, and nothing is counted. */
    boolean count(String userId, String kind, Instant hourStart, int limit);

    /** Notes that a read of this hour was refused; true for the first one only. */
    boolean markRefused(String userId, String kind, Instant hourStart, Instant now);

    /** Deletes the counts of the hours that began before this one; how many went. */
    int purgeBefore(Instant hourStart);
}
