package vn.sunvibe.property.core.domain.policy.party;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** One stored form of a landlord's phone (property-create paper-owner spec PA-2). */
class LandlordPhoneNormalizerTest {

    @Test
    void normalize_formsPeopleType() {
        for (String typed : List.of("0901234567", "0901 234 567", " 0901.234.567 ", "+84 901-234-567", "(+84) 901 234 567",
                "+84901234567")) {
            assertEquals(Optional.of("+84901234567"), LandlordPhoneNormalizer.normalize(typed), typed);
        }
    }

    @Test
    void normalize_noSuchNumber_isEmpty() {
        for (String typed : List.of("", " ", "84901234567", "090123456", "09012345678", "+840901234567", "0001234567", "phone",
                "0901234567x", "0901234567\u0000")) {
            assertEquals(Optional.empty(), LandlordPhoneNormalizer.normalize(typed), typed);
        }
        assertEquals(Optional.empty(), LandlordPhoneNormalizer.normalize(null));
    }
}
