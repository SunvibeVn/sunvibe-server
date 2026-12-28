package vn.sunvibe.property.core.domain.policy.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.SelectedSpace;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The links of a home and the place of each (property-create intake spec 4.10, SP-1, SP-2). */
class SurveyedPlacePolicyTest {

    private static final String WARD = "20242";
    private static final Double LAT = 16.0678;
    private static final Double LNG = 108.2208;

    private static InventoryIntake asking(String id) {
        return InventoryIntake.create(id, 1, "LEAD", 1, new IntakeSourceRef("CHECKLIST", "a".repeat(64), RentalLayout.WHOLE,
                AssetType.HOUSE, WARD, "1 bach dang", LAT, LNG), List.of(new SelectedSpace("SPACE", "A1", "Floor 1")), Instant.EPOCH);
    }

    private static LinkedPlaceRow link(String intakeId, String wardCode, String addressNorm, Double latitude, Double longitude) {
        return new LinkedPlaceRow(intakeId, "LEAD-" + intakeId, "CHECKLIST-" + intakeId, "HOME", wardCode, AssetType.HOUSE, addressNorm,
                latitude, longitude);
    }

    private static LinkedPlaceRow link(String intakeId, String wardCode) {
        return link(intakeId, wardCode, "9 tran phu", null, null);
    }

    @Test
    void links_ofTheHomeInTheWardThatAsks() {
        LinkedPlaceRow first = link("01", WARD);
        LinkedPlaceRow second = link("02", WARD);

        assertEquals(List.of(first, second), SurveyedPlacePolicy.links(asking("09"), List.of(second, link("03", "20257"), first)));
    }

    @Test
    void links_withoutTheAskingIntake() {
        LinkedPlaceRow other = link("01", WARD);

        assertEquals(List.of(other), SurveyedPlacePolicy.links(asking("09"), List.of(other, link("09", WARD))));
    }

    @Test
    void atPlace_addressOrPin() {
        InventoryIntake asking = asking("09");

        assertTrue(SurveyedPlacePolicy.atPlace(asking, link("01", WARD, "1 bach dang", null, null)));
        assertTrue(SurveyedPlacePolicy.atPlace(asking, link("01", WARD, "9 tran phu", LAT + 0.0004, LNG)));
        assertFalse(SurveyedPlacePolicy.atPlace(asking, link("01", WARD, "9 tran phu", LAT + 0.0005, LNG)));
        assertFalse(SurveyedPlacePolicy.atPlace(asking, link("01", WARD, "9 tran phu", null, null)));
    }

    /** The row holds an address, so nothing of it is printed. */
    @Test
    void row_neverPrintsThePlace() {
        String printed = link("01", WARD, "1 bach dang", LAT, LNG).toString();

        assertFalse(printed.contains("bach dang") || printed.contains("16.0678") || printed.contains("108.2208"), printed);
    }
}
