package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.core.domain.exception.InvalidIntakeValueException;
import vn.sunvibe.acquisition.core.domain.model.lead.PhoneNumber;
import vn.sunvibe.property.core.domain.policy.party.LandlordPhoneNormalizer;

/**
 * A landlord's phone and a lead's phone are compared (property-create paper-owner spec 4.6), so both modules keep the same
 * number in the same form, and refuse the same input.
 */
class LandlordPhoneFormTest {

	private static final List<String> TYPED = Arrays.asList("0901234567", "0901 234 567", "0901.234.567", "0901-234-567",
			"(0901) 234 567", "+84901234567", "+84 901 234 567", "+84-901-234-567", "(+84) 901.234.567", "\t0901234567\n",
			"84901234567", "090123456", "09012345678", "+8490123456", "+849012345678", "+840901234567", "0001234567", "", null,
			"call me", "0901234567a", "0901\u00a0234\u00a0567", "\uff10901234567", "0901\u2013234\u2013567");

	@Test
	void sameFormsAsALeadsPhone() {
		for (String typed : TYPED) {
			assertEquals(ofLead(typed), LandlordPhoneNormalizer.normalize(typed), () -> "typed: " + typed);
		}
		assertEquals(10, TYPED.stream().filter(typed -> ofLead(typed).isPresent()).count(), "both answers are compared");
	}

	private static Optional<String> ofLead(String typed) {
		try {
			return Optional.of(PhoneNumber.parse(typed).getValue());
		} catch (InvalidIntakeValueException refused) {
			return Optional.empty();
		}
	}
}
