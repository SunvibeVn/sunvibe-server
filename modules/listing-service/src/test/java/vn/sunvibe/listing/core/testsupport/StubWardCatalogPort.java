package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.property.WardCatalogPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Property's ward catalog for the service tests: the wards set by code, nothing by default, each read recorded. */
public class StubWardCatalogPort implements WardCatalogPort {

    private final Map<String, WardFacts> wards = new HashMap<>();
    private final List<String> calls = new ArrayList<>();

    /** Sets (or replaces) the ward of its code; answers this stub. */
    public StubWardCatalogPort ward(WardFacts ward) {
        wards.put(ward.wardCode(), ward);
        return this;
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    @Override
    public Optional<WardFacts> ward(String wardCode) {
        calls.add("ward " + wardCode);
        return Optional.ofNullable(wards.get(wardCode));
    }
}
