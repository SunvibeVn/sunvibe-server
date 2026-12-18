package vn.sunvibe.listing.core.domain.model.listing;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The agreement's end date in an entry of the display facts (listing-publish E06-S16a spec E06S16a-D3, ST-11): the two
 * short constructors, which every reader before the internal list uses, give none.
 */
class ListingConditionsEndDateTest {

    private static final String LISTING = "01LISTING00000000000000001";

    @Test
    void new_twoOrThreeArguments_endDateNull() {
        assertAll(
                () -> assertNull(new ListingConditions(LISTING, null).agreementEndDateOrNull()),
                () -> assertNull(new ListingConditions(LISTING, null, List.of("01SOURCE000000000000000001"))
                        .agreementEndDateOrNull()));
    }
}
