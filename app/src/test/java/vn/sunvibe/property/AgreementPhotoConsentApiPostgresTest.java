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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.shared.outbox.UnitAdvertisingChangedEvent;

/**
 * The recorded withdrawal of the photo permission over HTTP on PostgreSQL (brokerage-agreement US-7, BR-9, BR-12, BR-16,
 * BR-17, E-18; E05-S9b spec 3.1 to 3.4, 4.1; PW-1 to PW-8, ST-1, PH-1): who records it, on which states, the item off
 * from the commit while the other stays on, the four stages of a refused body, and nothing deleted. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class AgreementPhotoConsentApiPostgresTest extends AgreementStopApiTestBase {

	private static final List<String> TYPES = List.of("INTERIOR", "EXTERIOR", "BOTH");
	private static final List<String> CHANNELS = List.of("PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER");
	private static final String SOURCE = "Zebra call from the owner's phone.";
	private static final String EVENT = "PHOTO_CONSENT_WITHDRAWN";

	@Override
	String phonePrefix() {
		return "0825";
	}

	/** PW-1: one record, its item off for the public and the other one on, one history row, one event for each consumer. */
	@Test
	void record_interiorByAssignedSale_itemOffExteriorOn() throws Exception {
		Chain chain = inEffectWithBothPhotos();
		String id = chain.agreementId();
		JsonNode before = detail(sale, id).path("advertising").path("photoConsent");
		assertTrue(before.path("interior").asBoolean(), before.toString());
		assertTrue(before.path("exterior").asBoolean(), before.toString());
		WriteSnapshot stored = snapshot(id);
		int listing = listingRows(chain.unitId());
		Instant start = Instant.now().truncatedTo(ChronoUnit.MICROS);

		Result answer = withdraw(sale, id, withdrawal("INTERIOR", today(), "PHONE_CALL", "  " + SOURCE + " "));

		assertEquals(204, answer.status(), answer.rawBody());
		assertEquals("", answer.response().body());
		assertEquals(List.of("INTERIOR " + today() + " PHONE_CALL " + sale.userId() + " " + SOURCE), records(id));
		Instant recordedAt = jdbc.queryForObject("select recorded_at from brokerage_agreement_photo_consent_withdrawals"
				+ " where agreement_id = ?", Timestamp.class, id).toInstant();
		assertFalse(recordedAt.isBefore(start), recordedAt + " before " + start);
		assertFalse(recordedAt.isAfter(Instant.now().plusMillis(1)), recordedAt.toString());
		Map<String, Object> row = agreementRow(id);
		assertEquals(today(), interiorDate(row));
		assertNull(exteriorDate(row));
		assertEquals(stored.rowVersion() + 1, rowVersion(id));
		assertEquals("ACTIVE", row.get("status"));
		assertEquals(1, eventCount(id, EVENT));
		assertEquals(EVENT + " 1 " + sale.userId(), events(id).getLast());
		assertEquals(recordedAt, eventAt(id, EVENT));
		assertEquals(stored.outboxRows() + 1, outboxRows(chain.unitId()));
		assertEquals(listing + 1, listingRows(chain.unitId()));
		for (String consumer : List.of(AgreementStopTestSubscription.CONSUMER,
				AgreementStopTestSubscription.LISTING_UNIT_ADVERTISING)) {
			assertEquals(UnitAdvertisingChangedEvent.TYPE + " {\"unitId\": \"" + chain.unitId() + "\"}",
					jdbc.queryForObject("select event_type || ' ' || payload::text from outbox_events where aggregate_id = ?"
							+ " and consumer = ? order by id desc limit 1", String.class, chain.unitId(), consumer), consumer);
		}
		JsonNode advertising = detail(sale, id).path("advertising");
		assertTrue(advertising.path("allowed").asBoolean(), advertising.toString());
		assertFalse(advertising.path("photoConsent").path("interior").asBoolean(), advertising.toString());
		assertTrue(advertising.path("photoConsent").path("exterior").asBoolean(), advertising.toString());
	}

	/** PW-2: a manager who sees the lead records it too, and the record names them. */
	@Test
	void record_leaderAndAdmin_recorderNamed() throws Exception {
		for (TestUser recorder : List.of(leader, admin)) {
			Chain chain = drafted(today().plusDays(10), today().plusMonths(6));

			Result answer = withdraw(recorder, chain.agreementId(), withdrawal());

			assertEquals(204, answer.status(), answer.rawBody());
			assertEquals(List.of("INTERIOR " + today() + " PHONE_CALL " + recorder.userId() + " " + SOURCE),
					records(chain.agreementId()));
			assertEquals(EVENT + " 1 " + recorder.userId(), events(chain.agreementId()).getLast());
		}
	}

	/**
	 * PW-2: a SALE who is not the assignee, a landlord, nobody signed in, an id that is unknown or none, and a lead the
	 * caller no longer sees; the last request, sent by the new assignee, is the same and is recorded.
	 */
	@Test
	void record_otherCallers_unauthorizedForbiddenNotFound() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		WriteSnapshot before = snapshot(id);

		Result otherSales = withdraw(otherSale, id, withdrawal());
		assertCode(404, "NOT_FOUND", otherSales);
		assertCode(403, "FORBIDDEN", withdraw(chain.owner(), id, withdrawal()));
		assertCode(401, "UNAUTHORIZED", withdraw(null, id, withdrawal()));
		Result unknown = withdraw(sale, "01JUNKNOWN0000000000000000", withdrawal());
		Result malformed = withdraw(sale, "not-an-id", withdrawal());
		for (Result answer : List.of(unknown, malformed)) {
			assertCode(404, "NOT_FOUND", answer);
			assertEquals(otherSales.body().path("message"), answer.body().path("message"));
			assertEquals(otherSales.body().path("errors"), answer.body().path("errors"));
		}
		fixture.checklists().reassign(leader, chain.leadId(), otherSale);
		assertCode(404, "NOT_FOUND", withdraw(sale, id, withdrawal()));
		assertNothingRecorded(before);

		Result answer = withdraw(otherSale, id, withdrawal());
		assertEquals(204, answer.status(), answer.rawBody());
		assertEquals(List.of("INTERIOR " + today() + " PHONE_CALL " + otherSale.userId() + " " + SOURCE), records(id));
	}

	/** S9b-D16: a field the body does not declare is ignored; the recorder is the signed-in caller, and no version is read. */
	@Test
	void record_undeclaredFields_ignoredCallerIsTheRecorder() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		Map<String, Object> body = withdrawal();
		body.put("recordedBy", admin.userId());
		body.put("recordedByUserId", admin.userId());
		body.put("expectedDataVersion", 999);

		Result answer = withdraw(sale, chain.agreementId(), body);

		assertEquals(204, answer.status(), answer.rawBody());
		assertEquals(sale.userId(), jdbc.queryForObject("select recorded_by from"
				+ " brokerage_agreement_photo_consent_withdrawals where agreement_id = ?", String.class, chain.agreementId()));
	}

	/** PW-3: every state that has not ended, an activated version waiting to start included; the state stays. */
	@Test
	void record_unfinishedStates_recordedStatusKept() throws Exception {
		LocalDate start = today().plusDays(10);
		LocalDate end = today().plusMonths(6);
		Chain drafting = drafted(start, end);
		Chain awaiting = sent(start, end);
		Chain notStarted = activated(start, end);
		assertEquals("ACTIVATED", versionStatus(notStarted.agreementId(), 1));
		Chain suspended = inEffect();
		suspended(manager, suspended.agreementId());
		Map<Chain, String> states = new LinkedHashMap<>();
		states.put(drafting, "DRAFTING");
		states.put(awaiting, "AWAITING_CONFIRMATION");
		states.put(notStarted, "ACTIVE");
		states.put(suspended, "SUSPENDED");

		for (Map.Entry<Chain, String> state : states.entrySet()) {
			String id = state.getKey().agreementId();
			assertEquals(state.getValue(), status(id));
			String version = versionStatus(id, 1);

			Result answer = withdraw(sale, id, withdrawal("EXTERIOR", today(), "MESSAGE", SOURCE));

			assertEquals(204, answer.status(), state.getValue() + " " + answer.rawBody());
			assertEquals(state.getValue(), status(id));
			assertEquals(version, versionStatus(id, 1));
			assertEquals(List.of("EXTERIOR " + today() + " MESSAGE " + sale.userId() + " " + SOURCE), records(id));
			assertNull(interiorDate(agreementRow(id)), state.getValue());
			assertEquals(today(), exteriorDate(agreementRow(id)), state.getValue());
		}
	}

	/** PW-4: an agreement that has ended takes no record. */
	@Test
	void record_endedStates_agreementEnded() throws Exception {
		Chain terminated = drafted(today().plusDays(10), today().plusMonths(6));
		assertEquals(204, terminate(sale, terminated.agreementId(), ownerWithdrew()).status());
		Chain cancelled = drafted(today().plusDays(10), today().plusMonths(6));
		assertEquals(204, cancel(sale, cancelled.agreementId(), rowVersion(cancelled.agreementId())).status());
		Chain expired = inEffect();
		movePeriod(expired.agreementId(), 1, today().minusMonths(3), today().minusDays(1));
		commands.storeDueExpiries();
		Map<Chain, String> states = new LinkedHashMap<>();
		states.put(terminated, "TERMINATED");
		states.put(cancelled, "CANCELLED");
		states.put(expired, "EXPIRED");

		for (Map.Entry<Chain, String> state : states.entrySet()) {
			String id = state.getKey().agreementId();
			assertEquals(state.getValue(), status(id));
			WriteSnapshot before = snapshot(id);

			for (TestUser caller : List.of(sale, manager)) {
				Result refused = withdraw(caller, id, withdrawal());
				assertCode(409, "AGREEMENT_ENDED", refused);
				assertEquals(0, refused.body().path("errors").size(), refused.rawBody());
			}
			assertNothingRecorded(before);
		}
	}

	/**
	 * PW-5 (spec 4.1): the four stages of a refused body and their order, one entry each; no answer and no log line holds
	 * what was sent, and nothing is written.
	 */
	@Test
	void record_badBody_stageOrderNothingWritten(CapturedOutput output) throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		WriteSnapshot before = snapshot(id);
		int mark = output.getOut().length();
		List<Result> answers = new ArrayList<>();
		LocalDate tomorrow = today().plusDays(1);
		String tooLong = "Zebra" + "z".repeat(496);

		// stage 1: the body cannot be read
		answers.add(malformed(postRaw(sale, AGREEMENTS + "/" + id + "/photo-consent-withdrawals", "Zebra, not json")));
		answers.add(malformed(withdraw(sale, id, with("type", Map.of("name", "INTERIOR")))));
		Result badDate = malformed(withdraw(sale, id, with("reportedOn", "2026-13-45")));
		assertFalse(badDate.rawBody().contains("2026-13-45"), badDate.rawBody());
		answers.add(badDate);
		// stage 2: the source's length as sent
		answers.add(refused(withdraw(sale, id, with("source", tooLong)), "source", null));
		// stage 3: the codes and the missing values
		answers.add(refused(withdraw(sale, id, without("type")), "type", TYPES));
		answers.add(refused(withdraw(sale, id, with("type", "FORGOTTEN_TYPE")), "type", TYPES));
		answers.add(refused(withdraw(sale, id, without("reportedOn")), "reportedOn", null));
		answers.add(refused(withdraw(sale, id, without("channel")), "channel", CHANNELS));
		answers.add(refused(withdraw(sale, id, with("channel", "LETTER_POST")), "channel", CHANNELS));
		// stage 4: the date's bounds, then the source's text
		answers.add(refused(withdraw(sale, id, with("reportedOn", "1999-12-31")), "reportedOn", null));
		answers.add(refused(withdraw(sale, id, with("reportedOn", tomorrow.toString())), "reportedOn", null));
		answers.add(refused(withdraw(sale, id, without("source")), "source", null));
		for (String source : List.of("   ", "Zebra\u0000call", "Zebra\u202Ecall")) {
			answers.add(refused(withdraw(sale, id, with("source", source)), "source", null));
		}
		// a request with several faults answers by its first stage
		answers.add(refused(withdraw(sale, id, withdrawal(null, today(), "PHONE_CALL", tooLong)), "source", null));
		answers.add(refused(withdraw(sale, id, withdrawal("BOTH", tomorrow, "LETTER_POST", SOURCE)), "channel", CHANNELS));
		answers.add(refused(withdraw(sale, id, withdrawal(null, today(), "PHONE_CALL", null)), "type", TYPES));

		assertNothingRecorded(before);
		List<String> sent = List.of("Zebra", "zzzzzzzzzz", "FORGOTTEN_TYPE", "LETTER_POST");
		for (Result answer : answers) {
			for (String value : sent) {
				assertFalse(answer.rawBody().contains(value), value + " in " + answer.rawBody());
			}
		}
		String logged = output.getOut().substring(mark);
		for (String value : sent) {
			assertFalse(logged.contains(value), value + " in the output");
		}
		assertFalse(logged.contains("PHONE_CALL"), "the channel in the output");
	}

	/** PW-6: every record is kept; the agreement keeps the later date of each item, whatever the order they came in. */
	@Test
	void record_severalRecords_allKeptLaterDatePerItem() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		LocalDate earlier = today().minusDays(2);
		LocalDate earliest = today().minusDays(5);
		assertRecorded(chain, "EXTERIOR", today(), null, today());
		assertRecorded(chain, "BOTH", earlier, earlier, today());

		// the item is already off since a later day: recorded all the same
		assertRecorded(chain, "INTERIOR", earliest, earlier, today());

		assertEquals(List.of("EXTERIOR " + today(), "BOTH " + earlier, "INTERIOR " + earliest),
				jdbc.queryForList("select withdrawal_type || ' ' || reported_on from"
						+ " brokerage_agreement_photo_consent_withdrawals where agreement_id = ? order by recorded_at, id",
						String.class, id));
		assertEquals(3, eventCount(id, EVENT));
	}

	/** PW-7, PW-8: recording changes no version, fee, earlier history row or access row; a termination keeps the records. */
	@Test
	void record_deletesNothing_terminationKeepsTheRecords() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		List<Map<String, Object>> versions = versions(id);
		List<Map<String, Object>> fees = fees(id);
		assertFalse(fees.isEmpty());
		List<Map<String, Object>> history = history(id);
		List<Map<String, Object>> access = access(id);
		assertEquals(204, withdraw(sale, id, withdrawal("BOTH", today(), "IN_PERSON", SOURCE)).status());

		assertEquals(versions, versions(id));
		assertEquals(fees, fees(id));
		List<Map<String, Object>> after = history(id);
		assertEquals(history.size() + 1, after.size());
		assertEquals(history, after.subList(0, history.size()));
		assertEquals(access, access(id));
		List<String> records = records(id);

		Result terminated = terminate(sale, id, ownerWithdrew());

		assertEquals(204, terminated.status(), terminated.rawBody());
		assertEquals("TERMINATED", status(id));
		assertEquals(List.of("BOTH " + today() + " IN_PERSON " + sale.userId() + " " + SOURCE), records);
		assertEquals(records, records(id));
		assertEquals(today(), interiorDate(agreementRow(id)));
		assertEquals(today(), exteriorDate(agreementRow(id)));
	}

	/** ST-1: a cancel pressed on what was read before a record is stale; read again, it is done. */
	@Test
	void cancel_dataVersionReadBeforeARecord_staleThenDone() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		long read = detail(sale, id).path("dataVersion").asLong();
		assertEquals(rowVersion(id), read);
		assertEquals(204, withdraw(sale, id, withdrawal()).status());

		assertCode(409, "CONCURRENT_MODIFICATION", cancel(sale, id, read));
		assertEquals("DRAFTING", status(id));

		Result again = cancel(sale, id, detail(sale, id).path("dataVersion").asLong());
		assertEquals(204, again.status(), again.rawBody());
		assertEquals("CANCELLED", status(id));
	}

	/** PH-1: the history says that a withdrawal was recorded, by whom and when; nothing of what the owner said. */
	@Test
	void history_afterARecord_eventWithoutItsValues() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		LocalDate reportedOn = today().minusDays(40);
		assertEquals(204, withdraw(sale, chain.agreementId(), withdrawal("INTERIOR", reportedOn, "IN_PERSON", SOURCE))
				.status());

		Result answer = api.get(sale, AGREEMENTS + "/" + chain.agreementId() + "/history");

		assertEquals(200, answer.status(), answer.rawBody());
		List<JsonNode> recorded = new ArrayList<>();
		answer.body().path("entries").forEach(entry -> {
			if (EVENT.equals(entry.path("type").asString())) {
				recorded.add(entry);
			}
		});
		assertEquals(1, recorded.size(), answer.rawBody());
		JsonNode entry = recorded.getFirst();
		assertEquals(List.of("actorName", "actorType", "occurredAt", "type", "versionNo"),
				AcquisitionApiTestSupport.fieldNames(entry).stream().sorted().toList());
		assertEquals("STAFF", entry.path("actorType").asString());
		assertEquals(jdbc.queryForObject("select full_name from users where id = ?", String.class, sale.userId()),
				entry.path("actorName").asString());
		assertEquals(1, entry.path("versionNo").asInt());
		for (String value : List.of("Zebra", "IN_PERSON", "INTERIOR", reportedOn.toString())) {
			assertFalse(answer.rawBody().contains(value), value + " in " + answer.rawBody());
		}
	}

	/** PD-2: the staff detail answers each record with its five fields, the newest first, and the caller's hint. */
	@Test
	void detail_records_keysExactlyNewestFirst() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		String id = chain.agreementId();
		JsonNode none = detail(sale, id);
		assertEquals("[]", none.path("photoConsentWithdrawals").toString());
		assertFalse(none.path("morePhotoConsentWithdrawals").asBoolean(true), none.toString());
		assertTrue(none.path("viewerMayRecordPhotoConsentWithdrawal").asBoolean(), none.toString());
		assertEquals(204, withdraw(sale, id, withdrawal("EXTERIOR", today(), "EMAIL", "Zebra mail.")).status());
		assertEquals(204, withdraw(manager, id, withdrawal("BOTH", today().minusDays(3), "OTHER", SOURCE)).status());

		JsonNode detail = detail(sale, id);

		JsonNode records = detail.path("photoConsentWithdrawals");
		assertEquals(2, records.size(), detail.toString());
		for (JsonNode record : records) {
			assertEquals(List.of("channel", "recordedAt", "reportedOn", "source", "type"),
					AcquisitionApiTestSupport.fieldNames(record).stream().sorted().toList());
		}
		JsonNode newest = records.path(0);
		assertEquals("BOTH", newest.path("type").asString());
		assertEquals(today().minusDays(3).toString(), newest.path("reportedOn").asString());
		assertEquals("OTHER", newest.path("channel").asString());
		assertEquals(SOURCE, newest.path("source").asString());
		assertEquals(jdbc.queryForObject("select max(recorded_at) from brokerage_agreement_photo_consent_withdrawals where"
				+ " agreement_id = ?", Timestamp.class, id).toInstant(), Instant.parse(newest.path("recordedAt").asString()));
		assertEquals("Zebra mail.", records.path(1).path("source").asString());
		assertFalse(detail.path("morePhotoConsentWithdrawals").asBoolean(true), detail.toString());

		assertEquals(204, terminate(sale, id, ownerWithdrew()).status());
		JsonNode ended = detail(sale, id);
		assertEquals(2, ended.path("photoConsentWithdrawals").size(), ended.toString());
		assertFalse(ended.path("viewerMayRecordPhotoConsentWithdrawal").asBoolean(true), ended.toString());
	}

	/** PW-8: the list, which every staff member who sees the lead reads, answers nothing of a record. */
	@Test
	void list_afterARecord_holdsNoRecordValue() throws Exception {
		Chain chain = drafted(today().plusDays(10), today().plusMonths(6));
		LocalDate reportedOn = today().minusDays(40);
		assertEquals(204, withdraw(sale, chain.agreementId(), withdrawal("INTERIOR", reportedOn, "IN_PERSON", SOURCE))
				.status());

		Result answer = api.get(sale, AGREEMENTS);

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.rawBody().contains(chain.agreementId()), answer.rawBody());
		for (String value : List.of("Zebra", "IN_PERSON", "INTERIOR", reportedOn.toString(), "photoConsent",
				"PhotoConsent")) {
			assertFalse(answer.rawBody().contains(value), value + " in " + answer.rawBody());
		}
	}

	// ==================== the request ====================

	private Result withdraw(TestUser caller, String agreementId, Map<String, Object> body) throws Exception {
		return api.post(caller, AGREEMENTS + "/" + agreementId + "/photo-consent-withdrawals", body);
	}

	private static Map<String, Object> withdrawal(String type, LocalDate reportedOn, String channel, String source) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", type);
		body.put("reportedOn", reportedOn == null ? null : reportedOn.toString());
		body.put("channel", channel);
		body.put("source", source);
		return body;
	}

	/** The interior and common areas, withdrawn today by phone. */
	private static Map<String, Object> withdrawal() {
		return withdrawal("INTERIOR", today(), "PHONE_CALL", SOURCE);
	}

	private static Map<String, Object> with(String field, Object value) {
		Map<String, Object> body = withdrawal();
		body.put(field, value);
		return body;
	}

	private static Map<String, Object> without(String field) {
		Map<String, Object> body = withdrawal();
		body.remove(field);
		return body;
	}

	private static Result malformed(Result answer) {
		assertMalformed(answer);
		return answer;
	}

	private static Result refused(Result answer, String field, List<String> allowedOrNull) {
		assertValidation(answer, field, allowedOrNull);
		return answer;
	}

	// ==================== fixtures ====================

	/** An agreement in effect from today whose version 1 allows both kinds of photo; the shared draft allows one. */
	private Chain inEffectWithBothPhotos() throws Exception {
		Chain chain = drafted(today(), today().plusMonths(6));
		String id = chain.agreementId();
		Map<String, Object> draft = AgreementFeePolicyApiPostgresTest.complete(rowVersion(id));
		draft.put("startDate", today().toString());
		draft.put("endDate", today().plusMonths(6).toString());
		draft.put("exteriorPhotoConsent", true);
		Result saved = api.put(sale, AGREEMENTS + "/" + id + "/draft", draft);
		assertEquals(204, saved.status(), saved.rawBody());
		send(id);
		confirm(chain.owner(), id, 1);
		Result activated = activate(admin, id);
		assertEquals(204, activated.status(), activated.rawBody());
		return chain;
	}

	// ==================== what is stored ====================

	/** The agreement's records, oldest first, as "type day channel recorder source". */
	private List<String> records(String agreementId) {
		return jdbc.queryForList("select withdrawal_type || ' ' || reported_on || ' ' || channel || ' ' || recorded_by"
				+ " || ' ' || source from brokerage_agreement_photo_consent_withdrawals where agreement_id = ?"
				+ " order by recorded_at, id", String.class, agreementId);
	}

	/** The unit's outbox rows of listing's consumer; the base counts the test consumer's. */
	private int listingRows(String unitId) {
		return count("select count(*) from outbox_events where aggregate_id = ? and consumer = ?", unitId,
				AgreementStopTestSubscription.LISTING_UNIT_ADVERTISING);
	}

	private void assertNothingRecorded(WriteSnapshot before) {
		assertNothingWritten(before);
		assertEquals(List.of(), records(before.agreementId()));
		Map<String, Object> row = agreementRow(before.agreementId());
		assertNull(interiorDate(row));
		assertNull(exteriorDate(row));
	}

	/** Records the item; one record, history row and event more, the row's version up by one, these dates on the row. */
	private void assertRecorded(Chain chain, String type, LocalDate reportedOn, LocalDate interiorOrNull,
			LocalDate exteriorOrNull) throws Exception {
		String id = chain.agreementId();
		WriteSnapshot before = snapshot(id);
		int listing = listingRows(chain.unitId());
		int records = records(id).size();

		Result answer = withdraw(sale, id, withdrawal(type, reportedOn, "PHONE_CALL", SOURCE));

		assertEquals(204, answer.status(), answer.rawBody());
		WriteSnapshot after = snapshot(id);
		assertEquals(before.rowVersion() + 1, after.rowVersion());
		assertEquals(before.status(), after.status());
		assertEquals(before.events() + 1, after.events());
		assertEquals(before.outboxRows() + 1, after.outboxRows());
		assertEquals(listing + 1, listingRows(chain.unitId()));
		assertEquals(records + 1, records(id).size());
		Map<String, Object> row = agreementRow(id);
		assertEquals(interiorOrNull, interiorDate(row));
		assertEquals(exteriorOrNull, exteriorDate(row));
	}

	private static LocalDate interiorDate(Map<String, Object> row) {
		return date(row, "interior_photos_withdrawn_on");
	}

	private static LocalDate exteriorDate(Map<String, Object> row) {
		return date(row, "exterior_photos_withdrawn_on");
	}

	/** The date of that column, which the row must have. */
	private static LocalDate date(Map<String, Object> row, String column) {
		assertTrue(row.containsKey(column), column);
		Date value = (Date) row.get(column);
		return value == null ? null : value.toLocalDate();
	}

	private List<Map<String, Object>> versions(String agreementId) {
		return jdbc.queryForList("select * from brokerage_agreement_versions where agreement_id = ? order by version_no",
				agreementId);
	}

	private List<Map<String, Object>> fees(String agreementId) {
		return jdbc.queryForList("select f.* from brokerage_agreement_version_fees f join brokerage_agreement_versions v"
				+ " on v.id = f.version_id where v.agreement_id = ? order by v.version_no, f.fee_no", agreementId);
	}

	private List<Map<String, Object>> history(String agreementId) {
		return jdbc.queryForList("select * from brokerage_agreement_events where agreement_id = ? order by id", agreementId);
	}

	private List<Map<String, Object>> access(String agreementId) {
		return jdbc.queryForList("select * from brokerage_agreement_access_logs where agreement_id = ? order by id",
				agreementId);
	}
}
