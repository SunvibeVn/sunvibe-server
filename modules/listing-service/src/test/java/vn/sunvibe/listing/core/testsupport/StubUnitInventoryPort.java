package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.property.UnitAddressFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitAvailabilityFacts;
import vn.sunvibe.listing.core.application.shared.external.property.UnitInventoryPort;
import vn.sunvibe.listing.core.application.shared.external.property.UnitPlacementFacts;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * property's unit reads for the service tests: availability, address and placement set per unit, each call recorded by
 * method.
 */
public class StubUnitInventoryPort implements UnitInventoryPort {

    private final Map<String, UnitAvailabilityFacts> availabilities = new HashMap<>();
    private final Map<String, UnitAddressFacts> addresses = new HashMap<>();
    private final Map<String, UnitPlacementFacts> placements = new HashMap<>();
    private final List<String> calls = new ArrayList<>();

    public void availability(UnitAvailabilityFacts facts) {
        availabilities.put(facts.unitId(), facts);
    }

    public void address(UnitAddressFacts facts) {
        addresses.put(facts.unitId(), facts);
    }

    public void placement(UnitPlacementFacts facts) {
        placements.put(facts.unitId(), facts);
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    /** The availability set for the units, not recorded as a call: what E05's port answers beside its own facts. */
    List<UnitAvailabilityFacts> stored(Collection<String> unitIds) {
        return unitIds.stream().map(availabilities::get).filter(Objects::nonNull).toList();
    }

    @Override
    public List<UnitAvailabilityFacts> availability(Collection<String> unitIds) {
        calls.add("availability " + unitIds);
        if (unitIds.size() > MAX_UNITS) {
            throw new IllegalArgumentException("At most 250 units a call.");
        }
        return unitIds.stream().map(availabilities::get).filter(Objects::nonNull).toList();
    }

    @Override
    public Optional<UnitAddressFacts> address(String unitId) {
        calls.add("address " + unitId);
        return Optional.ofNullable(addresses.get(unitId));
    }

    @Override
    public List<UnitPlacementFacts> placements(Collection<String> unitIds) {
        calls.add("placements " + unitIds);
        if (unitIds.size() > MAX_UNITS) {
            throw new IllegalArgumentException("At most 250 units a call.");
        }
        return unitIds.stream().map(placements::get).filter(Objects::nonNull).toList();
    }
}
