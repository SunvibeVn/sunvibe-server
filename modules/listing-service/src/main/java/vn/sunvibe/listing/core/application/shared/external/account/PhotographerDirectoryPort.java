package vn.sunvibe.listing.core.application.shared.external.account;

import java.util.List;

/**
 * Port - who may be a photo's photographer: only Sunvibe staff take a listing's photos (listing-publish BR-5; E06-S11
 * spec 5.7, N-7; ADR-009). Asked only for the Sale in charge of a listing, and the names never reach a log.
 */
public interface PhotographerDirectoryPort {

    /** Whether the account may sign in and holds a staff role; false for an unknown id. */
    boolean isActiveStaff(String userId);

    /** The accounts {@link #isActiveStaff} answers true for, in name order, at most 500. */
    List<PhotographerFacts> activeStaff();
}
