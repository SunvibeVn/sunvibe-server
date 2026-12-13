package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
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

/**
 * The photo permission withdrawal over HTTP on PostgreSQL (brokerage-agreement US-7 AC-1, AC-2, AC-4, BR-5, BR-9, BR-14,
 * BR-16, BR-17; E05-S9a spec 4.1, S9a-D6, S9a-D9; PW-1 to PW-8, ST-1, PH-1): the record row, the agreement row's dates
 * and version, the history row with the actor, the unit's outbox row and the detail's photo answer; who records, on which
 * states, the four stages of checks, the later date per item, nothing deleted, and nothing private in a list, a history
 * answer, an error body or a log line. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class AgreementPhotoConsentApiPostgresTest extends AgreementStopApiTestBase {

	private static final List<String> TYPES = List.of("INTERIOR", "EXTERIOR", "BOTH");
	private static final List<String> CHANNELS = List.of("PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER");

	@Override
	String phonePrefix() {
		return "0895";
	}

	/** PW-1: the assigned Sale records the interior on an ACTIVE agreement. */
	@Test
	void record_assignedSaleInterior_rowDateHistoryOutboxAndAnswer() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		JsonNode photoBefore = detail(sale, id).path("advertising").path("photoConsent");
		assertTrue(photoBefore.path("interior").asBoolean(), photoBefore.toString());
		long version = rowVersion(id);
		int outbox = outboxRows(chain.unitId());
		Instant from = Instant.now().truncatedTo(ChronoUnit.MICROS);

		Result answer = withdraw(sale, id, withdrawal("INTERIOR", today(), "PHONE_CALL",
				"  The owner called about the interior photos. "));

		Instant to = Instant.now();
		assertEquals(204, answer.status(), answer.rawBody());
		List<Map<String, Object>> records = recordRows(id);
		assertEquals(1, records.size(), records.toString());
		Map<String, Object> record = records.getFirst();
		assertEquals("INTERIOR", record.get("withdrawal_type"));
		assertEquals(Date.valueOf(today()), record.get("reported_on"));
		assertEquals("PHONE_CALL", record.get("channel"));
		assertEquals("The owner called about the interior photos.", record.get("source"));
		assertEquals(sale.userId(), record.get("recorded_by"));
		Instant recordedAt = ((Timestamp) record.get("recorded_at")).toInstant();
		assertFalse(recordedAt.isBefore(from), recordedAt + " before " + from);
		assertFalse(recordedAt.isAfter(to), recordedAt + " after " + to);

		Map<String, Object> row = agreementRow(id);
		assertEquals(Date.valueOf(today()), row.get("interior_photos_withdrawn_on"));
		assertNull(row.get("exterior_photos_withdrawn_on"));
		assertEquals(version + 1, ((Number) row.get("version")).longValue());
		assertEquals("ACTIVE", row.get("status"));
		assertEquals(1, eventCount(id, "PHOTO_CONSENT_WITHDRAWN"));
		assertEquals("PHOTO_CONSENT_WITHDRAWN 1 " + sale.userId(), events(id).getLast());
		assertEquals(outbox + 1, outboxRows(chain.unitId()));
		assertEquals("{\"unitId\": \"" + chain.unitId() + "\"}", jdbc.queryForObject("select payload::text from"
				+ " outbox_events where aggregate_id = ? order by id desc limit 1", String.class, chain.unitId()));

		JsonNode detail = detail(sale, id);
		JsonNode photo = detail.path("advertising").path("photoConsent");
		assertFalse(photo.path("interior").asBoolean(), photo.toString());
		assertEquals(photoBefore.path("exterior").asBoolean(), photo.path("exterior").asBoolean(), photo.toString());
		assertEquals(1, detail.path("photoConsentWithdrawals").size(), detail.toString());
		assertEquals("INTERIOR", detail.path("photoConsentWithdrawals").path(0).path("type").asString());
	}

	/**
	 * PW-2 (BR-16): a SALE_LEADER and an ADMIN who are not the lead's assignee record; a SALE who is not the assignee, a
	 * SALE who never held this lead (the IDOR caller: a SALE sees only the leads assigned to it), a malformed and an
	 * unknown id answer 404, a CUSTOMER 403 and no token 401, none of them writing anything.
	 */
	@Test
	void record_managersOtherSaleCustomerNoTokenIdor_byRole() throws Exception {
		TestUser farSale = survey.user("Photo Far Sale", "SALE");
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		WriteSnapshot before = snapshot(id);
		Map<String, Object> body = withdrawal("EXTERIOR", today(), "PHONE_CALL", "The owner called the office.");

		assertCode(404, "NOT_FOUND", withdraw(otherSale, id, body));
		assertCode(404, "NOT_FOUND", withdraw(farSale, id, body));
		assertCode(403, "FORBIDDEN", withdraw(chain.owner(), id, body));
		assertEquals(401, withdraw(null, id, body).status());
		Result malformed = withdraw(manager, "not-an-id", body);
		Result unknown = withdraw(manager, "01JUNKNOWN0000000000000000", body);
		assertCode(404, "NOT_FOUND", malformed);
		assertCode(404, "NOT_FOUND", unknown);
		assertEquals(unknown.body().path("message"), malformed.body().path("message"));
		assertNothingWritten(before);
		assertEquals(0, recordRows(id).size());

		for (TestUser recorder : List.of(leader, admin)) {
			Result answer = withdraw(recorder, id, body);

			assertEquals(204, answer.status(), recorder.userId() + " " + answer.rawBody());
			assertEquals("PHOTO_CONSENT_WITHDRAWN 1 " + recorder.userId(), events(id).getLast());
			assertEquals(recorder.userId(), recordRows(id).getLast().get("recorded_by"));
		}
		assertEquals(2, recordRows(id).size());
	}

	/**
	 * PW-3 (US-7 AC-1: also suspended or not yet in effect): DRAFTING, AWAITING_CONFIRMATION, SUSPENDED and an ACTIVE
	 * agreement whose activated version has not started each record, the status unchanged.
	 */
	@Test
	void record_draftingAwaitingSuspendedNotStarted_recorded() throws Exception {
		Chain drafting = drafted(today().plusDays(10), today().plusMonths(6));
		Chain awaiting = sent(today().plusDays(10), today().plusMonths(6));
		Chain suspended = inEffect();
		suspended(manager, suspended.agreementId());
		Chain notStarted = activated(today().plusDays(2), today().plusMonths(6));
		Map<Chain, String> statuses = new LinkedHashMap<>();
		statuses.put(drafting, "DRAFTING");
		statuses.put(awaiting, "AWAITING_CONFIRMATION");
		statuses.put(suspended, "SUSPENDED");
		statuses.put(notStarted, "ACTIVE");

		for (Map.Entry<Chain, String> expected : statuses.entrySet()) {
			String id = expected.getKey().agreementId();
			assertEquals(expected.getValue(), status(id));

			Result answer = withdraw(sale, id, withdrawal("BOTH", today(), "IN_PERSON", "The owner said it in person."));

			assertEquals(204, answer.status(), expected.getValue() + " " + answer.rawBody());
			assertEquals(expected.getValue(), status(id));
			assertEquals(1, recordRows(id).size(), expected.getValue());
			assertEquals(1, eventCount(id, "PHOTO_CONSENT_WITHDRAWN"), expected.getValue());
		}
		assertEquals("ACTIVATED", versionStatus(notStarted.agreementId(), 1));
	}

	/** PW-4 (BR-5): TERMINATED, CANCELLED and EXPIRED answer 409 AGREEMENT_ENDED without an entry; nothing written. */
	@Test
	void record_terminatedCancelledExpired_agreementEnded() throws Exception {
		Chain terminated = inEffect();
		Result termination = terminate(sale, terminated.agreementId(), unitLet());
		assertEquals(204, termination.status(), termination.rawBody());
		Chain cancelled = drafted(today().plusDays(10), today().plusMonths(6));
		Result cancellation = cancel(sale, cancelled.agreementId(), rowVersion(cancelled.agreementId()));
		assertEquals(204, cancellation.status(), cancellation.rawBody());
		Chain expired = inEffect();
		movePeriod(expired.agreementId(), 1, today().minusMonths(3), today().minusDays(1));
		commands.storeDueExpiries();
		Map<Chain, String> statuses = new LinkedHashMap<>();
		statuses.put(terminated, "TERMINATED");
		statuses.put(cancelled, "CANCELLED");
		statuses.put(expired, "EXPIRED");

		for (Map.Entry<Chain, String> expected : statuses.entrySet()) {
			String id = expected.getKey().agreementId();
			assertEquals(expected.getValue(), status(id));
			WriteSnapshot before = snapshot(id);

			Result answer = withdraw(sale, id, withdrawal("INTERIOR", today(), "PHONE_CALL", "The owner called."));

			assertCode(409, "AGREEMENT_ENDED", answer);
			assertEquals(0, answer.body().path("errors").size(), answer.rawBody());
			assertNothingWritten(before);
			assertEquals(0, recordRows(id).size(), expected.getValue());
			assertNull(agreementRow(id).get("interior_photos_withdrawn_on"), expected.getValue());
		}
	}

	/**
	 * PW-5 (spec 4.1, its four stages): each case answers by the first stage that fails, with one entry; the stages come
	 * before any read, so an unknown id with a date of tomorrow answers 400, not 404; nothing written; no error body or
	 * log line holds the source or a channel sent.
	 */
	@Test
	void record_badRequests_answeredByStageNothingWritten(CapturedOutput output) throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		String path = AGREEMENTS + "/" + id + "/photo-consent-withdrawals";
		LocalDate tomorrow = today().plusDays(1);
		String long501 = "Zebra" + "a".repeat(496);
		WriteSnapshot before = snapshot(id);
		int mark = output.getOut().length();
		List<Result> answers = new ArrayList<>();

		// stage 1: the body cannot be read
		answers.add(assertMalformedAnswer(postRaw(sale, path, "not json")));
		answers.add(assertMalformedAnswer(postRaw(sale, path, "{\"type\":{},\"reportedOn\":\"" + today()
				+ "\",\"channel\":\"IN_PERSON\",\"source\":\"Zebra object type\"}")));
		Map<String, Object> badDate = withdrawal("INTERIOR", today(), "IN_PERSON", "Zebra bad date");
		badDate.put("reportedOn", "2026-13-45");
		Result unreadable = assertMalformedAnswer(withdraw(sale, id, badDate));
		answers.add(unreadable);
		assertFalse(unreadable.rawBody().contains("2026-13-45"), unreadable.rawBody());
		// stage 2: the bean bound of the source
		answers.add(assertEntry(withdraw(sale, id, withdrawal("INTERIOR", today(), "IN_PERSON", long501)), "source",
				null));
		// stage 3: the converter, the type, a missing date, the channel
		answers.add(assertEntry(withdraw(sale, id, withdrawal(null, today(), "IN_PERSON", "Zebra no type")), "type",
				TYPES));
		answers.add(assertEntry(withdraw(sale, id, withdrawal("GARDEN_PHOTOS", today(), "IN_PERSON", "Zebra garden")),
				"type", TYPES));
		answers.add(assertEntry(withdraw(sale, id, withdrawal("INTERIOR", null, "IN_PERSON", "Zebra no date")),
				"reportedOn", null));
		answers.add(assertEntry(withdraw(sale, id, withdrawal("INTERIOR", today(), null, "Zebra no channel")), "channel",
				CHANNELS));
		answers.add(assertEntry(withdraw(sale, id, withdrawal("INTERIOR", today(), "CARRIER_PIGEON", "Zebra pigeon")),
				"channel", CHANNELS));
		// stage 4: the domain, the date's bounds, then the source
		answers.add(assertEntry(withdraw(sale, id, withdrawal("INTERIOR", LocalDate.parse("1999-12-31"), "IN_PERSON",
				"Zebra old date")), "reportedOn", null));
		answers.add(assertEntry(withdraw(sale, id, withdrawal("INTERIOR", tomorrow, "IN_PERSON", "Zebra tomorrow")),
				"reportedOn", null));
		for (String source : Arrays.asList(null, "   ", "Zebra\u0000nul", "Zebra‮right")) {
			answers.add(assertEntry(withdraw(sale, id, withdrawal("INTERIOR", today(), "IN_PERSON", source)), "source",
					null));
		}
		// the order of the stages
		answers.add(assertEntry(withdraw(sale, id, withdrawal(null, today(), "IN_PERSON", long501)), "source", null));
		answers.add(assertEntry(withdraw(sale, id, withdrawal("INTERIOR", tomorrow, "CARRIER_PIGEON", "Zebra order")),
				"channel", CHANNELS));
		answers.add(assertEntry(withdraw(sale, id, withdrawal(null, today(), "IN_PERSON", null)), "type", TYPES));
		// stages 1 to 4 come before any read: an unknown id of the valid form answers on the date, not 404
		answers.add(assertEntry(withdraw(sale, "01JUNKNOWN0000000000000000", withdrawal("INTERIOR", tomorrow, "IN_PERSON",
				"Zebra unknown agreement")), "reportedOn", null));

		assertNothingWritten(before);
		assertEquals(0, recordRows(id).size());
		for (Result answer : answers) {
			for (String sent : List.of("Zebra", "GARDEN_PHOTOS", "CARRIER_PIGEON")) {
				assertFalse(answer.rawBody().contains(sent), sent + " in " + answer.rawBody());
			}
		}
		String logged = output.getOut().substring(mark);
		for (String sent : List.of("Zebra", "GARDEN_PHOTOS", "CARRIER_PIGEON", "IN_PERSON")) {
			assertFalse(logged.contains(sent), sent + " in the output");
		}
	}

	/**
	 * PW-6 (E-18; S9a-D6 step 9; A-2): EXTERIOR then BOTH with an earlier date keep both rows and the later date per item;
	 * a third, INTERIOR with a date before the stored interior date, is recorded with its row, history row and outbox row,
	 * the version up by one and the stored dates unchanged.
	 */
	@Test
	void record_twoThenAnEarlierThird_laterDatePerItemEveryRecordKept() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		LocalDate later = today().minusDays(1);
		LocalDate earlier = today().minusDays(4);
		assertEquals(204, withdraw(sale, id, withdrawal("EXTERIOR", later, "MESSAGE", "The owner wrote about the outside."))
				.status());
		assertEquals(204, withdraw(sale, id, withdrawal("BOTH", earlier, "EMAIL", "The owner emailed about all photos."))
				.status());
		Map<String, Object> row = agreementRow(id);
		assertEquals(Date.valueOf(earlier), row.get("interior_photos_withdrawn_on"));
		assertEquals(Date.valueOf(later), row.get("exterior_photos_withdrawn_on"));
		assertEquals(2, recordRows(id).size());
		long version = rowVersion(id);
		int outbox = outboxRows(chain.unitId());

		Result third = withdraw(sale, id, withdrawal("INTERIOR", today().minusDays(6), "PHONE_CALL",
				"The owner called again."));

		assertEquals(204, third.status(), third.rawBody());
		List<Map<String, Object>> records = recordRows(id);
		assertEquals(List.of("EXTERIOR", "BOTH", "INTERIOR"), records.stream().map(record -> record.get("withdrawal_type"))
				.toList());
		assertEquals(3, eventCount(id, "PHOTO_CONSENT_WITHDRAWN"));
		assertEquals(outbox + 1, outboxRows(chain.unitId()));
		Map<String, Object> after = agreementRow(id);
		assertEquals(version + 1, ((Number) after.get("version")).longValue());
		assertEquals(Date.valueOf(earlier), after.get("interior_photos_withdrawn_on"));
		assertEquals(Date.valueOf(later), after.get("exterior_photos_withdrawn_on"));
	}

	/**
	 * PW-7 (US-7 AC-4; BR-14): recording deletes nothing (versions, fees, history and access rows as before, one history
	 * row more); a later termination keeps the records and their dates.
	 */
	@Test
	void record_thenTerminate_nothingDeletedRecordsKept() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		List<Map<String, Object>> versions = versionRows(id);
		List<Map<String, Object>> fees = feeRows(id);
		List<String> history = events(id);
		int access = accessRows(id);

		Result answer = withdraw(sale, id, withdrawal("BOTH", today(), "IN_PERSON", "The owner said it at the unit."));

		assertEquals(204, answer.status(), answer.rawBody());
		assertEquals(versions, versionRows(id));
		assertEquals(fees, feeRows(id));
		List<String> after = events(id);
		assertEquals(history.size() + 1, after.size());
		assertEquals(history, after.subList(0, history.size()));
		assertEquals(access, accessRows(id));
		List<Map<String, Object>> records = recordRows(id);
		assertEquals(1, records.size());

		Result termination = terminate(sale, id, ownerWithdrew());

		assertEquals(204, termination.status(), termination.rawBody());
		assertEquals("TERMINATED", status(id));
		assertEquals(records, recordRows(id));
		Map<String, Object> row = agreementRow(id);
		assertEquals(Date.valueOf(today()), row.get("interior_photos_withdrawn_on"));
		assertEquals(Date.valueOf(today()), row.get("exterior_photos_withdrawn_on"));
	}

	/** PW-8 (BR-17): the termination works after a record; the list answer of the agreement shows no record value. */
	@Test
	void record_thenTerminateAndList_listShowsNoRecord() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		LocalDate reported = today().minusDays(17);
		Result recorded = withdraw(sale, id, withdrawal("EXTERIOR", reported, "MESSAGE",
				"Zebra list source: the owner's cousin phoned."));
		assertEquals(204, recorded.status(), recorded.rawBody());

		Result termination = terminate(sale, id, unitLet());

		assertEquals(204, termination.status(), termination.rawBody());
		assertEquals("TERMINATED", status(id));
		Result list = api.get(sale, AGREEMENTS + "?size=50");
		assertEquals(200, list.status(), list.rawBody());
		List<String> listed = new ArrayList<>();
		list.body().path("items").forEach(item -> listed.add(item.path("agreementId").asString()));
		assertTrue(listed.contains(id), list.rawBody());
		for (String value : List.of("Zebra", reported.toString(), "photoConsentWithdrawals")) {
			assertFalse(list.rawBody().contains(value), value + " in " + list.rawBody());
		}
	}

	/**
	 * ST-1 (BR-5; S9a-D6): a record raises the row version, so a cancel with the data version read before it answers 409
	 * CONCURRENT_MODIFICATION; with the version read again it succeeds.
	 */
	@Test
	void cancel_dataVersionReadBeforeRecord_concurrentModificationThenSucceeds() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		long read = rowVersion(id);
		Result recorded = withdraw(sale, id, withdrawal("INTERIOR", today(), "PHONE_CALL", "The owner called."));
		assertEquals(204, recorded.status(), recorded.rawBody());

		assertCode(409, "CONCURRENT_MODIFICATION", cancel(sale, id, read));
		assertEquals("DRAFTING", status(id));
		Result again = cancel(sale, id, rowVersion(id));

		assertEquals(204, again.status(), again.rawBody());
		assertEquals("CANCELLED", status(id));
		assertEquals(1, recordRows(id).size());
	}

	/** PH-1 (BR-17; S9a-D9): the history answers PHOTO_CONSENT_WITHDRAWN with the actor's name and nothing of the record. */
	@Test
	void history_photoConsentWithdrawn_actorNameNoRecordValue() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		LocalDate reported = today().minusDays(23);
		Result recorded = withdraw(sale, id, withdrawal("EXTERIOR", reported, "MESSAGE",
				"Zebra history source: a neighbour passed it on."));
		assertEquals(204, recorded.status(), recorded.rawBody());

		Result history = api.get(manager, AGREEMENTS + "/" + id + "/history");

		assertEquals(200, history.status(), history.rawBody());
		JsonNode entries = history.body().path("entries");
		JsonNode newest = entries.path(0);
		assertEquals("PHOTO_CONSENT_WITHDRAWN 1 STAFF " + fullName(sale), newest.path("type").asString() + " "
				+ newest.path("versionNo").asInt() + " " + newest.path("actorType").asString() + " "
				+ newest.path("actorName").asString());
		entries.forEach(entry -> assertEquals(List.of("actorName", "actorType", "occurredAt", "type", "versionNo"),
				sortedKeys(entry), entry.toString()));
		for (String secret : List.of("Zebra", reported.toString(), "MESSAGE", "EXTERIOR", sale.userId())) {
			assertFalse(history.rawBody().contains(secret), secret + " in " + history.rawBody());
		}
	}

	// ==================== the withdrawal over HTTP ====================

	Result withdraw(TestUser caller, String agreementId, Map<String, Object> body) throws Exception {
		return api.post(caller, AGREEMENTS + "/" + agreementId + "/photo-consent-withdrawals", body);
	}

	static Map<String, Object> withdrawal(String type, LocalDate reportedOn, String channel, String source) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", type);
		body.put("reportedOn", reportedOn == null ? null : reportedOn.toString());
		body.put("channel", channel);
		body.put("source", source);
		return body;
	}

	/** The agreement's record rows, oldest first. */
	List<Map<String, Object>> recordRows(String agreementId) {
		return jdbc.queryForList("select * from brokerage_agreement_photo_consent_withdrawals where agreement_id = ?"
				+ " order by recorded_at, id", agreementId);
	}

	/** A 400 VALIDATION_FAILED with exactly one entry on the field; answers the result. */
	private static Result assertEntry(Result answer, String field, List<String> allowedOrNull) {
		assertValidation(answer, field, allowedOrNull);
		return answer;
	}

	/** A 400 MALFORMED_REQUEST without an entry; answers the result. */
	private static Result assertMalformedAnswer(Result answer) {
		assertMalformed(answer);
		return answer;
	}

	private List<Map<String, Object>> versionRows(String agreementId) {
		return jdbc.queryForList("select * from brokerage_agreement_versions where agreement_id = ? order by version_no",
				agreementId);
	}

	private List<Map<String, Object>> feeRows(String agreementId) {
		return jdbc.queryForList("select f.* from brokerage_agreement_version_fees f join brokerage_agreement_versions v"
				+ " on v.id = f.version_id where v.agreement_id = ? order by v.version_no, f.fee_no", agreementId);
	}

	private String fullName(TestUser user) {
		return jdbc.queryForObject("select full_name from users where id = ?", String.class, user.userId());
	}

	private static List<String> sortedKeys(JsonNode node) {
		List<String> keys = new ArrayList<>();
		node.properties().forEach(entry -> keys.add(entry.getKey()));
		return keys.stream().sorted().toList();
	}
}
