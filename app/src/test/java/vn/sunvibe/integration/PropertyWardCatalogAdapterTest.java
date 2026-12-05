package vn.sunvibe.integration;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.application.shared.external.property.WardFacts;
import vn.sunvibe.property.core.application.usecase.area.AdministrativeAreaQueryUseCase;
import vn.sunvibe.property.core.application.usecase.area.ProvinceView;
import vn.sunvibe.property.core.application.usecase.area.WardView;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The adapter answers listing-service's ward question with property-service's catalog view, field for field
 * (listing-detail E07-S1 spec E07S1-D2, D16; ADR-009); the catalog itself is tested in property-service.
 */
class PropertyWardCatalogAdapterTest {

    private static final WardView HAI_CHAU = new WardView("20194", "Hải Châu", "WARD", "48", "Đà Nẵng");
    private static final WardView HOANG_SA = new WardView("20332", "Hoàng Sa", "SPECIAL_ZONE", "48", "Đà Nẵng");
    private static final WardView HOA_VANG = new WardView("20340", "Hòa Vang", "COMMUNE", "48", "Đà Nẵng");

    private final PropertyWardCatalogAdapter adapter = new PropertyWardCatalogAdapter(
            new AdministrativeAreaQueryUseCase() {
                @Override
                public List<ProvinceView> findProvinces() {
                    throw new UnsupportedOperationException();
                }

                @Override
                public List<WardView> findWards(String provinceCode) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Optional<WardView> findWard(String wardCode) {
                    return List.of(HAI_CHAU, HOANG_SA, HOA_VANG).stream()
                            .filter(ward -> ward.code().equals(wardCode)).findFirst();
                }
            });

    @Test
    void ward_knownWard_mapsEveryField() {
        assertEquals(Optional.of(new WardFacts("20194", "Hải Châu", "WARD", "48", "Đà Nẵng")), adapter.ward("20194"));
    }

    @Test
    void ward_unknownCode_isEmpty() {
        assertTrue(adapter.ward("00000").isEmpty());
    }

    @Test
    void ward_communeAndSpecialZone_keepTheTypeName() {
        assertEquals("COMMUNE", adapter.ward("20340").orElseThrow().wardType());
        assertEquals("SPECIAL_ZONE", adapter.ward("20332").orElseThrow().wardType());
    }
}
