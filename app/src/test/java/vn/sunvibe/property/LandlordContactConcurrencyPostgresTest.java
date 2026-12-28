package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What a manager does about a landlord's contact against each command it can meet (property-create paper-owner spec 6.1, 6.3).
 * Another connection holds the row both commands need; they queue behind it in a known order, so each race has one outcome.
 * Needs Docker.
 */
class LandlordContactConcurrencyPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Đồng Thời";
	private static final String MOVED_ON = "CONCURRENT_MODIFICATION";
	private static final String NO_GOOD_EVIDENCE = "OWNER_PROOF_REQUIRED";
	private static final String TAKEN = "LANDLORD_NUMBER_TAKEN";

	@Override
	String phonePrefix() {
		return "0799";
	}

	// ==================== the queue ====================

	private Hold recordHeld(String... recordIds) throws Exception {
		return new Hold(() -> List.of(recordIds).stream().sorted().forEach(id -> jdbc.queryForList(
				"select id from landlord_parties where id = ? for no key update", id)));
	}

	/** The two answers, and a moment at which the first command still waited. */
	private record Answers(Result first, Result second, Instant waiting) {
	}

	/** Both wait behind what is held, in this order; then it is let go. */
	private Answers inOrder(Hold held, Callable<Result> first, Callable<Result> second) throws Exception {
		return ports.withRecordWaitOfTheCommand(() -> {
			Future<Result> one;
			Future<Result> two;
			Instant waiting;
			try (held) {
				one = executor.submit(first);
				awaitWaiters(1);
				two = executor.submit(second);
				awaitWaiters(2);
				waiting = Instant.now();
			}
			return new Answers(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS), waiting);
		});
	}

	/** The first one waits and has its number by then; the second one, which needs the same number, is answered meanwhile. */
	private Answers whileItWaits(Hold held, Callable<Result> first, Callable<Result> second) throws Exception {
		return ports.withRecordWaitOfTheCommand(() -> {
			Future<Result> one;
			Result two;
			Instant waiting;
			try (held) {
				one = executor.submit(first);
				awaitWaiters(1);
				two = second.call();
				waiting = Instant.now();
			}
			return new Answers(one.get(60, TimeUnit.SECONDS), two, waiting);
		});
	}

	/** What the command about the contact and the other command answered, whichever of them came first. */
	private record Outcome(Result contact, Result other, Instant waiting) {
	}

	private Outcome race(Hold held, boolean contactFirst, Callable<Result> contact, Callable<Result> other) throws Exception {
		Answers answers = inOrder(held, contactFirst ? contact : other, contactFirst ? other : contact);
		return contactFirst ? new Outcome(answers.first(), answers.second(), answers.waiting())
				: new Outcome(answers.second(), answers.first(), answers.waiting());
	}

	/** A command takes its time once it holds the record: what happened while it waited is earlier than what it writes. */
	private void assertTimedAfter(Instant waiting, String record, String column) {
		Instant stored = ((Timestamp) party(record).get(column)).toInstant();
		assertFalse(stored.isBefore(waiting.truncatedTo(ChronoUnit.MICROS)), column + " " + stored + ", still waiting at " + waiting);
	}

	private static void assertNoDeadlock(CapturedOutput output) {
		assertFalse(output.getAll().contains("40P01"));
		assertFalse(output.getAll().contains("deadlock detected"));
	}

	// ==================== the commands, with what their callers read before the race ====================

	/** Accepted evidence of a landlord on an open intake: its lead, its id, the record and the phone the record has. */
	private record Known(String leadId, String proofId, String record, String phone) {
	}

	private Known known(String text) throws Exception {
		String phone = recordPhone();
		return knownAs(paperOwners().record(phone), phone, text);
	}

	private Known knownAs(String record, String phone, String text) throws Exception {
		String lead = selectedHouse(text).leadId();
		return new Known(lead, paperOwners().accepted(intakeId(lead), record, Instant.now().minusSeconds(3600)), record, phone);
	}

	/** The same with another phone that waits for a recheck, typed by this manager. */
	private Known changed(String text, TestUser typer, String newPhone) throws Exception {
		Known known = known(text);
		contactChanged(typer, known.leadId(), null, newPhone);
		return known;
	}

	/** The same landlord on another lead, so that two commands wait for the landlord and not for one lead. */
	private Known elsewhere(Known known) throws Exception {
		return knownAs(known.record(), known.phone(), "Race Same Landlord Elsewhere");
	}

	private Callable<Result> changing(TestUser caller, String leadId, String proofId, String fullName, String phone) {
		Map<String, Object> body = with(contact(proofId, fullName, phone), "deadEndConfirmed", true);
		return () -> changeContact(caller, leadId, body);
	}

	private Callable<Result> changing(TestUser caller, Known known, String phone) {
		return changing(caller, known.leadId(), known.proofId(), null, phone);
	}

	private Callable<Result> releasing(TestUser caller, Known known) {
		Map<String, Object> body = with(phoneRelease(known.proofId()), "deadEndConfirmed", true);
		return () -> releasePhone(caller, known.leadId(), body);
	}

	private Callable<Result> rechecking(TestUser caller, Known known) {
		Map<String, Object> body = contactCheck(known.proofId(), "NEW_CONTACT");
		return () -> checkContact(caller, known.leadId(), body);
	}

	private Callable<Result> recording(String leadId, String phone) throws Exception {
		Map<String, Object> body = evidence(NAME, phone, versionOf(sale, leadId));
		return () -> record(sale, leadId, body);
	}

	/** The checker meets the landlord when it is sent. */
	private Callable<Result> accepting(String leadId) throws Exception {
		Map<String, Object> body = meeting(checkContextOk(manager, leadId));
		return () -> accept(manager, leadId, with(body, "contactedAt", Instant.now().toString()));
	}

	private Callable<Result> completing(String leadId) throws Exception {
		Long version = versionOf(sale, leadId);
		String hash = previewOk(leadId).path("previewHash").asString();
		return () -> complete(sale, leadId, version, hash);
	}

	private Callable<Result> restoring(String leadId) throws Exception {
		Map<String, Object> body = Map.of("expectedVersion", versionOf(sale, leadId));
		return () -> api.post(sale, base(leadId) + "/restoration", body);
	}

	private int historyOf(String record, String type) {
		return (int) historyOf(record).stream().filter(type::equals).count();
	}

	/** The records that have this phone, or have it waiting. */
	private int holdersOf(String phone) {
		return count("select count(*) from landlord_parties where discarded_at is null and (phone = ? or pending_phone = ?)", phone,
				phone);
	}

	// ==================== one number ====================

	/** Whoever has the lock of the number first gets it; the other one finds the holder when it is sent again. */
	@Test
	void change_vsEvidenceWithTheNumber_bothOrders() throws Exception {
		Known known = known("Race Contact Number");
		String recordingLead = selectedHouse("Race Contact Number Evidence").leadId();
		String phone = recordPhone();
		Callable<Result> evidence = recording(recordingLead, phone);
		Answers changedFirst = whileItWaits(recordHeld(known.record()), changing(admin, known, phone), evidence);
		SurveyApiTestSupport.ok(changedFirst.first());
		assertRefused(409, MOVED_ON, changedFirst.second());
		SurveyApiTestSupport.ok(evidence.call());
		assertEquals(known.record(), partyOf(recordingLead));
		assertEquals(1, holdersOf(phone));

		Known other = known("Race Contact Number Too");
		String recordedLead = selectedHouse("Race Contact Number Evidence Too").leadId();
		String taken = recordPhone();
		Callable<Result> change = changing(admin, other, taken);
		// The evidence has its number and its record when it comes to the history
		Answers recordedFirst = whileItWaits(new Hold(() -> jdbc.execute("lock table landlord_party_history in share mode")),
				recording(recordedLead, taken), change);
		SurveyApiTestSupport.ok(recordedFirst.first());
		assertRefused(409, MOVED_ON, recordedFirst.second());
		assertRefused(409, TAKEN, change.call());
		assertEquals(List.of(partyOf(recordedLead)), recordsWith(taken).stream().map(row -> row.get("id")).toList());
		assertEquals(1, holdersOf(taken));
		assertNull(party(other.record()).get("recheck_since"));
	}

	/** Each manager types the number of the other landlord: neither gets it, and neither waits for the other. */
	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void change_twoRecordsSwapNumbers_noDeadlock(CapturedOutput output) throws Exception {
		Known first = known("Race Contact Swap");
		Known second = known("Race Contact Swap Too");
		List<Map<String, Object>> before = List.of(party(first.record()), party(second.record()));

		Answers answers = inOrder(recordHeld(first.record(), second.record()), changing(admin, first, second.phone()),
				changing(manager, second, first.phone()));

		assertRefused(409, TAKEN, answers.first());
		assertRefused(409, TAKEN, answers.second());
		assertNoDeadlock(output);
		assertEquals(before, List.of(party(first.record()), party(second.record())));
	}

	@Test
	void change_twoRecordsOneNumber_oneWins() throws Exception {
		Known first = known("Race Contact One Number");
		Known second = known("Race Contact One Number Too");
		String phone = recordPhone();
		Callable<Result> late = changing(manager, second, phone);

		Answers answers = whileItWaits(recordHeld(first.record()), changing(admin, first, phone), late);

		SurveyApiTestSupport.ok(answers.first());
		assertRefused(409, MOVED_ON, answers.second());
		assertRefused(409, TAKEN, late.call());
		assertEquals(phone, party(first.record()).get("pending_phone"));
		assertEquals(1, holdersOf(phone));
		assertNull(party(second.record()).get("recheck_since"));
	}

	// ==================== one record ====================

	/**
	 * A checker who read the contact before the change reads it again. An acceptance that changes the record, here one that ends
	 * a stop, sends the manager back too; one that changes nothing on it does not, and its evidence waits for the recheck.
	 */
	@Test
	void change_vsAccept_bothOrders() throws Exception {
		for (boolean changeFirst : List.of(true, false)) {
			for (boolean stopped : List.of(true, false)) {
				Known known = known("Race Contact Accept");
				if (stopped) {
					paperOwners().stopAll(known.record());
				}
				String waiting = selectedHouse("Race Contact Accept Elsewhere").leadId();
				recorded(waiting, NAME, known.phone());

				Outcome outcome = race(recordHeld(known.record()), changeFirst, changing(admin, known, recordPhone()),
						accepting(waiting));

				if (changeFirst) {
					SurveyApiTestSupport.ok(outcome.contact());
					assertRefused(409, MOVED_ON, outcome.other());
					assertEquals("REQUIRED", evidenceInForce(waiting).get("owner_check"));
					continue;
				}
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals("DONE", evidenceInForce(waiting).get("owner_check"));
				if (stopped) {
					assertRefused(409, MOVED_ON, outcome.contact());
					assertNull(party(known.record()).get("recheck_since"));
				} else {
					SurveyApiTestSupport.ok(outcome.contact());
					assertPaperState("RECHECK_REQUIRED", waiting);
				}
			}
		}
	}

	@Test
	void change_twice_atOnce() throws Exception {
		Known known = known("Race Contact Twice");
		Known elsewhere = elsewhere(known);
		String phone = recordPhone();

		Answers answers = inOrder(recordHeld(known.record()), changing(admin, known, phone),
				changing(manager, elsewhere, recordPhone()));

		SurveyApiTestSupport.ok(answers.first());
		assertRefused(409, MOVED_ON, answers.second());
		assertEquals(phone, party(known.record()).get("pending_phone"));
		assertEquals(admin.userId(), party(known.record()).get("pending_phone_by_user_id"));
		assertEquals(1, historyOf(known.record(), "CONTACT_CHANGED"));
		assertTimedAfter(answers.waiting(), known.record(), "recheck_since");
	}

	/** Whoever changes the contact has read how many homes that pauses; a home completed meanwhile is one more. */
	@Test
	void change_vsCompletion_bothOrders() throws Exception {
		for (boolean changeFirst : List.of(true, false)) {
			Known known = known("Race Contact Completion");
			Passed passed = house(unique("Race Contact Completion Elsewhere"));
			acceptedEvidence(passed, NAME, known.phone());
			readyToComplete(passed);
			String elsewhere = passed.leadId();
			int homes = count("select count(*) from properties");

			Outcome outcome = race(recordHeld(known.record()), changeFirst, changing(admin, known, recordPhone()),
					completing(elsewhere));

			if (changeFirst) {
				SurveyApiTestSupport.ok(outcome.contact());
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertEquals(homes, count("select count(*) from properties"));
				assertEquals("OWNER_CONFIRMED", intakeRow(elsewhere).get("status"));
			} else {
				assertEquals(200, outcome.other().status(), outcome.other().rawBody());
				assertRefused(409, "AFFECTED_PROPERTIES_CHANGED", outcome.contact());
				assertNull(party(known.record()).get("recheck_since"));
				assertTrue(usable(elsewhere));
				SurveyApiTestSupport.ok(changing(admin, known, recordPhone()).call());
				assertEquals(Set.of("UNVERIFIED"), Set.copyOf(ownersOf(known.record()).values()));
				assertFalse(usable(elsewhere));
			}
		}
	}

	/** A restoration makes no home, so the count stays; what it verified, a change that comes second pauses again. */
	@Test
	void change_vsRestoration_bothOrders() throws Exception {
		for (boolean changeFirst : List.of(true, false)) {
			TwoLeads home = twoLeadsOneHome("Race Contact Restoration " + changeFirst, Instant.now().minusSeconds(7200));
			String back = home.second().leadId();
			homeWithdrawn(sale, back);
			recorded(back, NAME, home.phone());
			acceptedRightNow(manager, back);
			Map<String, Object> row = intakeRow(back);

			Outcome outcome = race(recordHeld(home.party()), changeFirst,
					changing(admin, home.first().leadId(), home.firstProof(), null, recordPhone()), restoring(back));

			SurveyApiTestSupport.ok(outcome.contact());
			if (changeFirst) {
				assertRefused(409, NO_GOOD_EVIDENCE, outcome.other());
				assertEquals(row, intakeRow(back));
			} else {
				SurveyApiTestSupport.ok(outcome.other());
				assertEquals(proofInForce(back), intakeRow(back).get("proof_id"));
			}
			assertEquals(Map.of(home.home(), "UNVERIFIED"), ownersOf(home.party()));
			assertFalse(usable(back));
		}
	}

	// ==================== the release ====================

	/** Evidence with the number finds the landlord who has it, or a new one once it was given up: never two with one number. */
	@Test
	void release_vsEvidenceWithTheNumber() throws Exception {
		for (boolean releaseFirst : List.of(true, false)) {
			Known known = known("Race Release");
			String lead = selectedHouse("Race Release Evidence").leadId();

			Outcome outcome = race(recordHeld(known.record()), releaseFirst, releasing(admin, known), recording(lead, known.phone()));

			SurveyApiTestSupport.ok(outcome.contact());
			SurveyApiTestSupport.ok(outcome.other());
			assertNull(party(known.record()).get("phone"));
			assertTimedAfter(outcome.waiting(), known.record(), "recheck_since");
			if (releaseFirst) {
				assertNotEquals(known.record(), partyOf(lead));
				assertEquals(List.of(partyOf(lead)), recordsWith(known.phone()).stream().map(row -> row.get("id")).toList());
			} else {
				assertEquals(known.record(), partyOf(lead));
				assertEquals(List.of(), recordsWith(known.phone()));
			}
		}
	}

	/** Who may let the phone of a lead count again is asked again under the lock too: not whoever released the number just now. */
	@Test
	void restoration_vsReleaseOnAnotherLead_asksAgain() throws Exception {
		Known known = known("Race Release Restoration");
		Known elsewhere = elsewhere(known);

		Answers answers = inOrder(recordHeld(known.record()), releasing(manager, known),
				commandOf(leadPhoneRestoration(elsewhere.proofId()), body -> restoreLeadPhone(manager, elsewhere.leadId(), body)));

		SurveyApiTestSupport.ok(answers.first());
		assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", answers.second());
		assertEquals(1, accessRows(elsewhere.leadId(), "PAPER_CHECK_DENIED"));
		assertEquals(0, historyOf(known.record(), "LEAD_PHONE_RESTORED"));
	}

	/** A correction speaks of the landlord its author read, so what another lead changed meanwhile is compared under the lock. */
	@Test
	void correction_vsCommandOnAnotherLead_409() throws Exception {
		for (String command : List.of("change", "release", "stop")) {
			Known known = known("Race Correction Behind " + command);
			Known elsewhere = elsewhere(known);
			Map<String, Object> stop = landlordStop(known.proofId(), versionOf(manager, known.leadId()));
			Callable<Result> first = switch (command) {
				case "change" -> changing(manager, known, recordPhone());
				case "release" -> releasing(manager, known);
				default -> () -> withdrawLandlord(manager, known.leadId(), stop);
			};
			Callable<Result> correction = commandOf(correction(elsewhere.leadId()),
					body -> correct(admin, elsewhere.leadId(), body));
			List<Map<String, Object>> before = proofsOf(elsewhere);

			Answers answers = inOrder(recordHeld(known.record()), first, correction);

			SurveyApiTestSupport.ok(answers.first());
			assertRefused(409, command.equals("stop") ? "INTAKE_STATE" : MOVED_ON, answers.second());
			assertEquals(before, proofsOf(elsewhere), command);
		}
	}

	private List<Map<String, Object>> proofsOf(Known known) {
		return jdbc.queryForList("select * from inventory_owner_proofs where lead_id = ? order by id", known.leadId());
	}

	// ==================== the recheck ====================

	/** Who may check is asked again under the lock: a manager whose own change came first is no checker of it any more. */
	@Test
	void recheck_vsChange_bothOrders() throws Exception {
		String checkedPhone = recordPhone();
		Known checked = changed("Race Recheck First", admin, checkedPhone);
		Known checkedElsewhere = elsewhere(checked);
		Answers checkedFirst = inOrder(recordHeld(checked.record()), rechecking(manager, checked),
				changing(admin, checkedElsewhere, recordPhone()));
		SurveyApiTestSupport.ok(checkedFirst.first());
		assertRefused(409, MOVED_ON, checkedFirst.second());
		assertEquals(checkedPhone, party(checked.record()).get("phone"));
		assertNull(party(checked.record()).get("recheck_since"));

		for (boolean sameManager : List.of(false, true)) {
			Known known = changed("Race Change First", admin, recordPhone());
			Known elsewhere = elsewhere(known);
			String phone = recordPhone();
			TestUser changer = sameManager ? manager : admin;
			Answers changedFirst = inOrder(recordHeld(known.record()), changing(changer, known, phone),
					rechecking(manager, elsewhere));
			SurveyApiTestSupport.ok(changedFirst.first());
			if (sameManager) {
				assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", changedFirst.second());
				assertEquals(1, accessRows(elsewhere.leadId(), "PAPER_CHECK_DENIED"));
			} else {
				assertRefused(409, MOVED_ON, changedFirst.second());
			}
			assertEquals(known.phone(), party(known.record()).get("phone"));
			assertEquals(phone, party(known.record()).get("pending_phone"));
			assertNotNull(party(known.record()).get("recheck_since"));
		}
	}

	/** The second one finds no recheck that is due. */
	@Test
	void recheck_twice_oneStored() throws Exception {
		TestUser changer = staff("Race Contact Changer", "SALES_MANAGER");
		Known known = known("Race Recheck Twice");
		// A name alone: two rechecks of one number that waits would already meet at the lock of that number
		contactChanged(changer, known.leadId(), "Nguyễn Thị Đổi", null);
		Known elsewhere = elsewhere(known);

		Answers answers = inOrder(recordHeld(known.record()), rechecking(manager, known), rechecking(admin, elsewhere));

		SurveyApiTestSupport.ok(answers.first());
		assertRefused(409, "LANDLORD_RECHECK_STATE", answers.second());
		assertEquals(1, historyOf(known.record(), "CONTACT_ACCEPTED"));
		assertEquals(manager.userId(), lastHistory(known.record()).get("actor_user_id"));
		assertTimedAfter(answers.waiting(), known.record(), "checked_at");
	}

	/** A number that waited comes into use under its lock, so nobody reads it as free on the way: one landlord has it. */
	@Test
	void recheck_vsChangeOfAnotherToTheNumber_bothOrders() throws Exception {
		for (boolean recheckFirst : List.of(true, false)) {
			String phone = recordPhone();
			Known known = changed("Race Recheck Number", admin, phone);
			Known another = known("Race Recheck Number Elsewhere");
			Callable<Result> recheck = rechecking(manager, known);
			Callable<Result> change = changing(admin, another, phone);

			Answers answers = whileItWaits(recordHeld(recheckFirst ? known.record() : another.record()),
					recheckFirst ? recheck : change, recheckFirst ? change : recheck);

			assertRefused(409, MOVED_ON, answers.second());
			if (recheckFirst) {
				SurveyApiTestSupport.ok(answers.first());
			} else {
				assertRefused(409, TAKEN, answers.first());
				SurveyApiTestSupport.ok(recheck.call());
			}
			assertRefused(409, TAKEN, change.call());
			assertEquals(phone, party(known.record()).get("phone"));
			assertEquals(1, holdersOf(phone));
			assertNull(party(another.record()).get("recheck_since"));
		}
	}

	/** Behind the recheck the number is nobody's any more, so the evidence is of a landlord of its own. */
	@Test
	void recheck_vsEvidenceWithTheOldNumber() throws Exception {
		for (boolean recheckFirst : List.of(true, false)) {
			String phone = recordPhone();
			Known known = changed("Race Recheck Evidence", admin, phone);
			String lead = selectedHouse("Race Recheck Evidence Elsewhere").leadId();

			Outcome outcome = race(recordHeld(known.record()), recheckFirst, rechecking(manager, known),
					recording(lead, known.phone()));

			SurveyApiTestSupport.ok(outcome.contact());
			SurveyApiTestSupport.ok(outcome.other());
			assertEquals(phone, party(known.record()).get("phone"));
			assertEquals(recheckFirst, !known.record().equals(partyOf(lead)));
			assertEquals(recheckFirst ? 1 : 0, recordsWith(known.phone()).size());
		}
	}

	// ==================== the limits of a wait ====================

	/** Each command about a landlord, as a manager would send it now. */
	private Map<String, Callable<Result>> commandsOn(Known known) throws Exception {
		Map<String, Callable<Result>> commands = new LinkedHashMap<>();
		commands.put("change", changing(admin, known, recordPhone()));
		commands.put("release", releasing(admin, known));
		commands.put("lead phone", commandOf(leadPhoneRestoration(known.proofId()),
				body -> restoreLeadPhone(manager, known.leadId(), body)));
		commands.put("recheck", rechecking(manager, known));
		commands.put("correction", commandOf(correction(known.leadId()), body -> correct(admin, known.leadId(), body)));
		return commands;
	}

	private interface Sender {
		Result send(Map<String, Object> body) throws Exception;
	}

	/** The body is what was read before anything is held. */
	private static Callable<Result> commandOf(Map<String, Object> body, Sender sender) {
		return () -> sender.send(body);
	}

	/**
	 * They wait at once, each on a lead of its own, so for nothing but the landlord: every one ends after its own limit, whatever
	 * the holder does, and stores nothing.
	 */
	@Test
	void contactCommands_recordLockHeld_409After3s() throws Exception {
		Known first = changed("Race Record Wait", admin, recordPhone());
		Map<String, Callable<Result>> commands = new LinkedHashMap<>();
		List<String> leads = new ArrayList<>();
		for (String name : commandsOn(first).keySet()) {
			Known known = knownAs(first.record(), first.phone(), "Race Record Wait " + name);
			commands.put(name, commandsOn(known).get(name));
			leads.add(known.leadId());
		}
		List<List<Object>> before = leads.stream().map(this::storedOf).toList();
		Map<String, Future<Result>> sent = new LinkedHashMap<>();

		try (Hold held = recordHeld(first.record())) {
			commands.forEach((name, command) -> sent.put(name, executor.submit(command)));
			for (Map.Entry<String, Future<Result>> answer : sent.entrySet()) {
				Result result = answer.getValue().get(60, TimeUnit.SECONDS);
				assertEquals("409 " + MOVED_ON, result.status() + " " + result.body().path("code").asString(), answer.getKey());
			}
		}

		assertEquals(before, leads.stream().map(this::storedOf).toList());
	}
}
