package vn.sunvibe.listing.core.application.shared.external.property;

import java.util.List;

/**
 * One unit as the review and the put live read it from property (listing-publish E06-S4 spec E06S4-D11, E06S4-D13;
 * E06-S6 spec E06S6-D4): its code and availability as stored (listing maps the availability), and whether any intake
 * entry of the unit lists {@code AVAILABILITY_DIFFERS}, which fails display condition (d) of listing BR-4. With them, the
 * survey revisions the unit's USABLE intake entries stand on, each once in entry order (listing-detail E07-S3 spec
 * E07S3-D5): the sources whose visit date the detail read shows (KT-1).
 *
 * @param usableSourceIds the source revisions of the USABLE entries; copied, never null
 */
public record UnitAvailabilityFacts(String unitId, String unitCodeOrNull, String availabilityOrNull,
                                    boolean availabilityDiffers, List<String> usableSourceIds) {

    public UnitAvailabilityFacts {
        usableSourceIds = usableSourceIds == null ? List.of() : List.copyOf(usableSourceIds);
    }

    /** A unit with no usable source named. */
    public UnitAvailabilityFacts(String unitId, String unitCodeOrNull, String availabilityOrNull,
                                 boolean availabilityDiffers) {
        this(unitId, unitCodeOrNull, availabilityOrNull, availabilityDiffers, List.of());
    }
}
