package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAddressFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.application.shared.external.property.UnitPlacementFacts;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeView;
import vn.sunvibe.property.core.application.usecase.intake.UnitLocationUseCase;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Cross-module composition (listing-publish E06-S4 spec E06S4-D13, ADR-009): answers listing-service's unit inventory port
 * with property-service's published, viewer-less {@link UnitIntakeUseCase} and {@link UnitLocationUseCase}, after
 * listing checked its caller. It forwards each call and copies the fields; the availability passes as property stores
 * it, unmapped, with the source revisions of the unit's USABLE entries (listing-detail E07-S3 spec E07S3-D5). It joins
 * the caller's transaction and logs nothing.
 */
@Component
@RequiredArgsConstructor
public class PropertyUnitInventoryAdapter implements UnitInventoryPort {

    /**
     * property-service's reason of a unit whose intake marked another availability than the unit's; listing reads it as
     * failing display condition (d) of listing BR-4 (listing-publish E06-S6 spec E06S6-D4).
     */
    private static final String AVAILABILITY_DIFFERS = "AVAILABILITY_DIFFERS";

    /** property-service's lead-level state of an intake entry whose source may be shown (E07S3-D5). */
    private static final String USABLE = "USABLE";

    private final UnitIntakeUseCase intakes;
    private final UnitLocationUseCase locations;

    @Override
    public List<UnitAvailabilityFacts> availability(Collection<String> unitIds) {
        if (unitIds.size() > MAX_UNITS) {
            throw new IllegalArgumentException("At most 250 units a call.");
        }
        return intakes.forUnits(unitIds).stream().map(PropertyUnitInventoryAdapter::toAvailability).toList();
    }

    /** One unit of property's read as listing reads its availability. */
    static UnitAvailabilityFacts toAvailability(UnitIntakeView view) {
        return new UnitAvailabilityFacts(view.unitId(), view.unitCodeOrNull(), view.availabilityState(), differs(view),
                usableSources(view));
    }

    @Override
    public Optional<UnitAddressFacts> address(String unitId) {
        return locations.locate(List.of(unitId)).stream()
                .filter(view -> unitId.equals(view.unitId()))
                .findFirst()
                .map(view -> new UnitAddressFacts(view.unitId(), view.unitCodeOrNull(), view.locationLabelOrNull(),
                        view.streetOrNull(), view.wardNameOrNull()));
    }

    /** listing-publish E06-S9 spec E06S9-D13: the unit's code and property, copied from property's intake read. */
    @Override
    public List<UnitPlacementFacts> placements(Collection<String> unitIds) {
        if (unitIds.size() > MAX_UNITS) {
            throw new IllegalArgumentException("At most 250 units a call.");
        }
        return intakes.forUnits(unitIds).stream()
                .map(view -> new UnitPlacementFacts(view.unitId(), view.unitCodeOrNull(), view.propertyId()))
                .toList();
    }

    private static boolean differs(UnitIntakeView view) {
        return view.intakes().stream().anyMatch(entry -> entry.unitReasons().contains(AVAILABILITY_DIFFERS));
    }

    /**
     * listing-detail E07-S3 spec E07S3-D5: the source revisions of the unit's USABLE entries, from the answer already
     * read, each once, in entry order (the first occurrence wins).
     */
    private static List<String> usableSources(UnitIntakeView view) {
        Set<String> sources = new LinkedHashSet<>();
        view.intakes().stream()
                .filter(entry -> USABLE.equals(entry.state()))
                .forEach(entry -> sources.add(entry.sourceRevisionId()));
        return List.copyOf(sources);
    }
}
