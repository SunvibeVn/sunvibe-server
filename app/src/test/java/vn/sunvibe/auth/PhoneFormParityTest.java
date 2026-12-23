package vn.sunvibe.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import vn.sunvibe.auth.core.domain.model.user.vo.PhoneNumber;

/** property-create paper-owner spec 7.5 (PS-12): an account's phone key and a lead's phone are one text for one number. */
class PhoneFormParityTest {

	@ParameterizedTest
	@ValueSource(strings = { "0901234567", "+84901234567", "090.123-4567", "0841234567" })
	void phoneForms_authKeyAndLeadPhone_sameText(String typed) {
		assertEquals(vn.sunvibe.acquisition.core.domain.model.lead.PhoneNumber.parse(typed).getValue(),
				PhoneNumber.create(typed).key());
	}
}
