package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * An independent manager refuses the evidence on paper (property-create paper-owner spec 4.4; property-create BR-28), with the
 * switch on. Who may do it: {@link PaperCheckApiPostgresTest}, over every path of a check. Needs Docker.
 */
class PaperRefusalApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Từ Chối";
	private static final List<String> COUNTING = List.of("DOCUMENT_MISMATCH", "LANDLORD_DENIED", "OTHER_PERSON", "OTHER");

	@Override
	String phonePrefix() {
		return "0849";
	}

	/** Evidence that waits, of a landlord nobody knew. */
	private String waiting(String text) throws Exception {
		String lead = selectedHouse(text).leadId();
		recorded(lead, NAME, recordPhone());
		return lead;
	}

	private Map<String, Object> proof(String proofId) {
		return jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", proofId);
	}

	private void assertNotRefused(int status, String code, String leadId, Map<String, Object> body, String... fields) throws Exception {
		assertNothingStored(status, code, leadId, () -> refusePaper(manager, leadId, body), fields);
	}

	@Test
	void refuse_endsTheEvidence() throws Exception {
		String lead = waiting("Refuse Ends");
		Map<String, Object> before = evidenceInForce(lead);
		String id = (String) before.get("id");
		Map<String, Object> body = with(refusal(checkContextOk(manager, lead), "LANDLORD_DENIED"), "leadSentBy", "OTHER_NOT_STAFF");

		Result answer = refusePaper(manager, lead, body);

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.header("Cache-Control").contains("no-store"), answer.header("Cache-Control"));
		assertEquals("DRAFT", answer.body().path("status").asString(), answer.rawBody());
		assertEquals("REFUSED", answer.body().path("paperOwner").path("state").asString());
		assertTrue(answer.body().path("version").asLong() > (Long) body.get("expectedVersion"), answer.rawBody());
		Map<String, Object> stored = proof(id);
		new TreeMap<>(Map.of("owner_check", "REFUSED", "refusal_reason", "LANDLORD_DENIED", "lead_sent_by", "OTHER_NOT_STAFF",
				"owner_check_by_user_id", manager.userId(), "owner_check_basis", body.get("basis"), "name_on_document", NAME,
				"typed_phone", before.get("typed_phone"))).forEach((column, value) -> assertEquals(value, stored.get(column), column));
		assertNotNull(stored.get("voided_at"));
		for (String ofACall : List.of("confirmed_at", "statement_version", "check_method", "numbers_used")) {
			assertNull(stored.get(ofACall), ofACall);
		}
	}

	/** One refusal that counts for a person and a lead, whatever the reason; the others leave it open (PL-27). */
	@Test
	void refuse_reasonsAndCount() throws Exception {
		for (String reason : COUNTING) {
			String lead = waiting("Refuse Count " + reason);
			String phone = (String) evidenceInForce(lead).get("typed_phone");
			assertEquals(reason, paperRefused(manager, lead, reason).path("paperOwner").path("refusalReason").asString());

			recorded(lead, NAME, phone);
			assertTrue(checkContextOk(manager, lead).path("countingRefusalUsed").asBoolean());
			for (String again : COUNTING) {
				assertNotRefused(403, "OWNER_CHECK_NOT_ALLOWED", lead, refusal(checkContextOk(manager, lead), again));
			}
			assertEquals(0, accessRows(lead, DENIED), "a second refusal is no attempt of somebody who may not check");
			SurveyApiTestSupport.ok(accept(manager, lead, meeting(checkContextOk(manager, lead))));
		}

		String lead = waiting("Refuse No Count");
		String phone = (String) evidenceInForce(lead).get("typed_phone");
		for (String reason : List.of("DOCUMENT_MISSING", "OUT_OF_SCOPE", "PHONE_OUTDATED", "DOCUMENT_MISSING")) {
			if (reason.equals("PHONE_OUTDATED")) {
				paperOwners().phone(partyOf(lead), recordPhone());
			}
			assertEquals(reason, paperRefused(manager, lead, reason).path("paperOwner").path("refusalReason").asString());
			recorded(lead, NAME, phone);
			assertFalse(checkContextOk(manager, lead).path("countingRefusalUsed").asBoolean(true), reason);
		}
		paperRefused(manager, lead, "OTHER");
		recorded(lead, NAME, phone);
		paperRefused(admin, lead, "OTHER");
	}

	/** An account confirmed on this lead, and this checker refused it. */
	private Passed accountRefused(TestUser checker, String text) throws Exception {
		Passed passed = house(unique(text));
		onAccountPath(() -> proved(passed, owner()));
		SurveyApiTestSupport.ok(refuse(checker, passed.leadId(), proofIdOf(passed.leadId()), "Reached a stranger",
				versionOf(checker, passed.leadId())));
		return passed;
	}

	/** A refused account's confirmation uses the same one refusal (PL-27). */
	@Test
	void refuse_afterAccountRefusal_403() throws Exception {
		String lead = accountRefused(manager, "Refuse After Account").leadId();
		String phone = recordPhone();
		recorded(lead, NAME, phone);

		assertNotRefused(403, "OWNER_CHECK_NOT_ALLOWED", lead, refusal(checkContextOk(manager, lead), "OTHER_PERSON"));
		paperRefused(manager, lead, "DOCUMENT_MISSING");
		recorded(lead, NAME, phone);
		accepted(manager, lead);
	}

	/** The other way round nothing changed: the account's path never asks for a refusal of paper. */
	@Test
	void accountRefusal_afterPaperRefusal_ok() throws Exception {
		Passed first = selectedHouse("Account After Paper");
		recorded(first.leadId(), NAME, recordPhone());
		paperRefused(manager, first.leadId(), "OTHER_PERSON");
		fixture.requalify(leader, first.checklistId(), "OTHER");
		Passed second = fixture.revisit(leader, sale, first.leadId(), "WHOLE", "HOUSE", unique("Account After Paper"), "A1");

		onAccountPath(() -> {
			proved(second, owner());
			SurveyApiTestSupport.ok(refuse(manager, second.leadId(), proofIdOf(second.leadId()), "Reached a stranger",
					versionOf(manager, second.leadId())));
			return null;
		});
	}

	/** The Sale is told why, and never what the checker noted. */
	@Test
	void refuse_noteHiddenFromSale() throws Exception {
		String lead = waiting("Refuse Note");
		String note = "A cousin answered and hung up";
		SurveyApiTestSupport.ok(refusePaper(manager, lead, with(refusal(checkContextOk(manager, lead), "OTHER_PERSON"), "basis", note)));

		Result block = block(sale, lead);
		Result landlord = landlord(sale, lead);

		assertEquals("OTHER_PERSON", block.body().path("paperOwner").path("refusalReason").asString(), block.rawBody());
		assertEquals("OTHER_PERSON", landlord.body().path("refusalReason").asString(), landlord.rawBody());
		for (Result answer : List.of(block, landlord)) {
			assertFalse(answer.rawBody().contains(note), answer.rawBody());
		}
	}

	/** Evidence of an earlier survey can never be accepted, so it must still be possible to end it. */
	@Test
	void refuse_rowNoLongerCurrent_ok() throws Exception {
		Passed first = selectedHouse("Refuse Earlier Row");
		recorded(first.leadId(), NAME, recordPhone());
		String proof = proofInForce(first.leadId());
		String record = partyOf(first.leadId());
		fixture.requalify(leader, first.checklistId(), "OTHER");
		Passed second = fixture.revisit(leader, sale, first.leadId(), "WHOLE", "HOUSE", unique("Refuse Earlier Row"), "A1");
		JsonNode context = checkContextOk(manager, second.leadId());
		assertEquals(proof, context.path("proofId").asString());
		assertFalse(context.path("onCurrentIntake").asBoolean(true));

		SurveyApiTestSupport.ok(refusePaper(manager, second.leadId(), refusal(context, "OUT_OF_SCOPE")));

		assertEquals("REFUSED", proof(proof).get("owner_check"));
		assertNotNull(party(record).get("discarded_at"));
	}

	@Test
	void refuse_gateClosed_ok() throws Exception {
		String lead = waiting("Refuse On Hold");
		hold(lead);
		JsonNode context = checkContextOk(manager, lead);
		assertFalse(context.path("gateReady").asBoolean(true));

		SurveyApiTestSupport.ok(refusePaper(manager, lead, refusal(context, "DOCUMENT_MISMATCH")));
	}

	@Test
	void refuse_afterASwitchOff_ok() throws Exception {
		String lead = waiting("Refuse Switched Off");
		ports.paperPath(false);

		assertEquals("REFUSED", paperRefused(manager, lead, "OTHER").path("paperOwner").path("state").asString());
	}

	@Test
	void refuse_phoneOutdated_onlyWhenItIs() throws Exception {
		String lead = waiting("Refuse Outdated");
		JsonNode context = checkContextOk(manager, lead);
		assertNotRefused(400, "PAPER_CHECK_INCOMPLETE", lead, refusal(context, "PHONE_OUTDATED"), "reason");

		paperOwners().phone(partyOf(lead), recordPhone());

		SurveyApiTestSupport.ok(refusePaper(manager, lead, refusal(context, "PHONE_OUTDATED")));
	}

	/** Of a typed phone that the daily clean-up erased, nobody can say that it is no longer the record's (paper-owner spec 4.4). */
	@Test
	void refuse_phoneOutdated_typedPhoneErased_refused() throws Exception {
		String lead = waiting("Refuse Outdated Erased");
		paperOwners().stopAll(partyOf(lead));
		assertEquals(1, jdbc.update("update inventory_owner_proofs set name_on_document = null, typed_phone = null, typed_cleared_at = ?"
				+ " where id = ?", Timestamp.from(Instant.now()), proofInForce(lead)));
		JsonNode context = checkContextOk(manager, lead);

		assertNotRefused(400, "PAPER_CHECK_INCOMPLETE", lead, refusal(context, "PHONE_OUTDATED"), "reason");

		SurveyApiTestSupport.ok(refusePaper(manager, lead, refusal(context, "OUT_OF_SCOPE")));
	}

	/** Nobody else uses this landlord, so the number is free for whoever types it right. */
	@Test
	void refuse_unusedRecord_numberFree() throws Exception {
		String lead = waiting("Refuse Unused");
		String record = partyOf(lead);
		String phone = (String) party(record).get("phone");

		paperRefused(manager, lead, "OTHER_PERSON");

		assertEquals(List.of("CREATED", "DISCARDED"), historyOf(record));
		assertEquals(List.of(), recordsWith(phone));
		String next = selectedHouse("Refuse Unused Next").leadId();
		recorded(next, NAME, phone);
		assertFalse(record.equals(partyOf(next)));
	}

	@Test
	void refuse_usedRecord_stays() throws Exception {
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		String lead = selectedHouse("Refuse Used").leadId();
		recorded(lead, NAME, phone);
		Map<String, Object> before = party(record);

		paperRefused(manager, lead, "OTHER_PERSON");

		assertEquals(before, party(record));
		assertEquals(List.of(), historyOf(record));
	}

	/** Two leads with a new landlord: the record goes with the last evidence that names it. */
	@Test
	void refuse_recordOfAnotherLead_stays() throws Exception {
		String phone = recordPhone();
		String first = selectedHouse("Refuse Shared First").leadId();
		recorded(first, NAME, phone);
		String second = selectedHouse("Refuse Shared Second").leadId();
		recorded(second, NAME, phone);
		String record = partyOf(first);

		paperRefused(manager, first, "OTHER");
		assertNull(party(record).get("discarded_at"));

		paperRefused(manager, second, "OTHER");
		assertNotNull(party(record).get("discarded_at"));
	}

	/** What a refused check heard about the sender stays known (PL-16). */
	@Test
	void refuse_staffSentLead_countsLater() throws Exception {
		String lead = waiting("Refuse Staff Sent");
		String phone = (String) evidenceInForce(lead).get("typed_phone");
		SurveyApiTestSupport.ok(refusePaper(manager, lead,
				with(refusal(checkContextOk(manager, lead), "DOCUMENT_MISSING"), "leadSentBy", "STAFF")));
		recorded(lead, NAME, phone);

		JsonNode context = checkContextOk(manager, lead);
		assertEquals("STAFF_SENT_LEAD", context.path("leadPhoneReason").asString());
		assertRefused(400, "PAPER_CHECK_INCOMPLETE", accept(manager, lead, call(context, "LANDLORD", "LEAD_PHONE", "LANDLORD_PHONE")));
	}

	/** The same request twice: "read again", and not "you may not". */
	@Test
	void refuse_secondTime_409() throws Exception {
		String lead = waiting("Refuse Twice");
		Map<String, Object> body = refusal(checkContextOk(manager, lead), "OTHER");
		SurveyApiTestSupport.ok(refusePaper(manager, lead, body));

		assertNotRefused(409, "INTAKE_STATE", lead, body);
		recorded(lead, NAME, recordPhone());
		assertNotRefused(409, "INTAKE_STATE", lead, body);
		accepted(manager, lead);
		assertNotRefused(409, "INTAKE_STATE", lead, refusal(proofInForce(lead), "OTHER", versionOf(manager, lead)));
	}

	@Test
	void refuse_staleVersion_409() throws Exception {
		String lead = waiting("Refuse Stale");
		Map<String, Object> body = refusal(checkContextOk(manager, lead), "OTHER");

		for (int step : List.of(-1, 1)) {
			assertNotRefused(409, "CONCURRENT_MODIFICATION", lead, with(body, "expectedVersion", (Long) body.get("expectedVersion") + step));
		}
		// The version comes before the one refusal of a person, so a repeated click is told to read again
		paperRefused(manager, lead, "OTHER");
		recorded(lead, NAME, recordPhone());
		JsonNode context = checkContextOk(manager, lead);
		assertNotRefused(409, "CONCURRENT_MODIFICATION", lead,
				refusal(context.path("proofId").asString(), "OTHER", context.path("version").asLong() + 1));
	}

	@Test
	void refuse_unknownSender_400() throws Exception {
		String lead = waiting("Refuse Sender");
		Map<String, Object> body = refusal(checkContextOk(manager, lead), "OTHER");

		for (Object sender : List.of("NOBODY", "landlord", "", 0)) {
			assertNotRefused(400, "MALFORMED_REQUEST", lead, with(body, "leadSentBy", sender));
		}
		for (Object reason : List.of("WRONG", "other", "", 3)) {
			assertNotRefused(400, "MALFORMED_REQUEST", lead, with(body, "reason", reason));
		}
	}

	/** A home on paper that exists already: its result stays as it is, whatever becomes of the new evidence. */
	@Test
	void refuse_onCompletedRow_keepsResult() throws Exception {
		Passed passed = house(unique("Refuse Completed"));
		onAccountPath(() -> createdHouse(passed, owner()));
		String phone = recordPhone();
		String named = paperOwners().paperResult(passed.leadId(), paperOwners().record(phone), Instant.now().minusSeconds(3600));
		voided(named);
		recorded(passed.leadId(), NAME, phone);
		Map<String, Object> before = intakeRow(passed.leadId());

		JsonNode block = paperRefused(manager, passed.leadId(), "DOCUMENT_MISMATCH");

		assertEquals("COMPLETED", block.path("status").asString(), block.toString());
		Map<String, Object> after = intakeRow(passed.leadId());
		assertEquals(named, after.get("proof_id"));
		assertEquals((Long) before.get("version") + 1, after.get("version"));
	}

	@Test
	void refuse_otherLeadsProof_404() throws Exception {
		String lead = waiting("Refuse Own");
		String elsewhere = proofInForce(waiting("Refuse Foreign"));
		Map<String, Object> body = refusal(checkContextOk(manager, lead), "OTHER");
		recordedBy(elsewhere, manager);

		assertNotRefused(404, "NOT_FOUND", lead, with(body, "proofId", elsewhere));
		assertNotRefused(404, "NOT_FOUND", lead, with(body, "proofId", UNKNOWN_ID));
		assertEquals(Map.of(READ, 1), checkRows(lead));
	}

	@Test
	void refuse_excludedCaller_403_logged() throws Exception {
		String lead = waiting("Refuse Excluded");
		Map<String, Object> body = refusal(checkContextOk(manager, lead), "OTHER");
		TestUser worker = staff("Refuse Worker", "SALES_MANAGER");
		workedOn(lead, worker);

		for (int i = 0; i < 2; i++) {
			assertNothingStored(403, "OWNER_CHECK_NOT_ALLOWED", lead, () -> refusePaper(worker, lead, body));
		}

		assertEquals(Map.of(DENIED, 1, READ, 1), checkRows(lead));
	}

	/** An event would make the checker somebody who worked the lead (I-4), and nobody is told. */
	@Test
	void refuse_writesNoEventAndNoNotice() throws Exception {
		String lead = waiting("Refuse Quiet");
		String events = "select count(*) from inventory_intake_events e join inventory_intakes i on i.id = e.intake_id where i.lead_id = ?";
		int before = count(events, lead);
		int mails = count("select count(*) from outbox_events");

		paperRefused(manager, lead, "OTHER");

		assertEquals(before, count(events, lead));
		assertEquals(mails, count("select count(*) from outbox_events"));
	}
}
