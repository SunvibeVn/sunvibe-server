package vn.sunvibe.listing.core.application.shared.external.brokerage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** A (unit, agreement) pair of the set form of E05's answer (listing-publish E06-S7c spec E06S7c-D7): both parts given. */
class UnitAgreementPairTest {

    private static final String ULID = "01J0000000000000000000000A";

    @Test
    void new_nullPart_refused() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> new UnitAgreementPair(null, ULID), "no unit"),
                () -> assertThrows(IllegalArgumentException.class, () -> new UnitAgreementPair(ULID, null),
                        "no agreement"));
    }
}
