package vn.sunvibe.listing.core.application.shared.external.brokerage;

import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;

import java.util.List;

/**
 * Both halves of the display facts of a set of listings from one read of property's units (SV-362; ADR-012 decision 2,
 * read 1): what {@link AdvertisingRightPort#reviews} and property's {@code availability} answer in one snapshot.
 *
 * @param reviews E05's whole answer for each pair; a pair E05 leaves out is absent
 * @param units   each asked unit with its availability; a unit property does not know is absent
 */
public record UnitDisplayFacts(List<AdvertisingReviewFacts> reviews, List<UnitAvailabilityFacts> units) {

    public UnitDisplayFacts {
        reviews = List.copyOf(reviews);
        units = List.copyOf(units);
    }
}
