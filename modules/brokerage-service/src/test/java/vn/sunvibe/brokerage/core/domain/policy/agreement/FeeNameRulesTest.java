package vn.sunvibe.brokerage.core.domain.policy.agreement;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.MandatoryFee;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The old English prefill names of a mandatory fee (brokerage-agreement BR-8, E-16; E05-S9b spec S9b-D11, FN-2): the
 * whole name, whatever its case and spaces, no-break spaces included; any other name passes.
 */
class FeeNameRulesTest {

    @Test
    void refusedPositions_oldEnglishNames_theirPositions() {
        assertEquals(List.of(0, 1, 2, 3, 4, 5), FeeNameRules.refusedPositions(
                fees("Electricity", " electricity ", "WATER", "Parking", "service  fee", "Service fee")));
        assertEquals(List.of(1, 3), FeeNameRules.refusedPositions(fees("Điện", "Water", "Internet", "Parking")));
    }

    /** The runs are collapsed before the ends are stripped: strip() alone keeps a no-break space. */
    @Test
    void refusedPositions_noBreakSpaces_collapsedThenStripped() {
        assertEquals(List.of(0, 1, 2, 3, 4), FeeNameRules.refusedPositions(
                fees("\u00A0Electricity", "Water\u00A0", "Service\u00A0fee", "Parking\u202F", "Service\u2007\u00A0 fee")));
    }

    @Test
    void refusedPositions_otherNames_none() {
        assertEquals(List.of(), FeeNameRules.refusedPositions(
                fees("Internet", "Điện", "Electricity bill", "Water heater", "Phí dịch vụ", "Servicefee")));
    }

    @Test
    void refusedPositions_emptyOrNullList_none() {
        assertEquals(List.of(), FeeNameRules.refusedPositions(List.of()));
        assertEquals(List.of(), FeeNameRules.refusedPositions(null));
    }

    private static List<MandatoryFee> fees(String... names) {
        return Stream.of(names).map(name -> new MandatoryFee(name, FeeBasis.INCLUDED, null, null)).toList();
    }
}
