package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.testsupport.RevisionFixtures;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.listing.core.testsupport.RevisionFixtures.NOW;

/**
 * One listing's entry of the set form of the display facts (listing-publish E06-S7c spec E06S7c-D3): the facts, or
 * none when a fact of that listing could not be mapped, which counts as not visible.
 */
class ListingConditionsTest {

    private static final String LISTING = "01LISTING00000000000000001";

    @Test
    void readable_conditionsPresentOrAbsent() {
        ListingConditions withConditions = new ListingConditions(LISTING, holding());
        ListingConditions withoutConditions = new ListingConditions(LISTING, null);

        assertAll(
                () -> assertTrue(withConditions.readable(), "with conditions, readable"),
                () -> assertFalse(withoutConditions.readable(), "with null, not readable"));
    }

    @Test
    void new_nullListingId_refused() {
        assertThrows(IllegalArgumentException.class, () -> new ListingConditions(null, holding()));
    }

    /** listing-detail E07-S3 spec E07S3-D5: the unit's usable survey sources, copied, never null. */
    @Test
    void usableSourceIds_copied() {
        List<String> ids = new ArrayList<>(List.of("01REV1"));
        ListingConditions entry = new ListingConditions(LISTING, holding(), ids);
        ids.add("01REV2");

        assertAll(
                () -> assertEquals(List.of("01REV1"), entry.usableSourceIds(), "a later change does not show"),
                () -> assertThrows(UnsupportedOperationException.class, () -> entry.usableSourceIds().add("01REV3")),
                () -> assertEquals(List.of(), new ListingConditions(LISTING, holding(), null).usableSourceIds(),
                        "null becomes empty"),
                () -> assertEquals(List.of(), new ListingConditions(LISTING, holding()).usableSourceIds(),
                        "the two-argument form has none"));
    }

    /** Built as ListingDisplayPolicyTest builds its facts: every condition holds. */
    private static DisplayConditions holding() {
        return new DisplayConditions(ListingState.PUBLISHED, false, true, List.of(), RevisionFixtures.inEffectTerms(),
                UnitAvailability.AVAILABLE, false, new FreshnessSummary(FreshnessPolicy.today(NOW), true));
    }
}
