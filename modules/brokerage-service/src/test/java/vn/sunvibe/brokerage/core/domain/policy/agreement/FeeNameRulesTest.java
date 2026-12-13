package vn.sunvibe.brokerage.core.domain.policy.agreement;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.MandatoryFee;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The fee-name rule of D9-20 (brokerage-agreement BR-8, E-16; E05-S9a spec S9a-D11 (b), FN-2): a mandatory fee named
 * with one of the old English prefill names is refused at its position. Each run of spaces of any kind collapses to one
 * space before the ends are stripped, then the name is lower-cased in Locale.ROOT. Every no-break space below is written
 * as a Java unicode escape.
 */
class FeeNameRulesTest {

    @Test
    void refusedPositions_oldEnglishNames_refusedWithPositions() {
        assertEquals(List.of(0, 1, 2, 3, 5, 6), FeeNameRules.refusedPositions(fees("Electricity", " electricity ",
                "WATER", "Parking", "Internet", "service  fee", "Service fee")));
    }

    @Test
    void refusedPositions_spaceVariants_collapsedThenStripped() {
        assertEquals(List.of(1, 2, 3, 4), FeeNameRules.refusedPositions(fees("Điện", " Electricity", "Water ",
                "Service fee", "Parking ")));
    }

    @Test
    void refusedPositions_vietnameseOrLongerNames_none() {
        assertEquals(List.of(), FeeNameRules.refusedPositions(fees("Internet", "Điện", "Electricity bill", "Water heater",
                "Phí dịch vụ")));
        assertEquals(List.of(), FeeNameRules.refusedPositions(List.of()));
        // Not a stored state: MandatoryFee refuses a null name, so a null list or a null fee stands for "no name".
        assertEquals(List.of(), FeeNameRules.refusedPositions(null));
        assertEquals(List.of(), FeeNameRules.refusedPositions(Arrays.asList(null, null)));
    }

    private static List<MandatoryFee> fees(String... names) {
        return Stream.of(names).map(name -> new MandatoryFee(name, FeeBasis.INCLUDED, null, null)).toList();
    }
}
