package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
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
	private String evidenceOfCheck;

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

	// ==================== the bodies of a check ====================

	/** A command of a check: its path, a good body whose versions are never the current ones, and the fields it needs. */
	private record CheckBody(String path, Map<String, Object> good, List<String> needed) {

		Map<String, Object> with(String field, Object value) {
			Map<String, Object> body = new LinkedHashMap<>(good);
			body.put(field, value);
			return body;
		}

		Map<String, Object> without(String field) {
			Map<String, Object> body = new LinkedHashMap<>(good);
			body.remove(field);
			return body;
		}
	}

	private List<CheckBody> checkBodies() throws Exception {
		if (evidenceOfCheck == null) {
			recorded(passed.leadId(), NAME, recordPhone());
			evidenceOfCheck = (String) evidenceInForce(passed.leadId()).get("id");
		}
		List<CheckBody> bodies = new ArrayList<>();
		bodies.add(new CheckBody("/paper-check", meeting(evidenceOfCheck, 99, 99), List.of("proofId", "landlordVersion", "method",
				"contactedAt", "leadSentBy", "nameMatchesPaper", "questionVersion", "basis", "expectedVersion")));
		bodies.add(new CheckBody("/paper-check/refusal", refusal(evidenceOfCheck, "DOCUMENT_MISSING", 99), List.of("proofId", "reason",
				"leadSentBy", "basis", "expectedVersion")));
		bodies.add(new CheckBody("/paper-check/cancellation", cancellation(evidenceOfCheck, 99, 99), List.of("proofId",
				"landlordVersion", "basis", "expectedVersion")));
		bodies.add(new CheckBody("/paper-check/old-confirmations", oldConfirmations(evidenceOfCheck, "AGREED"), List.of("proofId",
				"answer", "confirmedBy", "method", "contactedAt", "leadSentBy", "questionVersion", "basis")));
		return bodies;
	}

	private Result checked(CheckBody check, Map<String, Object> body) throws Exception {
		return api.post(manager, base(passed.leadId()) + check.path(), body);
	}

	/** The good body is read to its end: only its versions are wrong, or there is nothing it could cancel or answer about. */
	private void assertRead(CheckBody check, Map<String, Object> body) throws Exception {
		assertEquals(409, checked(check, body).status(), check.path());
	}

	@Test
	void check_unknownField_400() throws Exception {
		for (CheckBody check : checkBodies()) {
			for (String field : List.of("identityNumber", "phone", "newPhone", "Basis", "typedPhone")) {
				Result answer = checked(check, check.with(field, "079000000000"));
				SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
				assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
			}
			assertRead(check, check.good());
		}
	}

	@Test
	void check_identityNumberInBasis_400() throws Exception {
		for (CheckBody check : checkBodies()) {
			for (String text : List.of("CCCD 079000000000", "079 000 000 000", "Passport B1234567", " ", "x".repeat(2001))) {
				Result answer = checked(check, check.with("basis", text));
				SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", "basis");
				if (!text.isBlank()) {
					assertFalse(answer.rawBody().contains(text), answer.rawBody());
				}
			}
			assertRead(check, check.with("basis", "Paper HS-2026-00012, read on 24-12-2026"));
		}
	}

	@Test
	void check_missingEachField_400() throws Exception {
		for (CheckBody check : checkBodies()) {
			for (String field : check.needed()) {
				SurveyApiTestSupport.assertError(checked(check, check.without(field)), 400, "VALIDATION_FAILED", field);
				SurveyApiTestSupport.assertError(checked(check, check.with(field, null)), 400, "VALIDATION_FAILED", field);
			}
			assertRead(check, check.good());
		}
		// The numbers of a call are a rule of the check, asked once the versions are right
		Map<String, Object> call = meeting(checkContextOk(manager, passed.leadId()));
		call.put("method", "CALL");
		SurveyApiTestSupport.assertError(checked(checkBodies().getFirst(), call), 400, "PAPER_CHECK_INCOMPLETE", "numbersUsed");
	}

	private Map<String, Object> callBody(Object numbersUsed) throws Exception {
		Map<String, Object> body = checkBodies().getFirst().with("method", "CALL");
		body.put("numbersUsed", numbersUsed);
		return body;
	}

	@Test
	void check_fourNumbers_400() throws Exception {
		CheckBody check = checkBodies().getFirst();
		SurveyApiTestSupport.assertError(checked(check, callBody(List.of("LEAD_PHONE", "LANDLORD_PHONE", "LANDLORD_PHONE", "LANDLORD_PHONE"))),
				400, "VALIDATION_FAILED", "numbersUsed");
		assertRead(check, callBody(List.of("LEAD_PHONE", "LANDLORD_PHONE", "LANDLORD_PHONE")));
	}

	@Test
	void check_nullNumber_400() throws Exception {
		SurveyApiTestSupport.assertError(checked(checkBodies().getFirst(), callBody(Collections.singletonList(null))), 400,
				"VALIDATION_FAILED", "numbersUsed[0]");
	}

	/** Values that no list of the contract holds, and questions that nobody asks any more. */
	@Test
	void check_unknownValues_400() throws Exception {
		CheckBody check = checkBodies().getFirst();
		for (String field : List.of("method", "leadSentBy")) {
			for (Object value : List.of("NOT_ASKED", "call", "", 0)) {
				assertRefused(400, "MALFORMED_REQUEST", checked(check, check.with(field, value)));
			}
		}
		assertRefused(400, "MALFORMED_REQUEST", checked(check, callBody(List.of("OWN_PHONE"))));
		for (String version : List.of("landlord-check-2026-11", "")) {
			SurveyApiTestSupport.assertError(checked(check, check.with("questionVersion", version)), 400, "VALIDATION_FAILED",
					"questionVersion");
		}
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

	// ==================== the body of a correction ====================

	/** A good body: its versions are never the current ones, and the evidence it names was not accepted. */
	private Map<String, Object> correctionBody() throws Exception {
		checkBodies();
		return correction(evidenceOfCheck, 99, 99L);
	}

	private Result correctionSent(Map<String, Object> body) throws Exception {
		return correct(manager, passed.leadId(), body);
	}

	/** The landlord stays who they are, so a phone is no field of it. */
	@Test
	void correction_unknownField_400() throws Exception {
		for (String field : List.of("phone", "identityNumber", "basis", "FullName", "landlordId")) {
			Result answer = correctionSent(with(correctionBody(), field, "079000000000"));
			SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
			assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
		}
		assertRefused(409, "INTAKE_STATE", correctionSent(correctionBody()));
	}

	/** The words of the paper keep the rules that they have where a Sale records them. */
	@Test
	void correction_digitInName_400() throws Exception {
		for (String name : List.of("Nguyễn Thị 079000000000", "Nguyễn ² Mẫu", "A", " ", "N".repeat(101))) {
			SurveyApiTestSupport.assertError(correctionSent(with(correctionBody(), "fullName", name)), 400, "VALIDATION_FAILED",
					"fullName");
		}
		SurveyApiTestSupport.assertError(correctionSent(with(correctionBody(), "documentDate", today().plusDays(1).toString())), 400,
				"VALIDATION_FAILED", "documentDate");
		SurveyApiTestSupport.assertError(correctionSent(with(correctionBody(), "fileReference", "HS-2026-0001")), 400,
				"VALIDATION_FAILED", "fileReference");
	}

	@Test
	void correction_missingEachField_400() throws Exception {
		for (String field : correctionBody().keySet()) {
			Map<String, Object> absent = new LinkedHashMap<>(correctionBody());
			absent.remove(field);
			SurveyApiTestSupport.assertError(correctionSent(absent), 400, "VALIDATION_FAILED", field);
			SurveyApiTestSupport.assertError(correctionSent(with(correctionBody(), field, null)), 400, "VALIDATION_FAILED", field);
		}
	}

	// ==================== the body of a contact ====================

	/** A good body about evidence that was not accepted, so it ends with a 404. */
	private Map<String, Object> contactBody() throws Exception {
		checkBodies();
		return contact(evidenceOfCheck, "Nguyễn Thị Mới", recordPhone());
	}

	private Result contactSent(Map<String, Object> body) throws Exception {
		return changeContact(manager, passed.leadId(), body);
	}

	@Test
	void contact_unknownField_400() throws Exception {
		for (String field : List.of("identityNumber", "basis", "expectedVersion", "Phone", "landlordId")) {
			Result answer = contactSent(with(contactBody(), field, "079000000000"));
			SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
			assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
		}
		assertRefused(404, "NOT_FOUND", contactSent(contactBody()));
	}

	/** The rules of a recording hold for both values, and neither comes back in the answer. */
	@Test
	void contact_digitInName_400() throws Exception {
		for (String name : List.of("Nguyễn Thị 079000000000", "Nguyễn ² Mẫu", "A", " ", "N".repeat(101))) {
			Result answer = contactSent(with(contactBody(), "fullName", name));
			SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", "fullName");
			assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
		}
		for (String phone : List.of("", "12345", "+84900000", "not a phone")) {
			SurveyApiTestSupport.assertError(contactSent(with(contactBody(), "phone", phone)), 400, "VALIDATION_FAILED", "phone");
		}
	}

	/** A value that is left out stays as it is; everything else says what the manager read, and has to be there. */
	@Test
	void contact_missingEachField_400() throws Exception {
		for (String field : List.of("proofId", "landlordVersion", "affectedProperties", "deadEndConfirmed")) {
			Map<String, Object> absent = new LinkedHashMap<>(contactBody());
			absent.remove(field);
			SurveyApiTestSupport.assertError(contactSent(absent), 400, "VALIDATION_FAILED", field);
			SurveyApiTestSupport.assertError(contactSent(with(contactBody(), field, null)), 400, "VALIDATION_FAILED", field);
		}
		SurveyApiTestSupport.assertError(contactSent(with(contactBody(), "affectedProperties", -1)), 400, "VALIDATION_FAILED",
				"affectedProperties");
		for (String field : List.of("fullName", "phone")) {
			Map<String, Object> absent = new LinkedHashMap<>(contactBody());
			absent.remove(field);
			assertRefused(404, "NOT_FOUND", contactSent(absent));
		}
	}

	// ==================== the body of a release ====================

	private Map<String, Object> releaseBody() throws Exception {
		checkBodies();
		return phoneRelease(evidenceOfCheck);
	}

	private Result releaseSent(Map<String, Object> body) throws Exception {
		return releasePhone(manager, passed.leadId(), body);
	}

	@Test
	void release_unknownField_400() throws Exception {
		for (String field : List.of("phone", "identityNumber", "fullName", "expectedVersion", "Basis")) {
			Result answer = releaseSent(with(releaseBody(), field, "079000000000"));
			SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
			assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
		}
		for (String field : releaseBody().keySet()) {
			SurveyApiTestSupport.assertError(releaseSent(with(releaseBody(), field, null)), 400, "VALIDATION_FAILED", field);
		}
		assertRefused(404, "NOT_FOUND", releaseSent(releaseBody()));
	}

	@Test
	void release_identityNumberInBasis_400() throws Exception {
		for (String basis : List.of("The card says 079 000 000 000", "Passport B1234567", " ")) {
			Result answer = releaseSent(with(releaseBody(), "basis", basis));
			SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", "basis");
			assertFalse(answer.rawBody().contains("1234567") || answer.rawBody().contains("000 000"), answer.rawBody());
		}
	}

	// ==================== the body of a restoration ====================

	private Map<String, Object> restorationBody() throws Exception {
		checkBodies();
		return leadPhoneRestoration(evidenceOfCheck);
	}

	private Result restorationSent(Map<String, Object> body) throws Exception {
		return restoreLeadPhone(manager, passed.leadId(), body);
	}

	@Test
	void takeBack_unknownField_400() throws Exception {
		for (String field : List.of("phone", "identityNumber", "affectedProperties", "deadEndConfirmed", "Basis")) {
			Result answer = restorationSent(with(restorationBody(), field, "079000000000"));
			SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
			assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
		}
		for (String field : restorationBody().keySet()) {
			SurveyApiTestSupport.assertError(restorationSent(with(restorationBody(), field, null)), 400, "VALIDATION_FAILED", field);
		}
		assertRefused(409, "LANDLORD_RECHECK_STATE", restorationSent(restorationBody()));
	}

	@Test
	void takeBack_identityNumberInBasis_400() throws Exception {
		for (String basis : List.of("The card says 079 000 000 000", "Passport B1234567", " ")) {
			Result answer = restorationSent(with(restorationBody(), "basis", basis));
			SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", "basis");
			assertFalse(answer.rawBody().contains("1234567") || answer.rawBody().contains("000 000"), answer.rawBody());
		}
	}

	// ==================== the body of a recheck ====================

	/** The outcomes that need a whole check, each with a good body. */
	private List<Map<String, Object>> wholeChecks() throws Exception {
		checkBodies();
		return List.of(contactCheck(evidenceOfCheck, "NEW_CONTACT"), contactCheck(evidenceOfCheck, "CHECKED_CONTACT"));
	}

	private Map<String, Object> staffSentBody() throws Exception {
		checkBodies();
		return staffSentLead(evidenceOfCheck);
	}

	private Result recheckSent(Map<String, Object> body) throws Exception {
		return checkContact(manager, passed.leadId(), body);
	}

	@Test
	void recheck_unknownField_400() throws Exception {
		List<Map<String, Object>> bodies = new ArrayList<>(wholeChecks());
		bodies.add(staffSentBody());
		for (Map<String, Object> body : bodies) {
			for (String field : List.of("phone", "identityNumber", "expectedVersion", "stoppedPropertyCode", "stillWantsAdvertising")) {
				Result answer = recheckSent(with(body, field, "079000000000"));
				SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
				assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
			}
			for (String field : body.keySet()) {
				SurveyApiTestSupport.assertError(recheckSent(with(body, field, null)), 400, "VALIDATION_FAILED", field);
			}
			assertRefused(404, "NOT_FOUND", recheckSent(body));
		}
	}

	/** That staff sent the lead is said alone: nobody finished a check, so none of its fields may look as if. */
	@Test
	void recheck_fieldsOfAnotherOutcome_400() throws Exception {
		Map<String, Object> whole = wholeChecks().getFirst();
		for (String field : List.of("method", "contactedAt", "leadSentBy", "nameMatchesPaper", "questionVersion")) {
			SurveyApiTestSupport.assertError(recheckSent(with(staffSentBody(), field, whole.get(field))), 400, "VALIDATION_FAILED",
					field);
		}
		SurveyApiTestSupport.assertError(recheckSent(with(staffSentBody(), "numbersUsed", List.of("LEAD_PHONE"))), 400,
				"VALIDATION_FAILED", "numbersUsed");
		assertRefused(400, "MALFORMED_REQUEST", recheckSent(with(whole, "outcome", "STAFF")));
	}

	@Test
	void recheck_identityNumberInBasis_400() throws Exception {
		List<Map<String, Object>> bodies = new ArrayList<>(wholeChecks());
		bodies.add(staffSentBody());
		for (Map<String, Object> body : bodies) {
			for (String basis : List.of("The card says 079 000 000 000", "Passport B1234567", " ")) {
				Result answer = recheckSent(with(body, "basis", basis));
				SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", "basis");
				assertFalse(answer.rawBody().contains("1234567") || answer.rawBody().contains("000 000"), answer.rawBody());
			}
		}
	}

	/** The questions change with the script, so an answer to the old ones counts for nothing. */
	@Test
	void recheck_oldQuestionVersion_400() throws Exception {
		String lead = selectedHouse("Bodies Recheck Version").leadId();
		String record = paperOwners().record(recordPhone());
		String proof = paperOwners().accepted(intakeId(lead), record, Instant.now().minusSeconds(3600));
		contactChanged(admin, lead, "Nguyễn Thị Câu Hỏi", null);
		for (String version : List.of("landlord-check-2026-12", "x")) {
			SurveyApiTestSupport.assertError(checkContact(manager, lead,
					with(contactCheck(proof, "NEW_CONTACT"), "questionVersion", version)), 400, "VALIDATION_FAILED", "questionVersion");
		}
		SurveyApiTestSupport.assertError(checkContact(manager, lead,
				with(contactCheck(proof, "NEW_CONTACT"), "contactedAt", "1999-12-31T00:00:00Z")), 400, "VALIDATION_FAILED", "contactedAt");
		contactRechecked(manager, lead, "NEW_CONTACT");
	}

	// ==================== the body of a withdrawal ====================

	/** A good body of each scope: its versions are never the current ones, and its evidence was not accepted. */
	private List<Map<String, Object>> withdrawalBodies() throws Exception {
		checkBodies();
		Map<String, Object> ofLandlord = withdrawal(99L);
		ofLandlord.put("scope", "LANDLORD");
		ofLandlord.put("proofId", evidenceOfCheck);
		ofLandlord.put("landlordVersion", 99);
		ofLandlord.put("affectedProperties", 0);
		return List.of(withdrawal(99L), ofLandlord);
	}

	private Result withdrawn(Map<String, Object> body) throws Exception {
		return withdrawLandlord(leader, passed.leadId(), body);
	}

	private void assertWithdrawalRead() throws Exception {
		assertRefused(409, "CONCURRENT_MODIFICATION", withdrawn(withdrawalBodies().getFirst()));
		assertRefused(404, "NOT_FOUND", withdrawn(withdrawalBodies().getLast()));
	}

	@Test
	void withdrawal_unknownField_400() throws Exception {
		for (Map<String, Object> body : withdrawalBodies()) {
			for (String field : List.of("basis", "phone", "fullName", "Scope", "landlordId")) {
				Result answer = withdrawn(with(body, field, "079000000000"));
				SurveyApiTestSupport.assertError(answer, 400, "VALIDATION_FAILED", field);
				assertFalse(answer.rawBody().contains("079000000000"), answer.rawBody());
			}
		}
		assertWithdrawalRead();
	}

	@Test
	void withdrawal_missingEachField_400() throws Exception {
		for (Map<String, Object> body : withdrawalBodies()) {
			List<String> needed = new ArrayList<>(List.of("scope", "toldOn", "channel", "informant"));
			if (body.get("scope").equals("LANDLORD")) {
				needed.addAll(List.of("proofId", "landlordVersion", "affectedProperties"));
			}
			for (String field : needed) {
				Map<String, Object> absent = new LinkedHashMap<>(body);
				absent.remove(field);
				SurveyApiTestSupport.assertError(withdrawn(absent), 400, "VALIDATION_FAILED", field);
				SurveyApiTestSupport.assertError(withdrawn(with(body, field, null)), 400, "VALIDATION_FAILED", field);
			}
			for (String field : List.of("scope", "channel", "informant")) {
				for (Object value : List.of("ALL", "", 0)) {
					assertRefused(400, "MALFORMED_REQUEST", withdrawn(with(body, field, value)));
				}
			}
		}
		assertWithdrawalRead();
	}

	/** Whoever sends them may mean the other scope, so the home of the lead is not withdrawn in its place. */
	@Test
	void withdrawal_landlordFieldsOnProperty_400() throws Exception {
		Map<String, Object> ofLandlord = withdrawalBodies().getLast();
		for (String field : List.of("proofId", "landlordVersion", "affectedProperties")) {
			SurveyApiTestSupport.assertError(withdrawn(with(withdrawalBodies().getFirst(), field, ofLandlord.get(field))), 400,
					"VALIDATION_FAILED", field);
		}
		for (Object proof : List.of("", "x".repeat(27), "HS-2026-00001'")) {
			SurveyApiTestSupport.assertError(withdrawn(with(ofLandlord, "proofId", proof)), 400, "VALIDATION_FAILED", "proofId");
		}
		SurveyApiTestSupport.assertError(withdrawn(with(ofLandlord, "affectedProperties", -1)), 400, "VALIDATION_FAILED",
				"affectedProperties");
		assertWithdrawalRead();
	}
}
