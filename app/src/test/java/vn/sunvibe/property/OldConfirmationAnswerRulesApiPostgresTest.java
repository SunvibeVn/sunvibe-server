package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Who stores what the landlord on paper says about old confirmations, with which evidence and after which call, and who reads it
 * (property-create paper-owner spec 4.7, 6.2, 7.1, 7.2, PL-49). Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class OldConfirmationAnswerRulesApiPostgresTest extends OldConfirmationApiTestBase {

	@Override
	String phonePrefix() {
		return "0379";
	}

	// ==================== the call ====================

	@Test
	void yes_callRules_eachField() throws Exception {
		Confirmed account = wentToPaper("Yes Call Rules");
		String lead = account.leadId();
		Instant now = Instant.now();
		confirmedAt(account, now.minus(Duration.ofHours(30)));
		Map<String, Object> met = oldConfirmations(latestEvidence(lead), "AGREED");
		Map<String, Object> called = byCall(met, "LEAD_PHONE");

		for (Instant wrong : List.of(now.plusSeconds(600), now.minus(Duration.ofHours(24)).minusSeconds(1))) {
			notEnough(lead, with(met, "contactedAt", wrong.toString()), "contactedAt");
			notEnough(lead, with(with(met, "answer", "NOT_AGREED"), "contactedAt", wrong.toString()), "contactedAt");
		}
		notEnough(lead, with(met, "numbersUsed", List.of()), "numbersUsed");
		notEnough(lead, with(met, "numbersUsed", List.of("LEAD_PHONE")), "numbersUsed");
		notEnough(lead, with(called, "numbersUsed", null), "numbersUsed");
		for (Map<String, Object> wrong : List.of(byCall(met), byCall(met, "LANDLORD_PHONE"), with(called, "leadSentBy", "STAFF"),
				with(called, "leadSentBy", "OTHER_NOT_STAFF"), with(byCall(met), "answer", "NOT_AGREED"))) {
			notEnough(lead, wrong, "numbersUsed");
		}
		notEnough(lead, with(with(called, "leadSentBy", "STAFF"), "contactedAt", now.plusSeconds(600).toString()), "contactedAt",
				"numbersUsed");
		ports.noAnswerAbout(lead);
		notEnough(lead, called);
		ports.noAnswerAbout(null);
		assertTrue(checkContextOk(manager, lead).path("leadPhoneUsable").asBoolean(false));

		stored(lead, with(byCall(met, "ORIGINAL_DOCUMENT_PHONE", "LEAD_PHONE", "ORIGINAL_DOCUMENT_PHONE"), "leadSentBy", "STAFF"));

		assertEquals("LEAD_PHONE,ORIGINAL_DOCUMENT_PHONE", answersOn(lead).getFirst().get("numbers_used"), "a number counts once");
		notHeard(account);
	}

	/** Staff recorded after the call that the landlord wants to stop, so the landlord is asked again. */
	@Test
	void yes_staffWithdrawalAfterTheCall_400() throws Exception {
		String lead = completedOnPaper("Yes Staff After The Call").leadId();
		Map<String, Object> before = oldConfirmations(latestEvidence(lead), "AGREED");
		homeWithdrawn(sale, lead);

		notEnough(lead, before, "contactedAt");

		yes(lead);
	}

	/** Nobody's word takes the place of the meeting, also not the landlord's that the account is their own. */
	@Test
	void yes_managerChecked_needsAMeeting() throws Exception {
		for (String holder : List.of("LANDLORD", "SOMEBODY_ELSE", "NOT_KNOWN")) {
			Confirmed account = onPaper(confirmed(house(unique("Yes Checked " + holder)), true));
			String lead = account.leadId();
			assertTrue(confirmationsOf(lead).path("managerChecked").asBoolean(false));
			Map<String, Object> met = with(oldConfirmations(latestEvidence(lead), "AGREED"), "confirmedBy", holder);

			notEnough(lead, byCall(met, "LEAD_PHONE"), "method");
			notEnough(lead, with(byCall(met), "contactedAt", Instant.now().plusSeconds(600).toString()), "method", "contactedAt",
					"numbersUsed");
			stored(lead, byCall(with(met, "answer", "NOT_AGREED"), "LANDLORD_PHONE"));
			stored(lead, oldConfirmations(latestEvidence(lead), "AGREED"));

			notHeard(account);
		}

		Passed first = house(unique("Yes One Of Two Checked"));
		confirmed(first, true);
		Confirmed second = onPaper(confirmed(newSurvey(first, "Yes One Of Two Checked Again")));
		notEnough(second.leadId(), byCall(oldConfirmations(latestEvidence(second.leadId()), "AGREED"), "LEAD_PHONE"), "method");
		yes(second.leadId());
	}

	// ==================== what there is to answer about ====================

	@Test
	void answer_nothingToAnswerAbout_409() throws Exception {
		Passed nobody = selectedHouse("Answer About Nobody");
		recorded(nobody.leadId(), NAME, recordPhone());
		Confirmed refused = refusedBefore("Answer About A Refused One");
		for (String lead : List.of(nobody.leadId(), refused.leadId())) {
			assertFalse(confirmationsOf(lead).path("canStop").asBoolean(true));
			noYes("INTAKE_STATE", lead, latestEvidence(lead));
			for (String answer : ANSWERS) {
				assertNotStored(409, "INTAKE_STATE", lead, oldConfirmations(latestEvidence(lead), answer));
			}
		}

		Confirmed over = wentToPaper("Answer Twice");
		yes(over.leadId());
		noYes("INTAKE_STATE", over.leadId(), latestEvidence(over.leadId()));

		// The yes is over with its evidence, and a manager's refusal is still the last word on the account
		paperOwners().oldConfirmations(latestEvidence(refused.leadId()), "AGREED", Instant.now());
		paperRefused(manager, refused.leadId(), "DOCUMENT_MISSING");
		assertNotStored(409, "INTAKE_STATE", refused.leadId(), oldConfirmations(latestEvidence(refused.leadId()), "IN_DOUBT"));
	}

	/** On the way of an account a yes would end what the intake goes on with; a no and a doubt take nothing from anybody. */
	@Test
	void yes_accountPath_409() throws Exception {
		Confirmed result = acceptedOnPaper("Yes Beside An Accounts Result");
		Passed completed = newSurvey(result.passed(), "Yes Beside An Accounts Result Again");
		onAccountPath(() -> createdHouse(completed, owner()));

		Confirmed asked = acceptedOnPaper("Yes Beside A Request");
		Passed open = newSurvey(asked.passed(), "Yes Beside A Request Again");
		TestUser somebody = owner();
		onAccountPath(() -> {
			selected(open.leadId(), open.spaceIds());
			return issued(open.leadId(), address(somebody));
		});

		for (Confirmed each : List.of(result, asked)) {
			noYes("OWNER_PATH_CLOSED", each.leadId(), latestEvidence(each.leadId()));
			undone(each.leadId(), latestEvidence(each.leadId()), "NOT_AGREED");
			undone(each.leadId(), latestEvidence(each.leadId()), "IN_DOUBT");
		}
	}

	@Test
	void answer_accountsProof_409() throws Exception {
		Confirmed account = wentToPaper("Answer With The Accounts Proof");
		for (String answer : ANSWERS) {
			assertNotStored(409, "OWNER_PATH_CLOSED", account.leadId(), oldConfirmations(account.proofId(), answer));
		}
	}

	/** Such evidence shows no landlord whom a yes could come from; a no or a doubt may name it all the same. */
	@Test
	void yes_evidenceNobodyMayAccept_409() throws Exception {
		Map<String, Confirmed> leads = new LinkedHashMap<>();
		for (String name : List.of("refused", "cancelled", "letter", "stopped", "survey")) {
			leads.put(name, wentToPaper("Yes Evidence " + name));
		}
		String lead = leads.get("refused").leadId();
		paperRefused(manager, lead, "DOCUMENT_MISSING");
		lead = leads.get("cancelled").leadId();
		acceptedRightNow(manager, lead);
		paperCancelled(manager, lead);
		Confirmed letter = leads.get("letter");
		SurveyApiTestSupport.ok(record(sale, letter.leadId(), with(evidence(NAME, letter.phone(), versionOf(sale, letter.leadId())),
				"documentType", "AUTHORIZATION")));
		lead = leads.get("stopped").leadId();
		paperOwners().stopAll(partyOf(lead), lead, Instant.now());
		fixture.requalify(leader, leads.get("survey").passed().checklistId(), "OTHER");

		for (Map.Entry<String, Confirmed> each : leads.entrySet()) {
			lead = each.getValue().leadId();
			noYes("INTAKE_STATE", lead, latestEvidence(lead));
			stored(lead, oldConfirmations(latestEvidence(lead), "NOT_AGREED"));
			stored(lead, oldConfirmations(latestEvidence(lead), "IN_DOUBT"));
		}
	}

	@Test
	void yes_olderRecord_409() throws Exception {
		Confirmed account = acceptedOnPaper("Yes Older Record");
		String lead = account.leadId();
		String older = latestEvidence(lead);
		homeWithdrawn(sale, lead);
		recorded(lead, "Nguyễn Thị Khác", recordPhone());

		noYes("CONCURRENT_MODIFICATION", lead, older);

		undone(lead, older, "NOT_AGREED");
		yes(lead);
	}

	@Test
	void answer_otherLeadsEvidence_404() throws Exception {
		Confirmed account = wentToPaper("Answer Other Lead");
		String another = latestEvidence(wentToPaper("Answer Other Lead Two").leadId());
		for (String answer : ANSWERS) {
			assertNotStored(404, "NOT_FOUND", account.leadId(), oldConfirmations(another, answer));
			assertNotStored(404, "NOT_FOUND", account.leadId(), oldConfirmations("0".repeat(26), answer));
		}
	}

	// ==================== who may answer ====================

	private int denials(String leadId, TestUser caller) {
		return count("select count(*) from inventory_access_logs where lead_id = ? and user_id = ? and action = ?", leadId,
				caller.userId(), DENIED);
	}

	/** Refused with each answer, by this code; the log has one row for it that names this evidence. */
	private void assertMayNotAnswer(String code, TestUser caller, String leadId, String proofId) throws Exception {
		List<Map<String, Object>> before = answersOn(leadId);
		for (String answer : ANSWERS) {
			assertRefused(403, code, answerOldConfirmations(caller, leadId, oldConfirmations(proofId, answer)));
		}
		assertEquals(before, answersOn(leadId));
		assertEquals(1, denials(leadId, caller));
		assertEquals(proofRow(proofId).get("party_id"), jdbc.queryForObject("select party_id from inventory_access_logs where lead_id = ?"
				+ " and user_id = ? and action = ?", String.class, leadId, caller.userId(), DENIED));
	}

	@Test
	void answer_byRoleAndExclusion() throws Exception {
		Confirmed account = acceptedOnPaper("Answer By Role");
		String lead = account.leadId();
		String evidence = latestEvidence(lead);
		TestUser recorder = staff("Answer Recorder", "SALES_MANAGER");
		recordedBy(evidence, recorder);
		assertMayNotAnswer("OWNER_CHECK_NOT_ALLOWED", recorder, lead, evidence);
		TestUser creator = staff("Answer Creator", "SALES_MANAGER");
		createdBy(partyOf(lead), creator);
		assertMayNotAnswer("OWNER_CHECK_NOT_ALLOWED", creator, lead, evidence);
		TestUser assignee = staff("Answer Assignee", "SALE_LEADER", "SALES_MANAGER");
		fixture.checklists().reassign(leader, lead, assignee);
		assertMayNotAnswer("OWNER_CHECK_NOT_ALLOWED", assignee, lead, evidence);
		fixture.checklists().reassign(leader, lead, sale);

		assertEquals(403, answerOldConfirmations(sale, lead, oldConfirmations(evidence, "IN_DOUBT")).status());
		assertEquals(401, answerOldConfirmations(null, lead, oldConfirmations(evidence, "IN_DOUBT")).status());
		assertEquals(List.of(), answersOn(lead));
		SurveyApiTestSupport.ok(answerOldConfirmations(manager, lead, oldConfirmations(evidence, "AGREED")));
		SurveyApiTestSupport.ok(answerOldConfirmations(admin, lead, oldConfirmations(evidence, "NOT_AGREED")));
		SurveyApiTestSupport.ok(answerOldConfirmations(staff("Answer Super", "SUPER_ADMIN"), lead,
				oldConfirmations(evidence, "AGREED")));

		// One person may do both, as with every other check of theirs
		Confirmed waits = wentToPaper("Answer And Accept");
		yes(waits.leadId());
		acceptedRightNow(manager, waits.leadId());
	}

	/** A manager who worked on the first side of a ruled pair decides nothing about the lead that waits behind it (PL-47). */
	@Test
	void answer_workerOfTheFirstSide_403() throws Exception {
		Confirmed account = acceptedOnPaper("Answer Behind Another");
		String lead = account.leadId();
		Passed winner = waiting("Answer Behind Another Winner", paperOwners().record(recordPhone()), 14_400);
		paperOwners().pairDecided(intakeId(lead), intakeId(winner.leadId()));
		TestUser worker = staff("Answer Winner Worker", "SALES_MANAGER");
		workedOn(winner.leadId(), worker);

		assertMayNotAnswer("CASE_NOT_ALLOWED", worker, lead, latestEvidence(lead));

		stored(lead, oldConfirmations(latestEvidence(lead), "NOT_AGREED"));
	}

	/** Older evidence is no way round the part that somebody had in the latest: a yes may rest on that one. */
	@Test
	void answer_creatorOfTheLatestRecord_403() throws Exception {
		Confirmed account = acceptedOnPaper("Answer Latest Creator");
		String lead = account.leadId();
		String older = latestEvidence(lead);
		homeWithdrawn(sale, lead);
		recorded(lead, "Nguyễn Thị Khác", recordPhone());
		TestUser creator = staff("Answer Latest Creator", "SALES_MANAGER");
		createdBy(partyOf(lead), creator);

		Result context = contextOf(creator, lead, older);
		SurveyApiTestSupport.ok(context);
		assertTrue(context.body().has("accountConfirmations") && context.body().path("accountConfirmations").isNull());
		assertFalse(context.body().path("recheckOnly").asBoolean(true));
		assertTrue(context.body().path("signals").isObject(), "everything else stays for them: " + context.rawBody());

		assertMayNotAnswer("OWNER_CHECK_NOT_ALLOWED", creator, lead, older);
	}

	@Test
	void answer_roleBeforeBody() throws Exception {
		String path = base(wentToPaper("Answer Role First").leadId()) + "/paper-check/old-confirmations";
		for (TestUser caller : List.of(sale, leader, manager)) {
			Result answer = api.send(api.request(caller, path).header("Content-Type", "application/json")
					.method("POST", HttpRequest.BodyPublishers.ofString("{no json")).build());
			assertEquals(caller == manager ? 400 : 403, answer.status(), answer.rawBody());
			assertEquals(caller == manager, answer.rawBody().contains("MALFORMED_REQUEST"), answer.rawBody());
		}
	}

	@Test
	void answer_notVisible_404() throws Exception {
		String evidence = latestEvidence(wentToPaper("Answer Not Visible").leadId());
		for (String answer : ANSWERS) {
			assertRefused(404, "NOT_FOUND", answerOldConfirmations(manager, "0".repeat(26), oldConfirmations(evidence, answer)));
		}
	}

	// ==================== the body ====================

	@Test
	void answer_body_eachFieldMissingOrUnknown_400() throws Exception {
		String lead = wentToPaper("Answer Body").leadId();
		for (String answer : ANSWERS) {
			Map<String, Object> good = oldConfirmations(latestEvidence(lead), answer);
			for (String field : good.keySet()) {
				Map<String, Object> absent = new LinkedHashMap<>(good);
				absent.remove(field);
				assertNotStored(400, "VALIDATION_FAILED", lead, absent, field);
				assertNotStored(400, "VALIDATION_FAILED", lead, with(good, field, null), field);
			}
			assertNotStored(400, "VALIDATION_FAILED", lead, with(good, "phone", "0900000000"), "phone");
			assertNotStored(400, "VALIDATION_FAILED", lead, with(good, "questionVersion", "landlord-check-2026-12"), "questionVersion");
			for (String field : List.of("answer", "confirmedBy", "method", "leadSentBy")) {
				assertNotStored(400, "MALFORMED_REQUEST", lead, with(good, field, "MAYBE"));
			}
		}
		Map<String, Object> doubt = oldConfirmations(latestEvidence(lead), "IN_DOUBT");
		assertNotStored(400, "VALIDATION_FAILED", lead, with(doubt, "method", "CALL"), "method");
		assertNotStored(400, "VALIDATION_FAILED", lead, with(doubt, "contactedAt", Instant.now().toString()), "contactedAt");
		assertNotStored(400, "VALIDATION_FAILED", lead, with(doubt, "numbersUsed", List.of()), "numbersUsed");
		for (String sender : List.of("LANDLORD", "OTHER_NOT_STAFF")) {
			assertNotStored(400, "VALIDATION_FAILED", lead, with(doubt, "leadSentBy", sender), "leadSentBy");
		}
		Map<String, Object> yes = oldConfirmations(latestEvidence(lead), "AGREED");
		assertNotStored(400, "VALIDATION_FAILED", lead, with(yes, "leadSentBy", "NOT_ASKED"), "leadSentBy");
		assertNotStored(400, "VALIDATION_FAILED", lead, byCall(yes, "LEAD_PHONE", "LEAD_PHONE", "LEAD_PHONE", "LEAD_PHONE"),
				"numbersUsed");
		stored(lead, with(oldConfirmations(latestEvidence(lead), "NOT_AGREED"), "leadSentBy", "NOT_ASKED"));
	}

	@Test
	void answer_basisWithAnIdentityNumber_400() throws Exception {
		String lead = wentToPaper("Answer Basis").leadId();
		for (String text : List.of("CCCD 079000000000", "079 000 000 000", "Passport B1234567", " ", "x".repeat(2001))) {
			Map<String, Object> body = with(oldConfirmations(latestEvidence(lead), "IN_DOUBT"), "basis", text);
			assertNotStored(400, "VALIDATION_FAILED", lead, body, "basis");
			assertFalse(!text.isBlank() && answerOldConfirmations(manager, lead, body).rawBody().contains(text));
		}
		stored(lead, with(oldConfirmations(latestEvidence(lead), "IN_DOUBT"), "basis", "x".repeat(2000)));
	}

	// ==================== who learns of it ====================

	/** What the assignee, a manager outside the check and the pages of the case show, and the versions that a screen sends back. */
	private List<Object> shownOf(String leadId, String caseId) throws Exception {
		List<Object> shown = new ArrayList<>();
		for (Result read : List.of(block(sale, leadId), block(leader, leadId), landlord(sale, leadId), landlord(manager, leadId),
				withdrawals(sale, leadId), withdrawals(manager, leadId), api.get(manager, CASES + "/" + caseId),
				api.get(manager, CASES))) {
			SurveyApiTestSupport.ok(read);
			shown.add(read.rawBody());
		}
		shown.add(storedOf(leadId).subList(0, 4));
		shown.add(jdbc.queryForList("select * from owner_lead_activities where lead_id = ? order by id", leadId));
		shown.add(jdbc.queryForList("select version from owner_leads where id = ?", leadId));
		shown.add(count("select count(*) from auth_email_notifications"));
		shown.add(count("select count(*) from outbox_events"));
		return shown;
	}

	/** The answer shows where a checker works and nowhere else, and so does a try that it holds up (PL-31). */
	@Test
	void answer_leavesNoTrace(CapturedOutput output) throws Exception {
		Confirmed account = acceptedOnPaper("Answer No Trace");
		String lead = account.leadId();
		String caseId = openCase(lead, home("Answer No Trace Home"));
		List<Object> before = shownOf(lead, caseId);
		List<Object> storedBefore = storedOf(lead);
		List<Map<String, Object>> logged = jdbc.queryForList("select * from inventory_access_logs where lead_id = ? order by id", lead);
		String basis = "Zebra lampshade in the hallway";

		for (String answer : ANSWERS) {
			stored(lead, with(oldConfirmations(latestEvidence(lead), answer), "basis", basis));
			assertEquals(logged, jdbc.queryForList("select * from inventory_access_logs where lead_id = ? order by id", lead), answer);
		}
		stored(lead, with(oldConfirmations(latestEvidence(lead), "AGREED"), "basis", basis));
		assertEquals(before, shownOf(lead, caseId));
		assertEquals(storedBefore, storedOf(lead), "an answer leaves nothing in the trail of the lead either");
		notHeard(account);

		assertEquals(before, shownOf(lead, caseId));
		assertFalse(output.getAll().contains(basis));
	}

	/** An open block is what the command answers, like every command of the check. */
	@Test
	void context_accountConfirmations_checkersOnly() throws Exception {
		Confirmed account = wentToPaper("Context Confirmations");
		String lead = account.leadId();
		String evidence = latestEvidence(lead);
		Instant confirmedAt = time(proofRow(account.proofId()).get("confirmed_at"));

		JsonNode read = confirmationsOf(lead, evidence);
		assertEquals(Set.of("questionVersion", "canStop", "endable", "managerChecked", "callAfter", "lastTriedInVain", "total", "answers"),
				names(read));
		assertEquals("old-confirmations-2027-01", read.path("questionVersion").asString());
		assertTrue(read.path("canStop").asBoolean(false));
		assertTrue(read.path("endable").asBoolean(false));
		assertFalse(read.path("managerChecked").asBoolean(true));
		assertEquals(confirmedAt, Instant.parse(read.path("callAfter").asString()));
		assertTrue(read.path("lastTriedInVain").isNull());
		assertEquals(0, read.path("total").asInt(-1));
		assertEquals("[]", read.path("answers").toString());

		yes(lead, evidence);
		notHeard(account);
		Result context = contextOf(manager, lead, evidence);
		read = context.body().path("accountConfirmations");
		assertEquals(time(events(lead, NOT_COUNTED).getFirst().get("occurred_at")),
				Instant.parse(read.path("lastTriedInVain").asString()));
		assertEquals(time(answersOn(lead).getFirst().get("recorded_at")), Instant.parse(read.path("callAfter").asString()));
		assertEquals(1, read.path("total").asInt());
		JsonNode answer = read.path("answers").path(0);
		assertEquals(Set.of("recordedAt", "recordedBy", "answer", "confirmedBy", "contactedAt", "method", "numbersUsed", "leadSentBy",
				"basis", "holds"), names(answer));
		assertEquals(jdbc.queryForObject("select full_name from users where id = ?", String.class, manager.userId()),
				answer.path("recordedBy").asString());
		assertEquals("[]", answer.path("numbersUsed").toString());
		for (String hiddenId : List.of(account.account().userId(), account.requestId(), account.proofId(), manager.userId(),
				address(account.account()))) {
			assertFalse(context.rawBody().contains(hiddenId));
		}

		// Whoever may only check the contact learns of neither the accounts nor the answers (PL-45)
		acceptedRightNow(manager, lead);
		TestUser corrector = staff("Context Corrector", "SALES_MANAGER");
		corrected(corrector, lead);
		acceptedRightNow(manager, lead);
		contactChanged(admin, lead, "Nguyễn Thị Kiểm Lại", null);
		Result only = checkContext(corrector, lead);
		SurveyApiTestSupport.ok(only);
		assertTrue(only.body().path("recheckOnly").asBoolean(false));
		assertTrue(only.body().has("accountConfirmations") && only.body().path("accountConfirmations").isNull());
		assertFalse(only.rawBody().contains("Asked who had confirmed before"));

		Result ofAnAssignee = checkContext(sale, lead);
		assertEquals(403, ofAnAssignee.status());
	}

	private static Set<String> names(JsonNode node) {
		Set<String> names = new TreeSet<>();
		node.properties().forEach(field -> names.add(field.getKey()));
		return names;
	}

	@Test
	void context_answers_newestFifty() throws Exception {
		Confirmed account = wentToPaper("Context Fifty");
		String lead = account.leadId();
		Instant first = Instant.now().minus(Duration.ofDays(10));
		IntStream.range(0, 51).forEach(i -> paperOwners().oldConfirmations(latestEvidence(lead), i % 2 == 0 ? "NOT_AGREED" : "IN_DOUBT",
				first.plusSeconds(i * 60L)));

		JsonNode read = confirmationsOf(lead);

		assertEquals(51, read.path("total").asInt());
		assertEquals(50, read.path("answers").size());
		List<Instant> times = new ArrayList<>();
		read.path("answers").forEach(answer -> times.add(Instant.parse(answer.path("recordedAt").asString())));
		assertEquals(answersOn(lead).reversed().stream().limit(50).map(row -> time(row.get("recorded_at"))).toList(), times);
		JsonNode doubt = read.path("answers").path(1);
		assertEquals("IN_DOUBT", doubt.path("answer").asString());
		assertTrue(doubt.path("contactedAt").isNull() && doubt.path("method").isNull());
		assertNull(answersOn(lead).get(1).get("contacted_at"));
	}
}
