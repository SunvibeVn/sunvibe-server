package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What the landlord on paper says about the confirmations that accounts gave on the lead before (property-create paper-owner spec
 * 4.7, PL-49): after a yes those accounts can stop nothing there any more. Needs Docker.
 */
class OldConfirmationAnswerApiPostgresTest extends OldConfirmationApiTestBase {

	@Override
	String phonePrefix() {
		return "0378";
	}

	/** The landlord of the evidence in force agreed just now that the older confirmations count no more. */
	private void agreed(String leadId) {
		paperOwners().oldConfirmations(proofInForce(leadId), "AGREED", Instant.now());
	}

	/** Everything a withdrawal could change on the lead, but the event that tells of a try in vain. */
	private List<Object> stateOf(String leadId) {
		return List.of(jdbc.queryForList("select * from inventory_owner_proofs where lead_id = ? order by id", leadId),
				jdbc.queryForList("select * from inventory_intakes where lead_id = ? order by id", leadId),
				jdbc.queryForList("select r.* from inventory_owner_requests r join inventory_intakes i on i.id = r.intake_id"
						+ " where i.lead_id = ? order by r.id", leadId),
				jdbc.queryForList("select * from owner_lead_activities where lead_id = ? order by id", leadId),
				jdbc.queryForList("select * from inventory_old_confirmation_answers where lead_id = ? order by id", leadId),
				events(leadId, WITHDRAWN));
	}

	private int wrongPasswords(TestUser account) {
		return count("select reauth_failed_attempts from users where id = ?", account.userId());
	}

	// ==================== what the accounts can do after a yes ====================

	/** Two accounts confirmed one after the other; one tried after the paper, and one never did. */
	@Test
	void yes_twoAccounts_triedAndNot_bothOver() throws Exception {
		Passed before = house(unique("Yes Two Accounts"));
		Confirmed tried = confirmed(before);
		Passed passed = newSurvey(before, "Yes Two Accounts Later");
		Confirmed silent = confirmed(passed);
		String lead = passed.leadId();
		String phone = recordPhone();
		recorded(lead, NAME, phone);
		heard(tried);
		acceptedRightNow(manager, lead);
		readyToComplete(passed);
		String home = completed(lead).path("propertyId").asString();
		Passed another = house(streetOf(home));
		acceptedEvidence(another, NAME, phone);
		readyToLink(another, home);
		completed(another.leadId());
		agreed(lead);
		List<Object> state = stateOf(lead);
		List<Object> ofAnother = stateOf(another.leadId());

		notHeard(tried);
		notHeard(silent);

		assertEquals(state, stateOf(lead));
		assertEquals(ofAnother, stateOf(another.leadId()));
		assertEquals(1, events(lead, WITHDRAWN).size());
		assertEquals(2, events(lead, NOT_COUNTED).size());
		assertEquals(1, notices(tried.account(), WITHDRAWN));
		assertEquals(0, notices(silent.account(), WITHDRAWN));
		assertTrue(usable(lead));
		assertTrue(usable(another.leadId()));
		assertSetReadAgrees(lead);
	}

	@Test
	void withdraw_afterTheYes_leavesItsTime() throws Exception {
		Confirmed over = wentToPaper("Yes Leaves A Time");
		agreed(over.leadId());
		List<Object> state = stateOf(over.leadId());

		assertRefused(400, "VALIDATION_FAILED", withdraw(over.account(), over.requestId(), "wrong-password"));
		assertEquals(1, wrongPasswords(over.account()));
		assertEquals(0, events(over.leadId(), NOT_COUNTED).size());

		for (int tries = 1; tries <= 2; tries++) {
			Instant from = Instant.now().minusSeconds(60);
			notHeard(over);
			List<Map<String, Object>> left = events(over.leadId(), NOT_COUNTED);
			assertEquals(tries, left.size());
			assertNull(left.getLast().get("actor_user_id"));
			assertTrue(((Timestamp) left.getLast().get("occurred_at")).toInstant().isAfter(from));
		}
		assertEquals(state, stateOf(over.leadId()));
		assertEquals(0, notices(over.account(), WITHDRAWN));

		Confirmed counts = wentToPaper("No Yes No Time");
		heard(counts);
		assertEquals(0, events(counts.leadId(), NOT_COUNTED).size());
		assertEquals(1, events(counts.leadId(), WITHDRAWN).size());
	}

	/** What an account can learn without its password is what it could learn before the yes. */
	@Test
	void withdraw_afterTheYes_beforeThePassword_asToday() throws Exception {
		List<List<String>> answers = new ArrayList<>();
		for (boolean yes : List.of(false, true)) {
			Confirmed confirmed = wentToPaper("Before The Password " + yes);
			if (yes) {
				agreed(confirmed.leadId());
			}
			TestUser stranger = owner();
			List<String> read = new ArrayList<>();
			for (Result answer : List.of(withdraw(stranger, confirmed.requestId(), passwordOf(stranger)),
					withdraw(confirmed.account(), confirmed.requestId(), "wrong-password"),
					withdraw(confirmed.account(), confirmed.requestId(), ""),
					withdraw(confirmed.account(), confirmed.requestId(), "wrong-again"))) {
				read.add(answer.status() + " " + answer.body().path("code").asString() + " " + answer.body().path("errors"));
			}
			assertEquals(2, wrongPasswords(confirmed.account()));
			answers.add(read);
		}

		assertEquals(answers.getFirst(), answers.getLast());
	}

	/**
	 * A lead whose checked evidence on paper is of the survey before, and where an account confirmed after that, which no command
	 * lets it do today; then the landlord said yes.
	 */
	private Confirmed yesBesideAConfirmation(String text) throws Exception {
		Passed before = selectedHouse(text);
		recorded(before.leadId(), NAME, recordPhone());
		acceptedRightNow(manager, before.leadId());
		String evidence = proofInForce(before.leadId());
		Confirmed confirmed = confirmed(newSurvey(before, text + " Again"));
		paperOwners().oldConfirmations(evidence, "AGREED", Instant.now());
		return confirmed;
	}

	@Test
	void yes_confirmationStillOnItsRow_404() throws Exception {
		for (String status : List.of("OWNER_CONFIRMED", "DRAFT")) {
			Confirmed over = yesBesideAConfirmation("Yes Still There " + status);
			jdbc.update("update inventory_owner_proofs set sign_in_losses = sign_in_losses + 1 where id = ?", over.proofId());
			jdbc.update("update inventory_intakes set status = ? where id = ?", status, intakeId(over.leadId()));
			List<Object> state = stateOf(over.leadId());

			notHeard(over);

			assertEquals(state, stateOf(over.leadId()));
			assertEquals(1, events(over.leadId(), NOT_COUNTED).size());
			assertEquals(0, notices(over.account(), WITHDRAWN));
		}
	}

	/** A yes is about what cannot be used any more; a confirmation that the lead goes on with ends when its account says so. */
	@Test
	void yes_liveConfirmation_stillHeard() throws Exception {
		Confirmed live = yesBesideAConfirmation("Yes Beside A Live One");

		heard(live);

		assertNotNull(proofRow(live.proofId()).get("withdrawn_at"));
		assertEquals("DRAFT", intakeRow(live.leadId()).get("status"));
		assertEquals(1, events(live.leadId(), WITHDRAWN).size());
		assertEquals(0, events(live.leadId(), NOT_COUNTED).size());
		assertEquals(1, notices(live.account(), WITHDRAWN));
	}

	// ==================== what staff can finish after a yes ====================

	/** The time that the call has to come after moves with each try while the account counts, and no more after the yes. */
	@Test
	void yes_recheckInSpiteOfTries() throws Exception {
		for (boolean yes : List.of(true, false)) {
			Confirmed confirmed = wentToPaper("Recheck Beside Tries " + yes);
			String lead = confirmed.leadId();
			acceptedRightNow(manager, lead);
			contactChanged(admin, lead, "Nguyễn Thị Đổi Tên", null);
			heard(confirmed);
			if (yes) {
				agreed(lead);
			}
			Map<String, Object> recheck = contactCheck(proofInForce(lead), "NEW_CONTACT");
			assertEquals(yes ? 404 : 204, withdrawal(confirmed).status());

			if (yes) {
				SurveyApiTestSupport.ok(checkContact(manager, lead, recheck));
				assertNull(party(partyOf(lead)).get("recheck_since"));
			} else {
				assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", lead, () -> checkContact(manager, lead, recheck), "contactedAt");
			}
		}
	}

	/** Whatever the landlord answered, the checker also heard who sent the lead (PL-16). */
	@Test
	void accept_staffHeardAboutOldConfirmations_leadPhoneRefused() throws Exception {
		for (String answer : List.of("AGREED", "IN_DOUBT")) {
			String lead = wentToPaper("Staff Heard " + answer).leadId();
			assertTrue(checkContextOk(manager, lead).path("leadPhoneUsable").asBoolean(false));
			paperOwners().oldConfirmations(proofInForce(lead), answer, Instant.now());
			assertTrue(checkContextOk(manager, lead).path("leadPhoneUsable").asBoolean(false));

			jdbc.update("update inventory_old_confirmation_answers set lead_sent_by = 'STAFF' where lead_id = ?", lead);

			JsonNode context = checkContextOk(manager, lead);
			assertFalse(context.path("leadPhoneUsable").asBoolean(true));
			assertEquals("STAFF_SENT_LEAD", context.path("leadPhoneReason").asString());
			assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", lead,
					() -> accept(manager, lead, call(context, "LANDLORD", "LEAD_PHONE", "LANDLORD_PHONE")), "numbersUsed");
		}
	}

	// ==================== a yes, and what staff finish after it ====================

	/** The account goes on trying: before the call, between the call and the command, and between a later call and the acceptance. */
	@Test
	void yes_waitingEvidence_acceptedInSpiteOfTries() throws Exception {
		Confirmed over = wentToPaper("Yes Waiting Evidence");
		String lead = over.leadId();
		heard(over);
		Map<String, Object> said = oldConfirmations(latestEvidence(lead), "AGREED");
		heard(over);
		stored(lead, said);

		Map<String, Object> meeting = meeting(checkContextOk(manager, lead));
		assertNothingStored(400, "PAPER_CHECK_INCOMPLETE", lead,
				() -> accept(manager, lead, with(meeting, "contactedAt", said.get("contactedAt"))), "contactedAt");
		Map<String, Object> met = with(meeting, "contactedAt", Instant.now().toString());
		notHeard(over);
		SurveyApiTestSupport.ok(accept(manager, lead, met));
		assertEquals("OWNER_CONFIRMED", intakeRow(lead).get("status"));
	}

	@Test
	void yes_triesAfterTheCall_isStored() throws Exception {
		Confirmed over = wentToPaper("Yes Tries After The Call");
		String lead = over.leadId();
		Map<String, Object> said = oldConfirmations(latestEvidence(lead), "AGREED");
		String callAfter = confirmationsOf(lead).path("callAfter").asString();
		for (int tries = 0; tries < 3; tries++) {
			heard(over);
		}
		assertEquals(callAfter, confirmationsOf(lead).path("callAfter").asString());

		stored(lead, said);

		notHeard(over);
	}

	/** A yes brings nothing back by itself; after the usual way back the account stops the result no more. */
	@Test
	void yes_stopFromBefore_stays() throws Exception {
		Confirmed over = completedOnPaper("Yes After A Stop");
		String lead = over.leadId();
		heard(over);
		assertEquals("SUSPENDED", stateOfResult(lead));

		yes(lead);

		assertEquals("SUSPENDED", stateOfResult(lead));
		returned(lead, NAME, over.phone());
		assertTrue(usable(lead));
		notHeard(over);
		assertTrue(usable(lead));
	}

	/** Whichever is stored first, neither needs a call of its own. */
	@Test
	void yes_andAcceptance_byOneCall() throws Exception {
		for (boolean yesFirst : List.of(true, false)) {
			Confirmed over = wentToPaper("Yes By One Call " + yesFirst);
			String lead = over.leadId();
			String contactedAt = Instant.now().toString();
			Map<String, Object> acceptance = with(call(checkContextOk(manager, lead), "LANDLORD", "LEAD_PHONE", "LANDLORD_PHONE"),
					"contactedAt", contactedAt);
			Map<String, Object> yes = with(byCall(oldConfirmations(latestEvidence(lead), "AGREED"), "LEAD_PHONE"), "contactedAt",
					contactedAt);

			if (yesFirst) {
				stored(lead, yes);
			}
			SurveyApiTestSupport.ok(accept(manager, lead, acceptance));
			if (!yesFirst) {
				stored(lead, yes);
			}

			notHeard(over);
			assertEquals("OWNER_CONFIRMED", intakeRow(lead).get("status"));
		}
	}

	// ==================== when a yes is over ====================

	/** The yes was given with evidence that a checker refused; the older acceptance beside it does not carry it. */
	@Test
	void yes_evidenceRefused_olderAcceptanceLeft_accountsCount() throws Exception {
		Confirmed account = completedOnPaper("Yes On Refused Evidence");
		String lead = account.leadId();
		String first = latestEvidence(lead);
		heard(account);
		recorded(lead, NAME, account.phone());
		yes(lead);
		notHeard(account);
		paperRefused(manager, lead, "DOCUMENT_MISSING");
		Instant stopped = time(proofRow(first).get("withdrawn_at"));

		heard(account);
		assertTrue(time(proofRow(first).get("withdrawn_at")).isAfter(stopped));

		returned(lead, NAME, account.phone());
		assertTrue(usable(lead));
		heard(account);
		assertFalse(usable(lead));
	}

	/** Another landlord under the same record: what the first one said is worth nothing for this one. */
	@Test
	void yes_recordCorrectedInPlace_accountsCount() throws Exception {
		Confirmed account = wentToPaper("Yes Corrected In Place");
		String lead = account.leadId();
		String record = partyOf(lead);
		yes(lead);

		recorded(lead, "Nguyễn Thị Khác", recordPhone());

		assertEquals(record, partyOf(lead));
		heard(account);
		acceptedRightNow(manager, lead);
		heard(account);
	}

	/** The same landlord with other papers is asked again on the form alone: the call is still good. */
	@Test
	void yes_recordedAgain_askedAgainWithTheSameCall() throws Exception {
		Confirmed over = wentToPaper("Yes Recorded Again");
		String lead = over.leadId();
		Map<String, Object> said = oldConfirmations(latestEvidence(lead), "AGREED");
		stored(lead, said);
		recorded(lead, NAME, over.phone());
		assertTrue(confirmationsOf(lead).path("canStop").asBoolean(false));

		stored(lead, with(said, "proofId", latestEvidence(lead)));

		notHeard(over);
	}

	/** Newer evidence turned out to be about the wrong person, so perhaps the one who said yes was wrong too. */
	@Test
	void yes_otherEvidenceRefusedForThePerson_accountsCount() throws Exception {
		for (String end : List.of("OTHER_PERSON", "LANDLORD_DENIED", "CANCELLED", "DOCUMENT_MISSING")) {
			// What a result was completed with cannot be cancelled, so that case is on an open intake
			Confirmed account = end.equals("CANCELLED") ? acceptedOnPaper("Yes Then " + end) : completedOnPaper("Yes Then " + end);
			String lead = account.leadId();
			yes(lead);
			homeWithdrawn(sale, lead);
			recorded(lead, NAME, account.phone());
			notHeard(account);

			if (end.equals("CANCELLED")) {
				acceptedRightNow(manager, lead);
				notHeard(account);
				paperCancelled(manager, lead);
			} else {
				paperRefused(manager, lead, end);
			}

			if (end.equals("DOCUMENT_MISSING")) {
				notHeard(account);
			} else {
				heard(account);
			}
		}
	}

	@Test
	void yes_refusalForThePersonAfterTheCall_400() throws Exception {
		Confirmed result = completedOnPaper("Yes Before A Refusal");
		String lead = result.leadId();
		String first = latestEvidence(lead);
		homeWithdrawn(sale, lead);
		recorded(lead, NAME, result.phone());
		Map<String, Object> before = oldConfirmations(first, "AGREED");
		paperRefused(manager, lead, "OTHER_PERSON");
		notEnough(lead, before, "contactedAt");
		yes(lead, first);

		// A new landlord: the refused record is discarded, and the same person comes back under another one
		Confirmed fresh = wentToPaper("Yes Before A Refusal Of Somebody New");
		String record = partyOf(fresh.leadId());
		Map<String, Object> old = oldConfirmations(latestEvidence(fresh.leadId()), "AGREED");
		paperRefused(manager, fresh.leadId(), "OTHER_PERSON");
		recorded(fresh.leadId(), NAME, fresh.phone());
		assertNotEquals(record, partyOf(fresh.leadId()));
		notEnough(fresh.leadId(), with(old, "proofId", latestEvidence(fresh.leadId())), "contactedAt");
		yes(fresh.leadId());
	}

	@Test
	void yes_otherRecord_accountsCount() throws Exception {
		Confirmed another = acceptedOnPaper("Yes Another Landlord");
		yes(another.leadId());
		homeWithdrawn(sale, another.leadId());
		notHeard(another);
		recorded(another.leadId(), "Nguyễn Thị Khác", recordPhone());
		heard(another);

		// "Same person" in a case: the next evidence is that of the other record
		Confirmed same = acceptedOnPaper("Yes Same Person");
		String record = partyOf(same.leadId());
		yes(same.leadId());
		ruledSame(openCase(same.leadId(), home("Yes Same Person Home")), SAME);
		notHeard(same);
		recorded(same.leadId(), NAME, same.phone());
		assertNotEquals(record, partyOf(same.leadId()));
		heard(same);
	}

	/** What an account confirms after the yes is a new word of its own, given on the way of an account. */
	@Test
	void yes_newConfirmation_counts() throws Exception {
		Confirmed over = acceptedOnPaper("Yes Then A New Confirmation");
		String lead = over.leadId();
		yes(lead);
		notHeard(over);
		Passed surveyed = newSurvey(over.passed(), "Yes Then A New Confirmation Again");
		Issued issued = onAccountPath(() -> proved(surveyed, over.account()));
		assertTrue(confirmationsOf(lead).path("canStop").asBoolean(false));

		assertEquals(204, withdraw(over.account(), issued.requestId(), passwordOf(over.account())).status());

		assertNotNull(proofRow(proofOf(issued)).get("withdrawn_at"));
		assertEquals("DRAFT", intakeRow(lead).get("status"));
		heard(over);
	}

	@Test
	void no_undoesTheYes() throws Exception {
		Confirmed account = acceptedOnPaper("No After A Yes");
		yes(account.leadId());
		undone(account.leadId(), latestEvidence(account.leadId()), "NOT_AGREED");
		heard(account);
		heard(account);

		Confirmed killed = wentToPaper("No Beside Killed Evidence");
		yes(killed.leadId());
		paperOwners().stopAll(partyOf(killed.leadId()), killed.leadId(), Instant.now());
		notHeard(killed);
		undone(killed.leadId(), latestEvidence(killed.leadId()), "NOT_AGREED");
		heard(killed);
	}

	@Test
	void no_isStoredAndRead() throws Exception {
		Confirmed account = wentToPaper("No Is Stored");
		String lead = account.leadId();
		String evidence = latestEvidence(lead);
		Instant contactedAt = Instant.now().minusSeconds(7200).truncatedTo(ChronoUnit.MILLIS);
		Map<String, Object> body = byCall(oldConfirmations(evidence, "NOT_AGREED"), "LANDLORD_PHONE", "LEAD_PHONE");
		body.putAll(Map.of("contactedAt", contactedAt.toString(), "confirmedBy", "SOMEBODY_ELSE", "leadSentBy", "OTHER_NOT_STAFF",
				"basis", "  The cousin looks after the house  "));

		stored(lead, body);

		Map<String, Object> row = answersOn(lead).getFirst();
		assertEquals(List.of(evidence, "NOT_AGREED", "SOMEBODY_ELSE", "CALL", "LEAD_PHONE,LANDLORD_PHONE", "OTHER_NOT_STAFF",
				"old-confirmations-2027-01", "The cousin looks after the house", manager.userId()),
				Stream.of("proof_id", "answer", "confirmed_by", "check_method", "numbers_used", "lead_sent_by", "question_version",
						"basis", "recorded_by_user_id").map(row::get).toList());
		assertEquals(contactedAt, time(row.get("contacted_at")));
		JsonNode read = confirmationsOf(lead);
		assertEquals(1, read.path("total").asInt());
		assertTrue(read.path("canStop").asBoolean(false));
		JsonNode answer = read.path("answers").path(0);
		assertEquals(time(row.get("recorded_at")), Instant.parse(answer.path("recordedAt").asString()));
		assertEquals(contactedAt, Instant.parse(answer.path("contactedAt").asString()));
		assertEquals(List.of("NOT_AGREED", "SOMEBODY_ELSE", "CALL", "OTHER_NOT_STAFF", "The cousin looks after the house"),
				Stream.of("answer", "confirmedBy", "method", "leadSentBy", "basis").map(field -> answer.path(field).asString()).toList());
		assertEquals("[\"LEAD_PHONE\",\"LANDLORD_PHONE\"]", answer.path("numbersUsed").toString());
		assertFalse(answer.path("holds").asBoolean(true));
		heard(account);
	}

	/** Two of them were stored in the opposite order of their calls: the later call counts. */
	@Test
	void no_thenYes_needsALaterCall() throws Exception {
		Confirmed account = wentToPaper("No Then Yes");
		String lead = account.leadId();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
		confirmedAt(account, now.minusSeconds(3600));
		Map<String, Object> no = oldConfirmations(latestEvidence(lead), "NOT_AGREED");
		Map<String, Object> yes = with(no, "answer", "AGREED");
		stored(lead, with(no, "contactedAt", now.minusSeconds(600).toString()));
		notEnough(lead, with(yes, "contactedAt", now.minusSeconds(600).toString()), "contactedAt");
		stored(lead, with(no, "contactedAt", now.minusSeconds(1200).toString()));

		notEnough(lead, with(yes, "contactedAt", now.minusSeconds(900).toString()), "contactedAt");
		notEnough(lead, with(yes, "contactedAt", now.minusSeconds(600).toString()), "contactedAt");
		assertEquals(now.minusSeconds(600), Instant.parse(confirmationsOf(lead).path("callAfter").asString()));

		stored(lead, with(yes, "contactedAt", now.minusSeconds(599).toString()));
		notHeard(account);
	}

	/** Something came up two days later, and no one was called about it. */
	@Test
	void doubt_withoutACall_undoesTheYes() throws Exception {
		Confirmed later = acceptedOnPaper("Doubt Two Days Later");
		confirmedAt(later, Instant.now().minus(Duration.ofDays(3)));
		paperOwners().oldConfirmations(latestEvidence(later.leadId()), "AGREED", Instant.now().minus(Duration.ofDays(2)));
		notHeard(later);
		stored(later.leadId(), with(oldConfirmations(latestEvidence(later.leadId()), "IN_DOUBT"), "leadSentBy", "STAFF"));
		heard(later);

		Confirmed result = completedOnPaper("Doubt Beside A Result");
		yes(result.leadId());
		notHeard(result);
		assertTrue(usable(result.leadId()));
		undone(result.leadId(), latestEvidence(result.leadId()), "IN_DOUBT");
		assertTrue(usable(result.leadId()));
		heard(result);
		assertFalse(usable(result.leadId()));

		Confirmed older = acceptedOnPaper("Doubt On An Older Record");
		String ofTheOlder = latestEvidence(older.leadId());
		homeWithdrawn(sale, older.leadId());
		recorded(older.leadId(), "Nguyễn Thị Khác", recordPhone());
		yes(older.leadId());
		notHeard(older);
		undone(older.leadId(), ofTheOlder, "IN_DOUBT");
		heard(older);
	}

	@Test
	void doubt_thenYes_needsALaterCall() throws Exception {
		Confirmed account = wentToPaper("Doubt Then Yes");
		String lead = account.leadId();
		Map<String, Object> before = oldConfirmations(latestEvidence(lead), "AGREED");
		stored(lead, before);
		undone(lead, latestEvidence(lead), "IN_DOUBT");

		notEnough(lead, with(before, "contactedAt", Instant.now().minusSeconds(1).toString()), "contactedAt");
		notEnough(lead, before, "contactedAt");

		yes(lead);
		notHeard(account);
	}

	/** An account that keeps trying after a yes lets the checker ask the landlord once more, and that asks for a new call. */
	@Test
	void yes_again_afterATry() throws Exception {
		Confirmed account = wentToPaper("Yes Once More");
		String lead = account.leadId();
		String evidence = latestEvidence(lead);
		Map<String, Object> first = oldConfirmations(evidence, "AGREED");
		assertTrue(confirmationsOf(lead).path("lastTriedInVain").isNull());
		stored(lead, first);
		noYes("INTAKE_STATE", lead, evidence);

		notHeard(account);
		assertTrue(confirmationsOf(lead).path("endable").asBoolean(false));
		notEnough(lead, first, "contactedAt");
		Map<String, Object> second = oldConfirmations(evidence, "AGREED");
		notHeard(account);
		stored(lead, second);

		assertTrue(confirmationsOf(lead).path("endable").asBoolean(false), "a try came after the call");
		notEnough(lead, second, "contactedAt");
		stored(lead, oldConfirmations(evidence, "AGREED"));
		noYes("INTAKE_STATE", lead, evidence);
		assertEquals(3, answersOn(lead).size());

		Instant tried = time(events(lead, NOT_COUNTED).getLast().get("occurred_at"));
		for (String answer : List.of("NOT_AGREED", "AGREED", "IN_DOUBT")) {
			stored(lead, oldConfirmations(evidence, answer));
			assertEquals(tried, Instant.parse(confirmationsOf(lead).path("lastTriedInVain").asString()), answer);
		}

		Confirmed checked = onPaper(confirmed(house(unique("Yes Once More Checked")), true));
		yes(checked.leadId());
		notHeard(checked);
		notEnough(checked.leadId(), byCall(oldConfirmations(latestEvidence(checked.leadId()), "AGREED"), "LEAD_PHONE"), "method");
	}

	// ==================== what a yes does not touch ====================

	/** What the landlord tells staff stops the home, here and on every lead of it (BR-30). */
	@Test
	void yes_staffWithdrawalAfterwards_stops() throws Exception {
		Confirmed over = completedOnPaper("Yes Then Staff");
		String lead = over.leadId();
		String home = (String) intakeRow(lead).get("result_property_id");
		Passed another = house(streetOf(home));
		acceptedEvidence(another, NAME, over.phone());
		readyToLink(another, home);
		completed(another.leadId());
		yes(lead);
		assertTrue(usable(lead));
		assertTrue(usable(another.leadId()));

		homeWithdrawn(sale, lead);

		assertFalse(usable(lead));
		assertFalse(usable(another.leadId()));
		notHeard(over);
	}

	@Test
	void yes_closedLead_works() throws Exception {
		Confirmed over = acceptedOnPaper("Yes On A Closed Lead");
		closed(over.leadId());

		yes(over.leadId());

		notHeard(over);
	}

	/** The contact is another question: the landlord was met, or called on a number that is not in doubt. */
	@Test
	void yes_recheckDueOrNoPhone_works() throws Exception {
		Confirmed due = acceptedOnPaper("Yes Recheck Due");
		contactChanged(admin, due.leadId(), "Nguyễn Thị Đổi Tên", null);
		assertNotNull(party(partyOf(due.leadId())).get("recheck_since"));
		yes(due.leadId());
		notHeard(due);

		Confirmed noPhone = acceptedOnPaper("Yes No Phone");
		phoneReleased(admin, noPhone.leadId());
		assertNull(party(partyOf(noPhone.leadId())).get("phone"));
		yes(noPhone.leadId());
		notHeard(noPhone);
	}

	/** Also on a new row that has no evidence yet. */
	@Test
	void yes_switchOff_works() throws Exception {
		Confirmed over = acceptedOnPaper("Yes Switch Off");
		Confirmed surveyed = acceptedOnPaper("Yes Switch Off New Row");
		Passed again = newSurvey(surveyed.passed(), "Yes Switch Off New Row Again");
		selected(again.leadId(), again.spaceIds());
		ports.paperPath(false);

		for (Confirmed each : List.of(over, surveyed)) {
			yes(each.leadId());
			notHeard(each);
		}
	}
}
