package vn.sunvibe.property.core.domain.model.party;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** The id of a landlord record: given by the caller, compared by value. */
class LandlordPartyIdTest {

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void of_blankOrNull_throws(String value) {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> LandlordPartyId.of(value));

        assertEquals("Landlord party id is required.", refused.getMessage());
    }

    @Test
    void equals_sameValue_isEqual() {
        LandlordPartyId id = LandlordPartyId.of("01PARTY0000000000000000001");

        assertEquals("01PARTY0000000000000000001", id.getValue());
        assertEquals(id, LandlordPartyId.of("01PARTY0000000000000000001"));
        assertEquals(id.hashCode(), LandlordPartyId.of("01PARTY0000000000000000001").hashCode());
        assertNotEquals(id, LandlordPartyId.of("01PARTY0000000000000000002"));
    }
}
