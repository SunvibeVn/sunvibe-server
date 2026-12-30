package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.brokerage.AgreementListFixture;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;

/**
 * The agreement of a home whose landlord is a landlord record, over HTTP on PostgreSQL (brokerage-agreement US-1 AC-1,
 * AC-2; US-2 AC-2, AC-4, AC-5; US-3 AC-4; US-4 AC-4; BR-3, BR-4, BR-12, BR-17, E-2, E-5; E05-S12 spec section 7.3).
 * Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class AgreementLandlordRecordApiPostgresTest extends AgreementStopApiTestBase {

	private static final String UNKNOWN_ID = "01JUNKNOWN0000000000000000";
	private static final List<String> PLACES = List.of("view", "create", "edit", "lock for signing", "new draft", "paper record",
			"activate");

	@Override
	String phonePrefix() {
		return "0377";
	}

	// ==================== answers and rows ====================

	/** The groups of a refusal: the one unit of the view, or the entries of 409 AGREEMENT_NOT_ELIGIBLE of a command. */
	private static List<String> refusedGroups(String place, Result answer) {
		if ("view".equals(place)) {
			assertEquals(200, answer.status(), answer.rawBody());
			assertEquals(1, answer.body().path("units").size(), answer.rawBody());
			JsonNode unit = answer.body().path("units").path(0);
			assertFalse(unit.path("eligible").asBoolean(true), answer.rawBody());
			return texts(unit.path("reasonGroups"));
		}
		assertCode(409, "AGREEMENT_NOT_ELIGIBLE", answer);
		String prefix = "paper record".equals(place) ? "versions[0].reasonGroups." : "reasonGroups.";
		List<String> groups = new ArrayList<>();
		answer.body().path("errors").forEach(error -> {
			String field = error.path("field").asString();
			assertTrue(field.startsWith(prefix), place + ": " + answer.rawBody());
			groups.add(field.substring(prefix.length()));
		});
		return groups;
	}

	private static List<String> texts(JsonNode array) {
		List<String> texts = new ArrayList<>();
		array.forEach(value -> texts.add(value.asString()));
		return texts;
	}

	/** What a refused call must leave as it is: the unit's agreements, their versions and their history. */
	private record Written(List<Map<String, Object>> agreements, List<Map<String, Object>> versions, List<String> events) {
	}

	private Written written(Chain chain) {
		String id = chain.agreementId();
		return new Written(jdbc.queryForList("select * from brokerage_agreements where unit_id = ? order by id", chain.unitId()),
				id == null ? List.of() : jdbc.queryForList("select * from brokerage_agreement_versions where agreement_id = ?"
						+ " order by version_no", id), id == null ? List.of() : events(id));
	}

	/** The published answer is off for exactly these groups. */
	private void assertAnswerOff(List<String> groups, Chain chain) {
		AdvertisingRightView answer = answer(chain);
		assertFalse(answer.allowed(), answer.toString());
		assertEquals(groups, answer.reasonGroups(), answer.toString());
	}

	// ==================== RE-1, RE-2: every step ====================

	/**
	 * RE-1, RE-2: the home of a record is eligible, its agreement goes through every step on paper to its activation, both
	 * forms of the advertising answer allow it, and its row names the record and no account.
	 */
	@Test
	void recordHome_draftToAdvertising_everyStepAccepted() throws Exception {
		RecordHome home = recordHomeCompleted(paperOwners().record(recordPhone()));

		Result view = eligibilityView(home.chain().leadId());
		assertEquals(200, view.status(), view.rawBody());
		assertEquals(1, view.body().path("units").size(), view.rawBody());
		JsonNode unit = view.body().path("units").path(0);
		assertEquals("true []", unit.path("eligible").asBoolean() + " " + unit.path("reasonGroups"), view.rawBody());

		Chain chain = landlordPlaces(home.chain(), (place, at, call) -> { });

		JsonNode advertising = detail(sale, chain.agreementId()).path("advertising");
		assertTrue(advertising.path("allowed").asBoolean(), advertising.toString());
		AdvertisingRightView published = answer(chain);
		assertTrue(published.allowed(), published.toString());
		assertEquals(List.of(), published.reasonGroups());
		Map<String, Object> row = agreementRow(chain.agreementId());
		assertEquals(home.partyId(), row.get("owner_party_id"));
		assertNull(row.get("owner_user_id"));
	}

	// ==================== RE-3: the stops property judges ====================

	/** One step of a story about a record's home; what comes after it is judged by the asset alone, never by OWNER. */
	private interface Step {

		void on(PaperOwnerFixture paper, RecordHome home) throws Exception;
	}

	/** What the home answers after a step: exactly these groups. */
	private record Stage(String name, Step step, List<String> groups) {
	}

	/**
	 * At each of the seven places these stages come one after the other: the call is refused with exactly the groups of the
	 * stage and writes nothing. After the last step the walk makes the call itself, which must succeed. Then the same for the
	 * advertising answer of the agreement in effect.
	 */
	private void refusedAtEachPlace(RecordHome home, List<Stage> stages, Step last) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		List<String> places = new ArrayList<>();
		Chain inEffect = landlordPlaces(home.chain(), (place, chain, call) -> {
			Written before = written(chain);
			for (Stage stage : stages) {
				stage.step().on(paper, home);
				assertEquals(stage.groups(), refusedGroups(place, call.call()), place + ", " + stage.name());
				assertEquals(before, written(chain), place + ", " + stage.name());
			}
			last.on(paper, home);
			places.add(place);
		});
		assertEquals(PLACES, places);

		assertTrue(answer(inEffect).allowed(), "in effect");
		for (Stage stage : stages) {
			stage.step().on(paper, home);
			assertAnswerOff(stage.groups(), inEffect);
		}
		last.on(paper, home);
		assertTrue(answer(inEffect).allowed(), "in effect again");
	}

	/**
	 * RE-3 (brokerage-agreement BR-15, E-2): the landlord stops everything. The record in use again and new accepted evidence
	 * still leave the basis off, because the result names the evidence of before the stop; it counts again once the assignee
	 * restored the result.
	 */
	@Test
	void stoppedRecord_eachPlace_basisUntilTheResultIsRestored() throws Exception {
		RecordHome home = recordHomeCompleted(paperOwners().record(recordPhone()));

		refusedAtEachPlace(home, List.of(
				new Stage("stopped", (paper, of) -> paper.stopAll(of.partyId()), List.of("BASIS", "PROPERTY")),
				new Stage("in use again", (paper, of) -> paper.active(of.partyId()), List.of("BASIS")),
				new Stage("new evidence", (paper, of) -> paper.accepted(completedIntakeOf(of), of.partyId(), Instant.now()),
						List.of("BASIS"))),
				// A second paperResult stands for the assignee's restoration: the result names the new evidence
				(paper, of) -> paper.paperResult(of.chain().leadId(), of.partyId(), Instant.now()));
	}

	/** RE-3 (brokerage-agreement BR-3(d)): a new check of the record is due; it needs no new evidence once it is done. */
	@Test
	void recheckDueRecord_eachPlace_worksAfterTheCheck() throws Exception {
		RecordHome home = recordHomeCompleted(paperOwners().record(recordPhone()));

		refusedAtEachPlace(home, List.of(new Stage("a check is due", (paper, of) -> paper.recheck(of.partyId(), Instant.now()),
				List.of("BASIS", "PROPERTY"))), (paper, of) -> paper.recheck(of.partyId(), null));
	}

	/** RE-3 (brokerage-agreement BR-3(d)): the number of the record is the number of an employee, until it is not. */
	@Test
	void staffPhoneRecord_eachPlace_worksWhenThePhoneIsNoStaffPhone() throws Exception {
		String phone = recordPhone();
		RecordHome home = recordHomeCompleted(paperOwners().record(phone));
		String employee = survey.user("Record Phone Employee", "SALE").userId();
		String own = jdbc.queryForObject("select phone_key from users where id = ?", String.class, employee);

		refusedAtEachPlace(home, List.of(new Stage("a staff phone", (paper, of) -> phoneKey(employee, phone),
				List.of("BASIS", "PROPERTY"))), (paper, of) -> phoneKey(employee, own));
	}

	private void phoneKey(String userId, String phoneOrNull) {
		assertEquals(1, jdbc.update("update users set phone_key = ? where id = ?", phoneOrNull, userId));
	}

	private String completedIntakeOf(RecordHome home) {
		return jdbc.queryForObject("select id from inventory_intakes where lead_id = ? and status = 'COMPLETED'", String.class,
				home.chain().leadId());
	}

	// ==================== RE-4: the home gets another landlord ====================

	/**
	 * RE-4 (brokerage-agreement BR-4, E-5): the home belongs to another record, itself in use, or to an account. The
	 * agreement stays with its own landlord, so every later step and the answer report OWNER, for the other record alone.
	 */
	@Test
	void homeGetsAnotherLandlord_eachCheck_owner() throws Exception {
		RecordHome home = recordHomeCompleted(paperOwners().record(recordPhone()));
		String another = paperOwners().record(recordPhone());
		List<String> places = new ArrayList<>();

		Chain inEffect = landlordPlaces(home.chain(), (place, chain, call) -> {
			if (chain.agreementId() == null) {
				return;
			}
			Written before = written(chain);

			resultOf(home, another);
			assertEquals(List.of("OWNER"), refusedGroups(place, call.call()), place + ", another record");
			accountOwns(home);
			List<String> groups = refusedGroups(place, call.call());
			assertTrue(groups.contains("OWNER"), place + ", an account: " + groups);

			assertEquals(before, written(chain), place);
			resultOf(home, home.partyId());
			places.add(place);
		});
		assertEquals(PLACES.subList(2, PLACES.size()), places);

		resultOf(home, another);
		assertAnswerOff(List.of("OWNER"), inEffect);
		accountOwns(home);
		AdvertisingRightView ofAccount = answer(inEffect);
		assertFalse(ofAccount.allowed(), ofAccount.toString());
		assertTrue(ofAccount.reasonGroups().contains("OWNER"), ofAccount.toString());
		resultOf(home, home.partyId());
		assertTrue(answer(inEffect).allowed(), "the agreement's own landlord again");
	}

	private void resultOf(RecordHome home, String partyId) {
		paperOwners().paperResult(home.chain().leadId(), partyId, Instant.now().minusSeconds(60));
	}

	/** The home and its OWNER row name the account that completed the intake. */
	private void accountOwns(RecordHome home) {
		String account = home.chain().owner().userId();
		String propertyId = home.chain().propertyId();
		assertEquals(1, jdbc.update("update properties set owner_id = ? where id = ?", account, propertyId));
		assertEquals(1, jdbc.update("update property_ownerships set user_id = ?, party_id = null where property_id = ?"
				+ " and relation_type = 'OWNER'", account, propertyId));
	}

	// ==================== RE-5: one document, several units ====================

	/** RE-5 (US-2 AC-4, brokerage-agreement BR-10): two units of one record on one document, each version on its own. */
	@Test
	void record_twoUnitsOfOneRecord_eachVersionRecorded() throws Exception {
		String party = paperOwners().record(recordPhone());
		String first = lockedOf(party);
		String second = lockedOf(party);

		Result answer = signedTogether(first, second);

		assertEquals(204, answer.status(), answer.rawBody());
		for (String id : List.of(first, second)) {
			assertEquals("OWNER_CONFIRMED", versionStatus(id, 1), id);
			assertEquals("SIGNED", versionRow(id, 1).get("paper_outcome"), id);
			assertEquals("HDMG-2026/032", versionRow(id, 1).get("paper_document_number"), id);
			assertEquals(1, eventCount(id, "PAPER_RECORDED"), id);
		}
	}

	/** RE-5 (US-2 AC-4, brokerage-agreement BR-1): two records are two landlords, and so are an account and a record. */
	@Test
	void record_twoLandlords_409NothingWritten() throws Exception {
		String ofRecord = lockedOf(paperOwners().record(recordPhone()));
		String ofAnotherRecord = lockedOf(paperOwners().record(recordPhone()));
		String ofAccount = sent(today(), today().plusMonths(6)).agreementId();

		for (List<String> pair : List.of(List.of(ofRecord, ofAnotherRecord), List.of(ofAccount, ofRecord))) {
			List<WriteSnapshot> before = pair.stream().map(this::snapshot).toList();

			Result answer = signedTogether(pair.get(0), pair.get(1));

			assertCode(409, "AGREEMENT_PAPER_OWNERS_DIFFER", answer);
			before.forEach(this::assertNothingWritten);
			pair.forEach(id -> assertNull(versionRow(id, 1).get("paper_outcome"), id));
		}
	}

	/** An agreement of a home of this record, its version 1 locked for signing. */
	private String lockedOf(String partyId) throws Exception {
		String id = recordHomeDrafted(partyId, today(), today().plusMonths(6)).chain().agreementId();
		send(id);
		return id;
	}

	/** One signed document for version 1 of each agreement. */
	private Result signedTogether(String... agreementIds) throws Exception {
		List<Map<String, Object>> versions = new ArrayList<>();
		for (String id : agreementIds) {
			versions.add(Map.of("agreementId", id, "versionNo", 1, "expectedDataVersion", rowVersion(id)));
		}
		Map<String, Object> document = Map.of("type", "CONTRACT", "number", "HDMG-2026/032", "signedOn", today().toString(),
				"ownerSignatoryName", "Tran Thi B", "sunvibeSignatoryName", "Nguyen Van A", "sunvibeSignatoryTitle", "Director");
		return api.post(sale, AGREEMENTS + "/paper-records", Map.of("statementVersion", RecordingStatement.VERSION, "document",
				document, "versions", versions));
	}

	// ==================== RE-6: a signed-in account ====================

	/**
	 * RE-6 (US-2 AC-2, brokerage-agreement BR-17): the agreement of a record is nobody's on the website, not even of the
	 * account that completed the intake: absent from its list, and unknown to its confirmation and its rejection.
	 */
	@Test
	void me_recordsAgreement_absentAnd404WithoutCounter() throws Exception {
		RecordHome home = recordHomeDrafted(today(), today().plusMonths(6));
		String id = home.chain().agreementId();
		send(id);
		TestUser account = home.chain().owner();
		WriteSnapshot before = snapshot(id);
		int accessRows = accessRows(id);
		Map<String, Object> counters = passwordCounters(account);

		Result list = api.get(account, ME);
		assertEquals(200, list.status(), list.rawBody());
		assertEquals("{\"items\":[],\"more\":false}", list.body().toString());

		String unknown = notFound(confirmed(account, passwordOf(account), UNKNOWN_ID));
		assertEquals(unknown, notFound(confirmed(account, passwordOf(account), id)));
		assertEquals(unknown, notFound(confirmed(account, "wrong-password", id)));
		assertEquals(unknown, notFound(reject(account, UNKNOWN_ID, 1)));
		assertEquals(unknown, notFound(reject(account, id, 1)));

		assertEquals(counters, passwordCounters(account));
		assertEquals(accessRows, accessRows(id));
		assertNothingWritten(before);
	}

	private Result confirmed(TestUser caller, String password, String agreementId) throws Exception {
		return api.post(caller, ME + "/confirmations", Map.of("currentPassword", password, "statementVersion", OWNER_STATEMENT,
				"versions", List.of(Map.of("agreementId", agreementId, "versionNo", 1))));
	}

	/** The body of a 404 without its correlation id, which is of one request. */
	private static String notFound(Result answer) {
		assertCode(404, "NOT_FOUND", answer);
		Map<String, String> body = new LinkedHashMap<>();
		answer.body().properties().forEach(field -> body.put(field.getKey(), field.getValue().toString()));
		body.remove("correlationId");
		return body.toString();
	}

	private Map<String, Object> passwordCounters(TestUser user) {
		return jdbc.queryForMap("select failed_login_attempts, reauth_failed_attempts from users where id = ?", user.userId());
	}

	// ==================== RE-7: the history; a home without an owner ====================

	/** RE-7 (US-4 AC-4, brokerage-agreement BR-17): staff and the system act on it, never the owner. */
	@Test
	void history_recordsAgreement_staffAndSystemOnly() throws Exception {
		String id = recordHomeActivated().chain().agreementId();
		Instant last = jdbc.queryForObject("select max(occurred_at) from brokerage_agreement_events where agreement_id = ?",
				Timestamp.class, id).toInstant();
		AgreementListFixture.event(jdbc, id, 1, "VERSION_STARTED", null, last.plusSeconds(1));

		Result history = api.get(sale, AGREEMENTS + "/" + id + "/history");

		assertEquals(200, history.status(), history.rawBody());
		List<String> entries = new ArrayList<>();
		history.body().path("entries").forEach(entry -> entries.add(entry.path("type").asString() + " "
				+ entry.path("actorType").asString()));
		assertEquals(List.of("VERSION_STARTED SYSTEM", "ACTIVATED STAFF", "PAPER_RECORDED STAFF", "VERSION_SENT STAFF",
				"DRAFT_EDITED STAFF", "CREATED STAFF"), entries);
	}

	/**
	 * An agreement of a record outlives the owner of its home (brokerage-agreement BR-4, E-5): nobody owns the home any more,
	 * and the detail, the list and the history still open, with OWNER among the groups.
	 */
	@Test
	void homeWithoutOwner_recordsAgreement_pagesStillOpen() throws Exception {
		Chain chain = recordHomeActivated().chain();
		assertEquals(1, jdbc.update("delete from property_ownerships where property_id = ?", chain.propertyId()));

		JsonNode detail = detail(sale, chain.agreementId());
		Result list = api.get(sale, AGREEMENTS + "?size=50");
		Result history = api.get(sale, AGREEMENTS + "/" + chain.agreementId() + "/history");

		assertTrue(texts(detail.path("advertising").path("reasonGroups")).contains("OWNER"), detail.toString());
		assertEquals(200, list.status(), list.rawBody());
		JsonNode row = listed(list, chain.agreementId());
		assertTrue(texts(row.path("advertising").path("reasonGroups")).contains("OWNER"), row.toString());
		assertEquals(200, history.status(), history.rawBody());
	}

	private static JsonNode listed(Result list, String agreementId) {
		for (JsonNode item : list.body().path("items")) {
			if (agreementId.equals(item.path("agreementId").asString())) {
				return item;
			}
		}
		throw new AssertionError("not listed: " + agreementId);
	}

	// ==================== RE-8: nothing of the record ====================

	/** RE-8 (brokerage-agreement BR-17): no answer, no error and no log line says who the record is or that it is one. */
	@Test
	void answersAndLog_recordsAgreement_nothingOfTheRecord(CapturedOutput output) throws Exception {
		String phone = recordPhone();
		RecordHome home = recordHomeDrafted(paperOwners().record(phone), today(), today().plusMonths(6));
		Chain chain = home.chain();
		String id = chain.agreementId();
		send(id);
		Map<String, Result> answers = new LinkedHashMap<>();
		answers.put("404", reject(chain.owner(), id, 1));
		paperOwners().recheck(home.partyId(), Instant.now());
		answers.put("refused command", signedOnPaper(id, 1));
		answers.put("refused view", eligibilityView(chain.leadId()));
		paperOwners().recheck(home.partyId(), null);
		answers.put("paper record", signedOnPaper(id, 1));
		answers.put("activation", activatedOnPaper(manager, id, 1));
		answers.put("view", eligibilityView(chain.leadId()));
		answers.put("detail", api.get(sale, AGREEMENTS + "/" + id));
		answers.put("list", api.get(sale, AGREEMENTS + "?size=50"));
		answers.put("history", api.get(sale, AGREEMENTS + "/" + id + "/history"));
		answers.put("account's list", api.get(chain.owner(), ME));

		assertEquals(List.of(404, 409, 200, 204, 204, 200, 200, 200, 200, 200),
				answers.values().stream().map(Result::status).toList());
		assertTrue(answers.get("list").rawBody().contains(id), "the list shows the agreement");
		// The phone without its country code, as either way to write it holds these digits
		List<String> secrets = List.of(home.partyId(), "Record Holder", phone.substring(3), "PARTY");
		for (String secret : secrets) {
			answers.forEach((name, answer) -> assertFalse(answer.rawBody().contains(secret), name + ": " + secret));
			assertFalse(output.getAll().contains(secret), "the log: " + secret);
		}
	}
}
