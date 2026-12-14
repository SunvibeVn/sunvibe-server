package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.core.domain.exception.InvalidIntakeValueException;
import vn.sunvibe.acquisition.core.domain.model.lead.PhoneNumber;
import vn.sunvibe.listing.core.domain.exception.ListingReportValueException;
import vn.sunvibe.listing.core.domain.model.report.ReporterContact;

/**
 * A reporter's phone is read as an owner's is (listing-detail E07-S2 spec E07S2-D8; acquisition-owner-intake BR-2): one
 * table of typed forms runs through the report's {@link ReporterContact#parse} and acquisition's
 * {@link PhoneNumber#parse}, and each row gives the same stored {@code +84} form from both, or a refusal from both. The
 * two modules may not share the class (ADR-009), so this test holds them together.
 */
class ReporterPhoneParityTest {

	private static final String REFUSED = "refused";

	@Test
	void parse_sameTable_sameValueOrRefusal() {
		List<String> table = List.of(
				"0905123456",
				"0905 123 456",
				"0905.123.456",
				"0905-123-456",
				"(0905) 123 456",
				"0905\t123\t456",
				" 0905123456 ",
				"+84905123456",
				"+84 905 123 456",
				"+84-905.123(456)",
				"0281234567",
				"84905123456",
				"+840905123456",
				"0005123456",
				"090512345",
				"09051234567",
				"+8490512345",
				"0905abc456",
				"0905_123_456",
				"０９０５１２３４５６",
				"");

		Map<String, String> report = new LinkedHashMap<>();
		Map<String, String> owner = new LinkedHashMap<>();
		for (String typed : table) {
			report.put(typed, reportForm(typed));
			owner.put(typed, ownerForm(typed));
		}

		assertEquals(owner, report);
		assertEquals("+84905123456", report.get("(0905) 123 456"));
		assertEquals(REFUSED, report.get("84905123456"));
	}

	private static String reportForm(String typed) {
		try {
			return ReporterContact.parse(typed).value();
		} catch (ListingReportValueException e) {
			return REFUSED;
		}
	}

	private static String ownerForm(String typed) {
		try {
			return PhoneNumber.parse(typed).getValue();
		} catch (InvalidIntakeValueException e) {
			return REFUSED;
		}
	}
}
