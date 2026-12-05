package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.listing.core.application.shared.external.property.WardCatalogPort;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.property.core.application.usecase.area.AdministrativeAreaQueryUseCase;

import java.util.Optional;

/**
 * Cross-module composition (listing-detail E07-S1 spec E07S1-D2, D16; ADR-009): answers listing-service's ward question
 * with property-service's published catalog read {@link AdministrativeAreaQueryUseCase#findWard}. It only copies the
 * values, and joins the caller's transaction.
 */
@Component
@RequiredArgsConstructor
public class PropertyWardCatalogAdapter implements WardCatalogPort {

    private final AdministrativeAreaQueryUseCase areas;

    @Override
    public Optional<WardFacts> ward(String wardCode) {
        return areas.findWard(wardCode).map(view -> new WardFacts(view.code(), view.name(), view.type(),
                view.provinceCode(), view.provinceName()));
    }
}
