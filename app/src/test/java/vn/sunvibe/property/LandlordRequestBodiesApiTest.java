package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The bodies of the landlord commands (property-create paper-owner spec 7, 7.1; PA-2): what they refuse, at which field, and
 * that no answer repeats a value. A refused body is no attempt. Needs Docker.
 */
class LandlordRequestBodiesApiTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Mẫu";

	private Passed passed;

	@Override
	String phonePrefix() {
		return "0846";
	}

	@BeforeEach
	void house() throws Exception {
		if (passed == null) {
			passed = selectedHouse("Bodies");
		}
		jdbc.update("delete from inventory_access_logs where lead_id = ?", passed.leadId());
	}

	/** The version is never the current one, so a body that is read ends there and no test changes the lead. */
	private Map<String, Object> body() {
		return evidence(NAME, "+84900000000", 99L);
	}

	private Result sent(String field, Object value) throws Exception {
		Map<String, Object> body = body();
		body.put(field, value);
		return record(sale, passed.leadId(), body);
	}

	private void assertRefusedAt(String field, Object value) throws Exception {
		Result answer = sent(field, value);
		SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
		if (value instanceof String text && text.length() > 1) {
			assertFalse(answer.rawBody().contains(text), answer.rawBody());
		}
	}

	/** The body is good: the command goes on and finds that the version is not the current one. */
	private void assertAccepted(String field, Object value) throws Exception {
		assertRefused(409, "CONCURRENT_MODIFICATION", sent(field, value));
	}

	private void assertNoAttempt() {
		assertEquals(0, attempts(passed.leadId()));
	}

	@Test
	void evidence_unknownField_400() throws Exception {
		for (String field : List.of("identityNumber", "photo", "full_name", "Phone")) {
			Result answer = sent(field, "079000000000");
			SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
			assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
		}
		Result valueAsName = sent("0900000000", "x");
		assertRefused(400, "MALFORMED_REQUEST", valueAsName);
		assertFalse(valueAsName.rawBody().contains("0900000000"), valueAsName.rawBody());
		assertNoAttempt();
	}

	@Test
	void evidence_unknownDocumentType_400() throws Exception {
		for (Object type : List.of("LEASE", "title_certificate", "", 0, 1)) {
			assertRefused(400, "MALFORMED_REQUEST", sent("documentType", type));
		}
		assertNoAttempt();
		for (String type : List.of("TITLE_CERTIFICATE", "SALE_CONTRACT", "AUTHORIZATION")) {
			assertAccepted("documentType", type);
		}
	}

	@Test
	void evidence_digitInName_400() throws Exception {
		for (String name : List.of("Nguyễn Thị 079000000000", "Nguyễn ٣ Mẫu", "Nguyễn ² Mẫu", "A", " ", "Nguyễn\nMẫu", "N".repeat(101))) {
			assertRefusedAt("fullName", name);
		}
		assertNoAttempt();
	}

	@Test
	void evidence_missingEachField_400() throws Exception {
		for (String field : List.of("fullName", "phone", "documentType", "documentDate", "fileReference")) {
			Map<String, Object> absent = body();
			absent.remove(field);
			SurveyApiTestSupport.assertError(record(sale, passed.leadId(), absent), 400, "VALIDATION_FAILED", field);
			assertRefusedAt(field, null);
		}
		assertRefusedAt("phone", "12345");
		assertRefusedAt("phone", "");
		assertNoAttempt();
		Map<String, Object> noVersion = body();
		noVersion.remove("expectedVersion");
		assertRefused(409, "CONCURRENT_MODIFICATION", record(sale, passed.leadId(), noVersion));
	}

	@Test
	void record_fileReferenceForms() throws Exception {
		for (String reference : List.of("HS-2026-0001", "HS-2026-000001", "HS-1926-00001", "hs-2026-00001", "HS 2026 00001", "HS-2026-0000A",
				"HS-2026-٠٠٠٠١", "079000000000", "")) {
			assertRefusedAt("fileReference", reference);
		}
		assertNoAttempt();
		assertAccepted("fileReference", "HS-2026-00001");
		assertAccepted("fileReference", " HS-2099-99999 ");
	}

	@Test
	void record_futureDate_400() throws Exception {
		assertRefusedAt("documentDate", today().plusDays(1).toString());
		assertNoAttempt();
		assertAccepted("documentDate", today().toString());
	}

	/** Dates that ISO can write and nobody can store, and what is no date. */
	@Test
	void record_dateOutOfRange_400() throws Exception {
		for (String date : List.of("-5000-01-01", "+12000-01-01", "1899-12-31")) {
			assertRefusedAt("documentDate", date);
		}
		for (Object unreadable : List.of("12000-01-01", "2020-02-30", "04/05/2020", "2020-05-04T00:00:00Z", 20200504, 99_999_999_999_999L,
				true, List.of(2020, 5, 4))) {
			Result answer = sent("documentDate", unreadable);
			assertEquals(400, answer.status(), unreadable + " " + answer.rawBody());
		}
		assertNoAttempt();
		assertAccepted("documentDate", "1900-01-01");
	}
}
