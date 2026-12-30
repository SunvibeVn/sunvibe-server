package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Where a landlord's name, phone and paper file are never written (property-create paper-owner spec 9.3; BR-14): no log line,
 * no refusal, no History entry, no message and no access log row, whatever the command met. Needs Docker.
 */
class LandlordPrivacyApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Dấu Vết";
	private static final String REFERENCE = "HS-2044-04404";
	/** What a checker noted. */
	private static final String NOTE = "Cousin answered, zebra lampshade";
	private static final List<String> TABLES = List.of("owner_lead_activities", "outbox_events", "auth_email_notifications",
			"inventory_access_logs", "inventory_intake_events", "landlord_party_history");

	private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
	private final Logger application = (Logger) LoggerFactory.getLogger("vn.sunvibe");
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
	/** Every phone this test typed, by its nine digits, so any way to write it is found. */
	private final List<String> phones = new ArrayList<>();
	private final Map<String, Result> refusals = new LinkedHashMap<>();
	private Level levelBefore;

	@Override
	String phonePrefix() {
		return "0844";
	}

	@BeforeEach
	void captureLogs() {
		levelBefore = application.getLevel();
		application.setLevel(Level.DEBUG);
		logs.start();
		root.addAppender(logs);
	}

	@AfterEach
	void releaseLogs() {
		root.detachAppender(logs);
		logs.stop();
		application.setLevel(levelBefore);
	}

	private String phone() {
		String phone = recordPhone();
		phones.add(phone.substring(3));
		return phone;
	}

	private Map<String, Object> marked(String leadId, String phone) throws Exception {
		Map<String, Object> body = evidence(NAME, phone, versionOf(sale, leadId));
		body.put("fileReference", REFERENCE);
		return body;
	}

	private Result sent(String leadId, String phone) throws Exception {
		return record(sale, leadId, marked(leadId, phone));
	}

	private void refused(String what, int status, Result answer) {
		assertEquals(status, answer.status(), what + ": " + answer.rawBody());
		refusals.put(what, answer);
	}

	/** Which of the typed values this text holds; a phone is searched on the digits alone. */
	private List<String> found(String text) {
		List<String> found = new ArrayList<>();
		for (String value : List.of(NAME, REFERENCE, NOTE)) {
			if (text.contains(value)) {
				found.add(value);
			}
		}
		String digits = text.replaceAll("\\D", "");
		for (String phone : phones) {
			if (digits.contains(phone)) {
				found.add(phone);
			}
		}
		return found;
	}

	private List<String> lines() {
		List<String> lines = new ArrayList<>();
		synchronized (logs) {
			for (ILoggingEvent event : logs.list) {
				lines.add(event.getLoggerName() + " " + event.getFormattedMessage());
				for (IThrowableProxy cause = event.getThrowableProxy(); cause != null; cause = cause.getCause()) {
					lines.add(cause.getClassName() + " " + cause.getMessage());
				}
			}
		}
		return lines;
	}

	private void assertFoundIn(String line, String value) {
		LoggerFactory.getLogger(LandlordPrivacyApiPostgresTest.class).debug("{}", line);
		List<String> hits = lines().stream().filter(each -> found(each).contains(value)).toList();
		assertEquals(1, hits.size(), "the search does not see: " + line);
		synchronized (logs) {
			logs.list.clear();
		}
	}

	@Test
	void commands_leaveNoValue() throws Exception {
		Passed passed = selectedHouse("Privacy Lead");
		String lead = passed.leadId();
		String first = phone();
		String national = first.substring(3);
		assertFoundIn("Called 0" + national.substring(0, 3) + " " + national.substring(3, 6) + "." + national.substring(6), national);
		assertFoundIn("Spoke with " + NAME, NAME);

		SurveyApiTestSupport.ok(sent(lead, first));
		SurveyApiTestSupport.ok(sent(lead, phone()));
		SurveyApiTestSupport.ok(landlord(sale, lead));

		String staffPhone = phone();
		TestUser employee = staff("Privacy Employee", "SALE");
		jdbc.update("update users set phone_key = ? where id = ?", staffPhone, employee.userId());
		refused("a staff phone", 400, sent(lead, staffPhone));

		Map<String, Object> stale = marked(lead, first);
		stale.put("expectedVersion", 99L);
		refused("a stale version", 409, record(sale, lead, stale));

		badBodies(lead);
		portThrows(lead);
		logRowFails(lead);
		updateMeetsTheIndex(lead);

		Passed result = house(unique("Privacy Result"));
		onAccountPath(() -> createdHouse(result, owner()));
		String proof = paperOwners().paperResult(result.leadId(), paperOwners().record(phone()), Instant.now().minusSeconds(3600));
		paperOwners().withdraw(proof, Instant.now());
		refused("another landlord", 409, sent(result.leadId(), phone()));

		Passed parts = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Privacy Parts"), "P101", "P102");
		selected(parts.leadId(), List.of(parts.spaceIds().getFirst()));
		SurveyApiTestSupport.ok(sent(parts.leadId(), phone()));
		selected(parts.leadId(), List.of(parts.spaceIds().getLast()));
		SurveyApiTestSupport.ok(landlord(sale, parts.leadId()));

		assertNoValueLeft();
	}

	/**
	 * What a checker notes, and what the check read of the landlord: in the evidence and the record's history, where the note
	 * belongs, and nowhere else.
	 */
	@Test
	void checks_leaveNoValue() throws Exception {
		String phone = phone();
		String lead = selectedHouse("Privacy Check").leadId();
		assertFoundIn("The checker wrote: " + NOTE, NOTE);
		SurveyApiTestSupport.ok(sent(lead, phone));
		Map<String, Object> accepting = noted(meeting(checkContextOk(manager, lead)));

		TestUser worker = staff("Privacy Worker", "SALES_MANAGER");
		workedOn(lead, worker);
		refused("a worker accepts", 403, accept(worker, lead, accepting));
		refused("a worker reads", 403, checkContext(worker, lead));
		refused("an unknown field", 400, accept(manager, lead, with(accepting, "note", NOTE + phone)));
		refused("a number as a value", 400, accept(manager, lead, with(accepting, "leadSentBy", phone)));
		refused("a number as a time", 400, accept(manager, lead, with(accepting, "contactedAt", phone)));
		refused("a number in the note", 400, accept(manager, lead, with(accepting, "basis", NOTE + " 079000000000")));
		refused("another name", 400, accept(manager, lead, with(accepting, "nameMatchesPaper", false)));
		refused("a stale version", 409, accept(manager, lead, with(accepting, "expectedVersion", 99)));
		refused("a later number", 400, refusePaper(manager, lead, noted(refusal(checkContextOk(manager, lead), "PHONE_OUTDATED"))));
		refused("nothing accepted", 409, cancelPaper(manager, lead, noted(cancellation(checkContextOk(manager, lead)))));
		ports.staffContact(LandlordTestPorts.Mode.FAILS);
		refused("the staff answer fails", 500, accept(manager, lead, accepting));
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);
		refused("a staff phone", 400, accept(manager, lead, accepting));
		whileLogFails("LANDLORD_PHONE_REFUSED", () -> {
			refused("the log row fails", 400, accept(admin, lead, accepting));
			return null;
		});
		ports.staffContact(LandlordTestPorts.Mode.REAL);
		String record = partyOf(lead);
		String another = phone();
		paperOwners().phone(record, another);
		refused("another number by now", 409, accept(manager, lead, accepting));
		paperOwners().phone(record, phone);
		paperOwners().recheck(record, Instant.now());
		refused("a recheck", 409, accept(manager, lead, accepting));
		paperOwners().recheck(record, null);

		done(accept(manager, lead, accepting));
		refused("accepted before", 409, accept(manager, lead, accepting));
		done(cancelPaper(manager, lead, noted(cancellation(checkContextOk(manager, lead)))));
		SurveyApiTestSupport.ok(sent(lead, phone));
		done(refusePaper(manager, lead, noted(refusal(checkContextOk(manager, lead), "OTHER"))));
		SurveyApiTestSupport.ok(sent(lead, phone));
		refused("a second refusal", 403, refusePaper(manager, lead, noted(refusal(checkContextOk(manager, lead), "OTHER"))));

		assertNoValueLeft();
	}

	/**
	 * What a manager notes about two owners, and their names: in the case for whoever may answer, and nowhere else, whatever a
	 * decision, an answer, a read or the list met.
	 */
	@Test
	void answers_leaveNoValue() throws Exception {
		TestUser third = staff("Privacy Third Manager", "SALES_MANAGER");
		TestUser worker = staff("Privacy Case Worker", "SALES_MANAGER");
		Passed first = selectedHouse("Privacy Case Home");
		SurveyApiTestSupport.ok(sent(first.leadId(), phone()));
		done(accept(manager, first.leadId(), noted(meeting(checkContextOk(manager, first.leadId())))));
		readyToComplete(first);
		String home = completed(first.leadId()).path("propertyId").asString();
		Passed second = house(streetOf(home));
		String lead = second.leadId();
		String phone = phone();
		selected(lead, second.spaceIds());
		SurveyApiTestSupport.ok(sent(lead, phone));
		done(accept(manager, lead, noted(meeting(checkContextOk(manager, lead)))));
		String proof = proofInForce(lead);
		assertFoundIn("The case is about " + NAME, NAME);
		done(createTarget(lead, null));
		String path = CASES + "/" + jdbc.queryForObject("select id from inventory_duplicate_cases where intake_id = ?", String.class,
				intakeId(lead));
		workedOn(lead, worker);

		Map<String, Object> decision = new LinkedHashMap<>();
		decision.put("outcome", "SAME_ASSET");
		decision.put("proceedingIntakeId", null);
		decision.put("basis", NOTE);
		decision.put("ownerAnswer", "OTHER_PERSON");
		decision.put("expectedVersion", api.get(manager, path).body().path("version").asLong());
		refusedOf("a decision", path + "/decision", decision, "ownerAnswer", worker, phone);
		refused("a decision without an answer", 400, api.post(manager, path + "/decision", with(decision, "ownerAnswer", null)));
		assertNamedTo(manager, path);
		namedOnly(api.post(manager, path + "/decision", decision));

		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("proofId", proof);
		answer.put("otherProofId", null);
		answer.put("answer", "SAME_PERSON");
		answer.put("basis", NOTE);
		answer.put("expectedVersion", api.get(third, path).body().path("version").asLong());
		refusedOf("an answer", path + "/owner-answers", answer, "answer", worker, phone);
		refused("an answer with an unknown field", 400, api.post(third, path + "/owner-answers", with(answer, "note", NOTE + phone)));
		refused("an answer by its author", 403, api.post(manager, path + "/owner-answers", answer));
		refused("an answer about other evidence", 409,
				api.post(third, path + "/owner-answers", with(answer, "otherProofId", proof)));
		namedOnly(api.post(third, path + "/owner-answers", answer));

		assertNamedTo(third, path);
		refused("a read by somebody who worked there", 403, api.get(worker, path));
		done(api.get(leader, path));
		for (String status : List.of("OPEN", "DECIDED", "ANSWER_DUE")) {
			done(api.get(third, CASES + "?size=50&status=" + status));
		}
		refused("a list of an unknown status", 400, api.get(third, CASES + "?status=" + phone));

		assertNoValueLeft();
	}

	/** Every way in which a decision with an answer, or an answer, is sent back. */
	private void refusedOf(String what, String path, Map<String, Object> body, String answerField, TestUser worker, String phone)
			throws Exception {
		refused(what + " by somebody who worked there", 403, api.post(worker, path, body));
		refused(what + " by a team leader", 403, api.post(leader, path, body));
		refused(what + " with a stale version", 409, api.post(admin, path, with(body, "expectedVersion", 99L)));
		refused(what + " with a number as a value", 400, api.post(admin, path, with(body, answerField, phone)));
		refused(what + " with too long a basis", 400, api.post(admin, path, with(body, "basis", NOTE.repeat(200))));
	}

	/** The names go to this manager, and the words of the decision; no number and no file reference. */
	private void assertNamedTo(TestUser reader, String path) throws Exception {
		namedOnly(api.get(reader, path));
	}

	private void namedOnly(Result answer) {
		SurveyApiTestSupport.ok(answer);
		List<String> values = new ArrayList<>(found(answer.rawBody()));
		values.remove(NOTE);
		assertEquals(List.of(NAME), values);
	}

	/** The steps after an acceptance: the preview says the name to the assignee, and nothing else of them holds a value. */
	@Test
	void results_leaveNoValue() throws Exception {
		String phone = phone();
		Passed passed = selectedHouse("Privacy Result Steps");
		String lead = passed.leadId();
		assertFoundIn("The landlord is " + NAME, NAME);
		SurveyApiTestSupport.ok(sent(lead, phone));
		done(accept(manager, lead, noted(meeting(checkContextOk(manager, lead)))));
		for (StepCall step : laterSteps().values()) {
			done(step.send(sale, passed, versionOf(sale, lead)));
		}
		Result preview = preview(sale, lead);
		SurveyApiTestSupport.ok(preview);
		assertEquals(List.of(NAME), found(preview.rawBody()));
		String hash = preview.body().path("previewHash").asString();

		refusedCompletions(lead, phone, hash);
		done(complete(sale, lead, versionOf(sale, lead), hash));
		refused("another preview afterwards", 409, complete(sale, lead, versionOf(sale, lead), "0".repeat(64)));

		// Ended, not withdrawn: a checker accepts nothing behind a withdrawal
		voided(proofInForce(lead));
		refused("a restoration without evidence", 409, restoration(lead));
		SurveyApiTestSupport.ok(sent(lead, phone));
		refused("a restoration on evidence that waits", 409, restoration(lead));
		done(accept(manager, lead, noted(meeting(checkContextOk(manager, lead)))));
		Long version = versionOf(sale, lead);
		ports.staffContact(LandlordTestPorts.Mode.FAILS);
		refused("a restoration, the staff answer fails", 500, restoration(lead, version));
		ports.staffContact(LandlordTestPorts.Mode.REAL);
		done(restoration(lead));

		assertNoValueLeft();
	}

	/** What staff record when a landlord takes something back, and the check after it: values that somebody typed are refused. */
	@Test
	void withdrawals_leaveNoValue() throws Exception {
		String phone = phone();
		Passed passed = selectedHouse("Privacy Withdrawal");
		String lead = passed.leadId();
		assertFoundIn("The landlord " + NAME + " has a file", NAME);
		SurveyApiTestSupport.ok(sent(lead, phone));
		done(accept(manager, lead, noted(meeting(checkContextOk(manager, lead)))));
		readyToComplete(passed);
		done(complete(sale, lead, versionOf(sale, lead), previewOk(lead).path("previewHash").asString()));
		String proof = (String) intakeRow(lead).get("proof_id");

		Map<String, Object> home = withdrawal(versionOf(sale, lead));
		for (String field : List.of("scope", "toldOn", "channel", "informant", "expectedVersion", "proofId", "landlordVersion")) {
			refused("the phone as " + field, 400, withdrawLandlord(sale, lead, with(home, field, "tel. " + phone)));
		}
		refused("an unknown field", 400, withdrawLandlord(sale, lead, with(home, "note", NAME + " " + phone)));
		refused("the name as a field", 400, withdrawLandlord(sale, lead, with(home, NAME, REFERENCE)));
		refused("a stale version", 409, withdrawLandlord(sale, lead, with(home, "expectedVersion", 99)));
		refused("a stranger", 404, withdrawLandlord(otherSale, lead, home));
		Map<String, Object> everything = landlordStop(proof, versionOf(sale, lead));
		refused("a Sale stops everything", 403, withdrawLandlord(sale, lead, everything));
		refused("another number of homes", 409, withdrawLandlord(manager, lead, with(everything, "affectedProperties", 9)));
		refused("evidence that is not there", 404, withdrawLandlord(manager, lead, with(everything, "proofId", UNKNOWN_ID)));

		ports.allFail();
		done(withdrawLandlord(sale, lead, withdrawal(withdrawalsOk(sale, lead).path("version").asLong())));
		done(withdrawLandlord(manager, lead, landlordStop(proof, withdrawalsOk(manager, lead).path("version").asLong())));
		done(withdrawals(sale, lead));
		done(withdrawals(manager, lead));
		ports.reset();

		SurveyApiTestSupport.ok(sent(lead, phone));
		Map<String, Object> after = noted(with(meeting(checkContextOk(manager, lead)), "contactedAt", Instant.now().toString()));
		refused("a call before the stop", 400, accept(manager, lead, with(after, "contactedAt", Instant.EPOCH.toString())));
		refused("another home", 400, accept(manager, lead, with(after, "stoppedPropertyCode", "tel. " + phone)));
		ports.agreement(LandlordTestPorts.Mode.FAILS);
		refused("the agreement answer fails", 500, accept(manager, lead, with(after, "stillWantsAdvertising", false)));
		ports.agreement(LandlordTestPorts.Mode.REAL);
		done(accept(manager, lead, after));
		done(restoration(lead));

		assertNoValueLeft();
		for (String row : jdbc.queryForList("select t::text from inventory_owner_withdrawals t", String.class)) {
			assertEquals(List.of(), found(row), row);
		}
	}

	/** A command of a manager about the landlord of accepted evidence. */
	private interface ContactCall {
		Result send(TestUser caller, Map<String, Object> body) throws Exception;
	}

	/** Every way in which its body is sent back: a value in another place, a field nobody knows, what was read before. */
	private void refusedContact(String what, TestUser caller, Map<String, Object> body, String phone, ContactCall call)
			throws Exception {
		for (String field : body.keySet()) {
			if (!Set.of("phone", "basis").contains(field)) {
				refused(what + ", the phone as " + field, 400, call.send(caller, with(body, field, "tel. " + phone)));
			}
		}
		if (body.containsKey("basis")) {
			refused(what + ", a number in the note", 400, call.send(caller, with(body, "basis", NOTE + " 079000000000")));
		}
		refused(what + ", an unknown field", 400, call.send(caller, with(body, "note", NAME + " " + phone)));
		refused(what + ", the name as a field", 400, call.send(caller, with(body, NAME, REFERENCE)));
		refused(what + ", by a Sale", 403, call.send(sale, body));
		refused(what + ", other evidence", 404, call.send(caller, with(body, "proofId", UNKNOWN_ID)));
		refused(what + ", a stale version", 409, call.send(caller, with(body, "landlordVersion", 99)));
		String record = (String) proofRow(body.get("proofId")).get("party_id");
		try (Hold held = new Hold("select id from landlord_parties where id = ? for no key update", record)) {
			refused(what + ", while the record is held", 409, call.send(caller, body));
		}
	}

	/** The staff port fails, and leaves the number out, first while the row of that refusal cannot be stored. */
	private void refusedByTheStaffAnswer(String what, TestUser caller, Map<String, Object> body, ContactCall call) throws Exception {
		ports.staffContact(LandlordTestPorts.Mode.FAILS);
		refused(what + ", the staff answer fails", 500, call.send(caller, body));
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);
		whileLogFails("LANDLORD_PHONE_REFUSED", () -> {
			refused(what + ", the log row fails", 400, call.send(caller, body));
			return null;
		});
		refused(what + ", a staff phone", 400, call.send(caller, body));
		ports.staffContact(LandlordTestPorts.Mode.REAL);
	}

	/** Somebody has the number, and somebody writes it while the change is under way. */
	private void refusedByAHolder(Map<String, Object> change, ContactCall call) throws Exception {
		String holder = phone();
		String elsewhere = selectedHouse("Privacy Contact Holder").leadId();
		SurveyApiTestSupport.ok(sent(elsewhere, holder));
		refused("a change, the number is taken", 409, call.send(admin, with(change, "phone", holder)));
		whileLogFails("LANDLORD_NUMBER_TAKEN", () -> {
			refused("a change, the number is taken and the log row fails", 409, call.send(admin, with(change, "phone", holder)));
			return null;
		});

		Future<Result> late;
		try (Hold written = new Hold(() -> jdbc.update("update landlord_parties set recheck_since = ?, pending_phone = ?,"
				+ " pending_phone_by_user_id = ? where id = ?", Timestamp.from(Instant.now()), change.get("phone"), manager.userId(),
				partyOf(elsewhere)))) {
			late = executor.submit(() -> call.send(admin, change));
			awaitWaiter();
		}
		refused("a change that meets the index", 409, late.get(60, TimeUnit.SECONDS));
		assertTrue(lines().stream().anyMatch(line -> line.contains("uq_landlord_parties_pending_phone")),
				"the driver's message was logged, so its silence about the number says something");
	}

	/** What managers type about a landlord's contact and note about it: in the record and its history, and nowhere else. */
	@Test
	void contacts_leaveNoValue() throws Exception {
		TestUser worker = staff("Privacy Contact Worker", "SALES_MANAGER");
		String phone = phone();
		String lead = selectedHouse("Privacy Contact").leadId();
		assertFoundIn("The new contact is " + NAME, NAME);
		SurveyApiTestSupport.ok(sent(lead, phone));
		done(accept(manager, lead, noted(meeting(checkContextOk(manager, lead)))));
		leadPhone(lead, phone);
		workedOn(lead, worker);
		String proof = proofInForce(lead);

		ContactCall changing = (caller, body) -> changeContact(caller, lead, body);
		Map<String, Object> change = with(contact(proof, NAME + " Hai", phone()), "deadEndConfirmed", true);
		refusedContact("a change", admin, change, phone, changing);
		refused("a change, another number of homes", 409, changing.send(admin, with(change, "affectedProperties", 9)));
		refusedByTheStaffAnswer("a change", admin, change, changing);
		refusedByAHolder(change, changing);
		SurveyApiTestSupport.ok(changing.send(admin, with(change, "phone", phone())));

		ContactCall checking = (caller, body) -> checkContact(caller, lead, body);
		Map<String, Object> check = noted(contactCheck(proof, "NEW_CONTACT"));
		refusedContact("a recheck", manager, check, phone, checking);
		refused("a recheck, the number as one of those used", 400,
				checking.send(manager, with(with(check, "method", "CALL"), "numbersUsed", List.of(phone))));
		refused("a recheck, a call before the change", 400, checking.send(manager, with(check, "contactedAt", Instant.EPOCH.toString())));
		refused("a recheck by a worker", 403, checking.send(worker, check));
		refused("a recheck by who typed it", 403, checking.send(admin, check));
		refusedByTheStaffAnswer("a recheck", manager, check, checking);
		SurveyApiTestSupport.ok(checking.send(manager, check));
		refused("a recheck that is not due", 409, checking.send(manager, check));

		ContactCall releasing = (caller, body) -> releasePhone(caller, lead, body);
		leadPhone(lead, (String) party(partyOf(lead)).get("phone"));
		Map<String, Object> release = with(noted(phoneRelease(proof)), "deadEndConfirmed", true);
		refusedContact("a release", admin, release, phone, releasing);
		ports.leadPhone(LandlordTestPorts.Mode.FAILS);
		refused("a release, the lead answer fails", 500, releasing.send(admin, release));
		ports.leadPhone(LandlordTestPorts.Mode.REAL);
		SurveyApiTestSupport.ok(releasing.send(admin, release));

		ContactCall restoring = (caller, body) -> restoreLeadPhone(caller, lead, body);
		Map<String, Object> back = noted(leadPhoneRestoration(proof));
		refusedContact("a number taken back", manager, back, phone, restoring);
		refused("a number taken back by a worker", 403, restoring.send(worker, back));
		SurveyApiTestSupport.ok(restoring.send(manager, back));
		refused("a number taken back twice", 409, restoring.send(manager, back));

		String another = selectedHouse("Privacy Correction").leadId();
		SurveyApiTestSupport.ok(sent(another, phone()));
		done(accept(manager, another, noted(meeting(checkContextOk(manager, another)))));
		Map<String, Object> correction = with(with(correction(another), "fullName", NAME + " Ba"), "fileReference", REFERENCE);
		refusedContact("a correction", admin, correction, phone, (caller, body) -> correct(caller, another, body));
		done(correct(admin, another, correction));

		assertNoValueLeft();
	}

	/** What a landlord said about the accounts that confirmed before, and what the checker noted of it: only the check shows it. */
	@Test
	void oldConfirmations_leaveNoValue() throws Exception {
		String phone = phone();
		Passed passed = house(unique("Privacy Old Confirmations"));
		String lead = passed.leadId();
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		assertFoundIn("The landlord said: " + NOTE, NOTE);
		SurveyApiTestSupport.ok(sent(lead, phone));
		Map<String, Object> yes = noted(oldConfirmations(proofInForce(lead), "AGREED"));

		TestUser worker = staff("Privacy Answer Worker", "SALES_MANAGER");
		workedOn(lead, worker);
		refused("a worker answers", 403, answerOldConfirmations(worker, lead, yes));
		whileLogFails("PAPER_CHECK_DENIED", () -> {
			TestUser another = staff("Privacy Answer Another", "SALES_MANAGER");
			workedOn(lead, another);
			refused("the log row fails", 403, answerOldConfirmations(another, lead, yes));
			return null;
		});
		refused("an unknown field", 400, answerOldConfirmations(manager, lead, with(yes, "note", NOTE + phone)));
		refused("a number as a value", 400, answerOldConfirmations(manager, lead, with(yes, "confirmedBy", phone)));
		refused("a number in the note", 400, answerOldConfirmations(manager, lead, with(yes, "basis", NOTE + " 079000000000")));
		refused("a call to nobody", 400, answerOldConfirmations(manager, lead, with(yes, "method", "CALL")));
		done(answerOldConfirmations(manager, lead, yes));
		refused("nothing to answer about", 409, answerOldConfirmations(manager, lead, yes));
		refused("a try in vain", 404, withdraw(account, issued.requestId(), passwordOf(account)));
		done(answerOldConfirmations(manager, lead, noted(oldConfirmations(proofInForce(lead), "NOT_AGREED"))));
		done(answerOldConfirmations(manager, lead, noted(oldConfirmations(proofInForce(lead), "IN_DOUBT"))));

		done(block(sale, lead));
		done(withdrawals(manager, lead));
		assertNoValueLeft();
	}

	/** An account that had confirmed the lead stops its result: neither its command nor what staff read after it names the landlord. */
	@Test
	void accountsStop_leavesNoValue() throws Exception {
		String phone = phone();
		Passed passed = house(unique("Privacy Account Stop"));
		String lead = passed.leadId();
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		assertFoundIn("The landlord behind the account is " + NAME, NAME);
		SurveyApiTestSupport.ok(sent(lead, phone));
		done(accept(manager, lead, noted(meeting(checkContextOk(manager, lead)))));
		readyToComplete(passed);
		done(complete(sale, lead, versionOf(sale, lead), previewOk(lead).path("previewHash").asString()));

		refused("a wrong password", 400, withdraw(account, issued.requestId(), "wrong-password"));
		Result withdrawn = withdraw(account, issued.requestId(), passwordOf(account));
		assertEquals(204, withdrawn.status());
		assertEquals("", withdrawn.response().body());

		done(block(sale, lead));
		done(withdrawals(manager, lead));
		SurveyApiTestSupport.ok(landlord(sale, lead));
		done(withdrawLandlord(sale, lead, withdrawal(versionOf(sale, lead))));
		assertNoValueLeft();
	}

	private Result restoration(String lead) throws Exception {
		return restoration(lead, versionOf(sale, lead));
	}

	private Result restoration(String lead, Long version) throws Exception {
		return api.post(sale, base(lead) + "/restoration", Map.of("expectedVersion", version));
	}

	private void refusedCompletions(String lead, String phone, String hash) throws Exception {
		Long version = versionOf(sale, lead);
		refused("a completion of a stale version", 409, complete(sale, lead, version + 1, hash));
		refused("a completion of a stale preview", 409, complete(sale, lead, version, "0".repeat(64)));
		ports.staffContact(LandlordTestPorts.Mode.FAILS);
		refused("a completion, the staff answer fails", 500, complete(sale, lead, version, hash));
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);
		refused("a completion with a staff phone", 400, complete(sale, lead, version, hash));
		whileLogFails("LANDLORD_PHONE_REFUSED", () -> {
			refused("a completion, the log row fails", 400, complete(sale, lead, version, hash));
			return null;
		});
		ports.staffContact(LandlordTestPorts.Mode.REAL);
		String record = partyOf(lead);
		paperOwners().recheck(record, Instant.now());
		refused("a completion under a recheck", 409, complete(sale, lead, version, hash));
		paperOwners().phone(record, null);
		refused("a completion without a phone", 409, complete(sale, lead, version, hash));
		paperOwners().phone(record, phone);
		paperOwners().recheck(record, null);
		try (Hold held = new Hold("select id from landlord_parties where id = ? for no key update", record)) {
			refused("a completion while the record is held", 409, complete(sale, lead, version, hash));
		}
	}

	private static Map<String, Object> noted(Map<String, Object> body) {
		return with(body, "basis", NOTE);
	}

	/** The block that a command answers with names nobody either. */
	private void done(Result answer) {
		SurveyApiTestSupport.ok(answer);
		assertEquals(List.of(), found(answer.rawBody()), answer.rawBody());
	}

	private void badBodies(String lead) throws Exception {
		String phone = phone();
		Map<String, Object> phoneAsName = marked(lead, phone);
		phoneAsName.put("0" + phone.substring(3), "x");
		refused("the phone as a field", 400, record(sale, lead, phoneAsName));
		Map<String, Object> unknown = marked(lead, phone);
		unknown.put("note", NAME + " " + phone);
		refused("an unknown field", 400, record(sale, lead, unknown));
		Map<String, Object> phoneInName = marked(lead, phone);
		phoneInName.put("fullName", NAME + " " + phone);
		refused("the phone in the name", 400, record(sale, lead, phoneInName));
		for (String field : List.of("documentType", "documentDate", "expectedVersion", "fileReference")) {
			Map<String, Object> wrongPlace = marked(lead, phone);
			wrongPlace.put(field, "tel. " + phone);
			refused("the phone as " + field, 400, record(sale, lead, wrongPlace));
		}
		Map<String, Object> nested = marked(lead, phone);
		nested.put("phone", Map.of("number", phone));
		refused("the phone in an object", 400, record(sale, lead, nested));
	}

	private void portThrows(String lead) throws Exception {
		ports.staffContact(LandlordTestPorts.Mode.FAILS);
		refused("the staff answer fails", 500, sent(lead, phone()));
		ports.staffContact(LandlordTestPorts.Mode.REAL);
	}

	private void logRowFails(String lead) throws Exception {
		ports.staffContact(LandlordTestPorts.Mode.LEAVES_OUT);
		jdbc.execute("create function fail_landlord_privacy_log() returns trigger language plpgsql as"
				+ " $$ begin raise exception 'Test double: the access log insert failed.'; end $$");
		jdbc.execute("create trigger fail_landlord_privacy_log before insert on inventory_access_logs for each row"
				+ " when (new.action = 'LANDLORD_PHONE_REFUSED') execute function fail_landlord_privacy_log()");
		try {
			refused("the log row fails", 400, sent(lead, phone()));
		} finally {
			jdbc.execute("drop trigger fail_landlord_privacy_log on inventory_access_logs");
			jdbc.execute("drop function fail_landlord_privacy_log()");
			ports.staffContact(LandlordTestPorts.Mode.REAL);
		}
		assertTrue(lines().stream().anyMatch(line -> line.contains("The access log row LANDLORD_PHONE_REFUSED was not stored")),
				"the capture sees the application's own lines");
	}

	/** Another connection takes the number between the question who has it and the correction of this lead's record. */
	private void updateMeetsTheIndex(String lead) throws Exception {
		String phone = phone();
		String holder = ids.generateId();
		Map<String, Object> body = marked(lead, phone);
		Future<Result> answer;
		try (Hold taken = new Hold(() -> jdbc.update("insert into landlord_parties (id, full_name, phone, state, stops,"
				+ " created_by_user_id, name_by_user_id, phone_by_user_id, version, created_at, updated_at) values (?, 'Record Holder',"
				+ " ?, 'ACTIVE', 0, ?, ?, ?, 0, now(), now())", holder, phone, sale.userId(), sale.userId(), sale.userId()))) {
			answer = executor.submit(() -> record(sale, lead, body));
			awaitWaiter();
		}
		Result recorded = answer.get(60, TimeUnit.SECONDS);
		SurveyApiTestSupport.ok(recorded);
		assertEquals(holder, evidenceInForce(lead).get("party_id"));
		assertTrue(lines().stream().anyMatch(line -> line.contains("uq_landlord_parties_phone")),
				"the driver's message was logged, so its silence about the number says something");
	}

	private void awaitWaiter() throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (count("select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()") < 1) {
			assertTrue(System.nanoTime() < deadline, "the recording never met the index");
			Thread.sleep(10);
		}
	}

	private void assertNoValueLeft() {
		for (Map.Entry<String, Result> refusal : refusals.entrySet()) {
			assertEquals(List.of(), found(refusal.getValue().rawBody()), refusal.getKey());
		}
		for (String line : lines()) {
			assertEquals(List.of(), found(line), line);
		}
		for (String table : TABLES) {
			// The history is where a checker's note is kept, and nothing else of these
			List<String> kept = table.equals("landlord_party_history") ? List.of(NOTE) : List.of();
			for (String row : jdbc.queryForList("select t::text from " + table + " t", String.class)) {
				assertEquals(List.of(), found(row).stream().filter(value -> !kept.contains(value)).toList(), table + ": " + row);
			}
		}
	}
}
