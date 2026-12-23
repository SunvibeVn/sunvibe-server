package vn.sunvibe.listing.core.application.shared.external.property;

import java.util.Optional;

/**
 * Port - property's viewer-less unit profile read (ADR-009), for two callers that each check their own caller first: a
 * revision's submission (listing-publish E06-S2 spec E06S2-D12), whose caller is the listing's assigned Sale, and a
 * caller who may read the listing (listing BR-5), for the code lookup (listing-detail E07S15b-D6, D9). The read itself
 * checks nothing. A plain read in the caller's transaction.
 */
public interface UnitProfilePort {

    /** The unit's profile; empty for a unit property does not know. */
    Optional<UnitProfileFacts> profile(String unitId);
}
