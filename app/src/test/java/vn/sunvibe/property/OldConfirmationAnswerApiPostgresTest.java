package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.usecase.intake.InventoryIntakeReadinessUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What the landlord on paper says about the confirmations that accounts gave on the lead before (property-create paper-owner spec
 * 4.7, PL-49): after a yes those accounts can stop nothing there any more. Needs Docker.
 */
class OldConfirmationAnswerApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Xác Nhận";
	private static final String WITHDRAWN = "OWNER_WITHDRAWN";
	private static final String NOT_COUNTED = "OWNER_WITHDRAWAL_NOT_COUNTED";

	@Autowired
	private InventoryIntakeReadinessUseCase readiness;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Override
	String phonePrefix() {
		return "0378";
	}

	/** An account with its confirmation on a lead. */
	private record Confirmed(String leadId, TestUser account, String requestId, String proofId) {
	}

	private Confirmed confirmed(Passed passed) throws Exception {
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		return new Confirmed(passed.leadId(), account, issued.requestId(), jdbc.queryForObject(
				"select id from inventory_owner_proofs where request_id = ?", String.class, issued.requestId()));
	}

	/** An account confirmed on this lead before a Sale recorded evidence on paper, which waits for its check. */
	private Confirmed wentToPaper(String text) throws Exception {
		Confirmed confirmed = confirmed(house(unique(text)));
		recorded(confirmed.leadId(), NAME, recordPhone());
		return confirmed;
	}

	private Result withdrawal(Confirmed confirmed) throws Exception {
		return withdraw(confirmed.account(), confirmed.requestId(), passwordOf(confirmed.account()));
	}

	private void heard(Confirmed confirmed) throws Exception {
		Result answer = withdrawal(confirmed);
		assertEquals(204, answer.status(), answer.rawBody());
	}

	private void notHeard(Confirmed confirmed) throws Exception {
		assertRefused(404, "NOT_FOUND", withdrawal(confirmed));
	}

	/** The landlord of the evidence in force agreed just now that the older confirmations count no more. */
	private void agreed(String leadId) {
		paperOwners().oldConfirmations(proofInForce(leadId), "AGREED", Instant.now());
	}

	/** The rows of this event on every intake of the lead, the oldest first. */
	private List<Map<String, Object>> events(String leadId, String action) {
		return jdbc.queryForList("select e.* from inventory_intake_events e join inventory_intakes i on i.id = e.intake_id"
				+ " where i.lead_id = ? and e.action = ? order by e.occurred_at, e.id", leadId, action);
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
		new UnitIntakeParity(unitIntakes, readiness, jdbc).check(lead, another.leadId());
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
}
