package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What a landlord says about old confirmations against each command it can meet (property-create paper-owner spec 6, PL-49). A
 * third connection holds the row both need; they queue behind it in a known order, so each race has one outcome. Needs Docker.
 */
class OldConfirmationAnswerConcurrencyPostgresTest extends OldConfirmationApiTestBase {

	private static final String AGREED = "AGREED";
	private static final String IN_DOUBT = "IN_DOUBT";

	@Override
	String phonePrefix() {
		return "0389";
	}

	// ==================== the queue ====================

	private Hold leadHeld(String leadId) throws Exception {
		return new Hold("select id from owner_leads where id = ? for no key update", leadId);
	}

	private Hold recordHeld(String recordId) throws Exception {
		return new Hold("select id from landlord_parties where id = ? for no key update", recordId);
	}

	/** What the command about old confirmations and the other command answered, whichever of them came first. */
	private record Outcome(Result answer, Result other) {
	}

	/** Both wait behind the held row in this order; then it lets go. */
	private Outcome race(Hold held, boolean answerFirst, Callable<Result> answer, Callable<Result> other) throws Exception {
		return ports.withRecordWaitOfTheCommand(() -> {
			Future<Result> one;
			Future<Result> two;
			try (held) {
				one = executor.submit(answerFirst ? answer : other);
				awaitWaiters(1);
				two = executor.submit(answerFirst ? other : answer);
				awaitWaiters(2);
			}
			Result first = one.get(60, TimeUnit.SECONDS);
			Result second = two.get(60, TimeUnit.SECONDS);
			return answerFirst ? new Outcome(first, second) : new Outcome(second, first);
		});
	}

	// ==================== the commands, with what their callers read and heard before the race ====================

	private Callable<Result> answering(TestUser checker, String leadId, Map<String, Object> body) {
		return () -> answerOldConfirmations(checker, leadId, body);
	}

	/** The landlord of the lead's latest evidence was met just now. */
	private Callable<Result> answering(String leadId, String answer) {
		return answering(manager, leadId, oldConfirmations(latestEvidence(leadId), answer));
	}

	private Callable<Result> accepting(String leadId) throws Exception {
		Map<String, Object> body = with(meeting(checkContextOk(manager, leadId)), "contactedAt", Instant.now().toString());
		return () -> accept(manager, leadId, body);
	}

	private Callable<Result> refusing(String leadId) throws Exception {
		Map<String, Object> body = refusal(checkContextOk(manager, leadId), "OTHER");
		return () -> refusePaper(manager, leadId, body);
	}

	private Callable<Result> cancelling(String leadId) throws Exception {
		Map<String, Object> body = cancellation(checkContextOk(manager, leadId));
		return () -> cancelPaper(manager, leadId, body);
	}

	private Callable<Result> recording(String leadId, String phone) throws Exception {
		Map<String, Object> body = evidence(NAME, phone, versionOf(sale, leadId));
		return () -> record(sale, leadId, body);
	}

	private static void assertHeard(Result withdrawal) {
		assertEquals(204, withdrawal.status(), withdrawal.rawBody());
	}

	// ==================== against the account ====================

	/** The account has given its password and waits for the lead: behind the yes it is told nothing but leaves its time. */
	@Test
	void yes_vsAccountsWithdrawal_bothOrders() throws Exception {
		for (boolean yesFirst : List.of(true, false)) {
			Confirmed account = completedOnPaper("Race Yes Withdrawal " + yesFirst);
			String lead = account.leadId();

			Outcome outcome = race(leadHeld(lead), yesFirst, answering(lead, AGREED), () -> withdrawal(account));

			SurveyApiTestSupport.ok(outcome.answer());
			if (yesFirst) {
				assertRefused(404, "NOT_FOUND", outcome.other());
				assertNull(proofRow(account.proofId()).get("withdrawn_at"));
			} else {
				assertHeard(outcome.other());
				notHeard(account);
			}
			assertEquals(yesFirst ? 0 : 1, events(lead, WITHDRAWN).size());
			assertEquals(yesFirst ? 0 : 1, notices(account.account(), WITHDRAWN));
			assertEquals(1, events(lead, NOT_COUNTED).size());
			assertEquals(yesFirst, usable(lead));
		}
	}

	/** A yes ends when a doubt is stored, and not a moment before. */
	@Test
	void doubt_vsAccountsWithdrawal_bothOrders() throws Exception {
		for (boolean doubtFirst : List.of(true, false)) {
			Confirmed account = completedOnPaper("Race Doubt Withdrawal " + doubtFirst);
			String lead = account.leadId();
			yes(lead);

			Outcome outcome = race(leadHeld(lead), doubtFirst, answering(lead, IN_DOUBT), () -> withdrawal(account));

			SurveyApiTestSupport.ok(outcome.answer());
			if (doubtFirst) {
				assertHeard(outcome.other());
			} else {
				assertRefused(404, "NOT_FOUND", outcome.other());
			}
			assertEquals(doubtFirst ? 0 : 1, events(lead, NOT_COUNTED).size());
			assertEquals(!doubtFirst, usable(lead));
		}
	}

	// ==================== two answers ====================

	@Test
	void yes_twice_secondFindsNothing() throws Exception {
		Confirmed account = wentToPaper("Race Yes Twice");
		String lead = account.leadId();
		Map<String, Object> said = oldConfirmations(latestEvidence(lead), AGREED);

		Outcome outcome = race(leadHeld(lead), true, answering(manager, lead, said), answering(admin, lead, said));

		SurveyApiTestSupport.ok(outcome.answer());
		assertRefused(409, "INTAKE_STATE", outcome.other());
		assertEquals(List.of(manager.userId()), answersOn(lead).stream().map(row -> row.get("recorded_by_user_id")).toList());
	}

	/** Whichever comes second, the account keeps its say: the call for the yes was before the landlord changed their mind. */
	@Test
	void yes_vsNoAndDoubt_bothOrders() throws Exception {
		for (String undoing : List.of("NOT_AGREED", IN_DOUBT)) {
			for (boolean yesFirst : List.of(true, false)) {
				Confirmed account = wentToPaper("Race Yes " + undoing + " " + yesFirst);
				String lead = account.leadId();
				Callable<Result> yes = answering(lead, AGREED);

				Outcome outcome = race(leadHeld(lead), yesFirst, yes, answering(lead, undoing));

				SurveyApiTestSupport.ok(outcome.other());
				if (yesFirst) {
					SurveyApiTestSupport.ok(outcome.answer());
				} else {
					assertRefused(400, "PAPER_CHECK_INCOMPLETE", outcome.answer());
					assertEquals(List.of("contactedAt"), fieldsOf(outcome.answer()));
				}
				assertEquals(yesFirst ? 2 : 1, answersOn(lead).size());
				heard(account);
			}
		}
	}

	// ==================== against what staff do on the same lead ====================

	/** The yes rests on its evidence: stored first it ends with that evidence, and evidence that is gone takes none. */
	@Test
	void yes_vsRefusalCancellationOrNewRecording_bothOrders() throws Exception {
		for (String command : List.of("refusal", "cancellation", "recording")) {
			for (boolean yesFirst : List.of(true, false)) {
				String text = "Race Yes " + command + " " + yesFirst;
				Confirmed account = command.equals("cancellation") ? acceptedOnPaper(text) : wentToPaper(text);
				String lead = account.leadId();
				Callable<Result> other = switch (command) {
					case "refusal" -> refusing(lead);
					case "cancellation" -> cancelling(lead);
					default -> recording(lead, account.phone());
				};

				Outcome outcome = race(leadHeld(lead), yesFirst, answering(lead, AGREED), other);

				SurveyApiTestSupport.ok(outcome.other());
				if (yesFirst) {
					SurveyApiTestSupport.ok(outcome.answer());
				} else {
					assertRefused(409, "INTAKE_STATE", outcome.answer());
				}
				assertEquals(yesFirst ? 1 : 0, answersOn(lead).size(), command);
				heard(account);
			}
		}
	}

	/** Neither needs what the other one changes: one call is enough for both, in whichever order they come. */
	@Test
	void yes_vsAcceptance_bothOrders() throws Exception {
		for (boolean yesFirst : List.of(true, false)) {
			Confirmed account = wentToPaper("Race Yes Acceptance " + yesFirst);
			String lead = account.leadId();

			Outcome outcome = race(leadHeld(lead), yesFirst, answering(lead, AGREED), accepting(lead));

			SurveyApiTestSupport.ok(outcome.answer());
			SurveyApiTestSupport.ok(outcome.other());
			assertEquals("OWNER_CONFIRMED", intakeRow(lead).get("status"));
			notHeard(account);
		}
	}

	/** Whoever worked the first side of a pair answers nothing about the lead that waits, from the ruling on (PL-47). */
	@Test
	void yes_vsDecision_bothOrders() throws Exception {
		for (boolean yesFirst : List.of(true, false)) {
			Confirmed account = wentToPaper("Race Yes Ruling " + yesFirst);
			String lead = account.leadId();
			Passed winner = waiting("Race Yes Ruling Winner " + yesFirst, paperOwners().record(recordPhone()), 14_400);
			TestUser worker = staff("Race Yes Ruling Worker " + yesFirst, "SALES_MANAGER");
			workedOn(winner.leadId(), worker);
			String id = paperOwners().pairOpen(intakeId(lead), intakeId(winner.leadId()));
			Map<String, Object> ruling = decision(id, "SAME_ASSET", intakeId(winner.leadId()), null);
			Map<String, Object> said = oldConfirmations(latestEvidence(lead), AGREED);

			Outcome outcome = race(leadHeld(lead), yesFirst, answering(worker, lead, said), () -> decide(manager, id, ruling));

			SurveyApiTestSupport.ok(outcome.other());
			if (yesFirst) {
				SurveyApiTestSupport.ok(outcome.answer());
			} else {
				assertRefused(403, "CASE_NOT_ALLOWED", outcome.answer());
				assertEquals(List.of(), answersOn(lead));
				assertEquals(1, accessRows(lead, DENIED));
				stored(lead, said);
			}
			notHeard(account);
		}
	}

	// ==================== against what happens to the landlord on another lead ====================

	/** The same landlord on a lead that an account had confirmed; the evidence there waits, or a manager accepted it. */
	private Confirmed alsoOnPaper(String text, String phone, boolean accepted) throws Exception {
		Confirmed account = confirmed(house(unique(text)));
		recorded(account.leadId(), NAME, phone);
		if (accepted) {
			acceptedRightNow(manager, account.leadId());
		}
		return new Confirmed(account.passed(), account.account(), account.requestId(), account.proofId(), phone);
	}

	/** Behind the stop nobody may accept evidence that waited, and about accepted evidence the landlord is asked again. */
	@Test
	void yes_vsStopOfEverything_bothOrders() throws Exception {
		for (boolean accepted : List.of(true, false)) {
			for (boolean yesFirst : List.of(true, false)) {
				Home home = home("Race Yes Stop " + accepted + " " + yesFirst);
				Confirmed account = alsoOnPaper("Race Yes Stop Here " + accepted + " " + yesFirst,
						(String) party(home.record()).get("phone"), accepted);
				String lead = account.leadId();
				assertEquals(home.record(), partyOf(lead));
				Map<String, Object> stop = landlordStop((String) intakeRow(home.leadId()).get("proof_id"),
						versionOf(leader, home.leadId()));

				Outcome outcome = race(recordHeld(home.record()), yesFirst, answering(lead, AGREED),
						() -> withdrawLandlord(leader, home.leadId(), stop));

				SurveyApiTestSupport.ok(outcome.other());
				assertEquals(1, party(home.record()).get("stops"));
				if (yesFirst) {
					SurveyApiTestSupport.ok(outcome.answer());
				} else if (accepted) {
					assertRefused(400, "PAPER_CHECK_INCOMPLETE", outcome.answer());
					assertEquals(List.of("contactedAt"), fieldsOf(outcome.answer()));
					stored(lead, oldConfirmations(latestEvidence(lead), AGREED));
				} else {
					assertRefused(409, "INTAKE_STATE", outcome.answer());
				}
				assertEquals(yesFirst || accepted ? 1 : 0, answersOn(lead).size());
			}
		}
	}

	/**
	 * Whoever typed the landlord's phone may check while others have verified it. The cancellation of the only acceptance, on
	 * another lead, ends that while the answer waits for the record.
	 */
	@Test
	void yes_vsCancellationOnAnotherLead_bothOrders() throws Exception {
		for (boolean yesFirst : List.of(true, false)) {
			String phone = recordPhone();
			String another = selectedHouse("Race Yes Cancelled Elsewhere " + yesFirst).leadId();
			recorded(another, NAME, phone);
			String record = partyOf(another);
			TestUser typer = staff("Race Yes Typer " + yesFirst, "SALES_MANAGER");
			jdbc.update("update landlord_parties set phone_by_user_id = ? where id = ?", typer.userId(), record);
			acceptedRightNow(manager, another);
			Confirmed account = alsoOnPaper("Race Yes Cancelled Here " + yesFirst, phone, false);
			String lead = account.leadId();
			assertEquals(record, partyOf(lead));

			Outcome outcome = race(recordHeld(record), yesFirst,
					answering(typer, lead, oldConfirmations(latestEvidence(lead), AGREED)), cancelling(another));

			SurveyApiTestSupport.ok(outcome.other());
			assertNull(party(record).get("checked_at"));
			if (yesFirst) {
				SurveyApiTestSupport.ok(outcome.answer());
				notHeard(account);
			} else {
				assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", outcome.answer());
				assertEquals(List.of(), answersOn(lead));
				assertEquals(1, accessRows(lead, DENIED));
			}
		}
	}

	/** The landlord gives up the number that the lead left too: from then on it is nobody's, but one on the original paper is. */
	@Test
	void yes_vsReleaseOnAnotherLead_bothOrders() throws Exception {
		for (String number : List.of("LEAD_PHONE", "ORIGINAL_DOCUMENT_PHONE")) {
			for (boolean yesFirst : List.of(true, false)) {
				String phone = recordPhone();
				String record = paperOwners().record(phone);
				String another = waiting("Race Yes Released Elsewhere " + number + yesFirst, record, 14_400).leadId();
				Confirmed account = alsoOnPaper("Race Yes Released Here " + number + yesFirst, phone, false);
				String lead = account.leadId();
				leadPhone(lead, phone);
				Map<String, Object> release = with(phoneRelease(proofInForce(another)), "deadEndConfirmed", true);

				Outcome outcome = race(recordHeld(record), yesFirst,
						answering(manager, lead, byCall(oldConfirmations(latestEvidence(lead), AGREED), number)),
						() -> releasePhone(admin, another, release));

				SurveyApiTestSupport.ok(outcome.other());
				assertNull(party(record).get("phone"));
				if (yesFirst || number.equals("ORIGINAL_DOCUMENT_PHONE")) {
					SurveyApiTestSupport.ok(outcome.answer());
					notHeard(account);
				} else {
					assertRefused(400, "PAPER_CHECK_INCOMPLETE", outcome.answer());
					assertEquals(List.of("numbersUsed"), fieldsOf(outcome.answer()));
					assertEquals(List.of(), answersOn(lead));
				}
			}
		}
	}
}
