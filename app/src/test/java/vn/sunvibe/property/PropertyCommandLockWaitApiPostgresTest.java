package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.LogLines;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * How long a command of the inventory intake, of its cases, of the owner's confirmations and of a landlord's evidence waits
 * for a lock that another transaction holds (SV-472), with three seconds for each wait and seven for the whole here: over
 * HTTP, the lock held on another connection. The waits of staff for a landlord's record and for the owner's account keep the
 * 409 of their specs ({@link PaperCompletionConcurrencyPostgresTest}, {@link LandlordConcurrencyPostgresTest},
 * {@link IntakeConcurrencyPostgresTest}); an account that waits for the record has read nothing to read again. Needs Docker.
 */
@TestPropertySource(properties = { "app.command.lock-wait=3s", "app.command.bound=7s" })
@ExtendWith(OutputCaptureExtension.class)
class PropertyCommandLockWaitApiPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Chờ";
	/** What every writer of a lead takes; it lets the key-share locks of new history rows pass. */
	private static final String LEAD = "select id from owner_leads where id = ? for no key update";
	private static final String INTAKE = "select id from inventory_intakes where id = ? for update";
	private static final String REQUEST = "select id from inventory_owner_requests where id = ? for update";
	private static final String PROOF = "select id from inventory_owner_proofs where id = ? for update";
	private static final String CASE = "select id from inventory_duplicate_cases where id = ? for update";
	private static final String RECORD = "select id from landlord_parties where id = ? for no key update";
	private static final String ATTEMPTS = "select pg_advisory_xact_lock(?, hashtext(?))";
	private static final int ATTEMPT_NAMESPACE = 0x4C4C5452;
	/** A command without a limit ends then, so that a red run shows how long it waited. */
	private static final long LET_GO_MILLIS = 12_000;

	/** The commands, each with what the log calls it and its answer when nothing is in the way. */
	private enum Sent {
		SELECTION("space selection", 200),
		SELECTION_BEHIND_THE_INTAKE("space selection", 200),
		REQUEST_TO_CONFIRM("confirmation request", 200),
		CHECK_START("phrase request", 200),
		CHECK_REFUSAL("proof refusal", 200),
		CONFIRMATION("confirmation", 204),
		DECLINED("declined confirmation", 204),
		WITHDRAWAL("withdrawn confirmation", 204),
		WITHDRAWAL_BEHIND_THE_RECORD("withdrawn confirmation", 204),
		PHRASE("phrase entry", 204),
		PHRASE_BEHIND_THE_PROOF("phrase entry", 204),
		WRONG_CODE("wrong code", 400),
		WRONG_PHRASE("wrong phrase", 400),
		TARGET("target choice", 200),
		AVAILABILITY("vacancy record", 200),
		COMPLETION("completion", 200),
		COMPLETION_BEHIND_THE_INTAKE("completion", 200),
		RESTORATION("restoration", 200),
		SUSPENSION("suspension", 200),
		RELEASE("suspension release", 200),
		CASE_DECISION("case decision", 200),
		CASE_DECISION_BEHIND_THE_CASE("case decision", 200),
		CASE_ANSWER("case owner answer", 200),
		CASE_ANSWER_BEHIND_THE_CASE("case owner answer", 200),
		LANDLORD_EVIDENCE("landlord record", 200),
		LANDLORD_ATTEMPT("landlord attempt", 200),
		PAPER_ACCEPTANCE("paper acceptance", 200),
		PAPER_REFUSAL("paper refusal", 200),
		PAPER_CANCELLATION("paper cancellation", 200);

		private final String logged;
		private final int done;

		Sent(String logged, int done) {
			this.logged = logged;
			this.done = done;
		}
	}

	/** Its call, the lock that stands in its way, and values of it that no log line may hold. */
	private record Command(Callable<Result> call, Callable<Hold> hold, List<String> values) {

		private Command behind(Callable<Hold> other) {
			return new Command(call, other, values);
		}
	}

	private final ScheduledExecutorService releases = Executors.newScheduledThreadPool(4);

	@Override
	String phonePrefix() {
		return "0822";
	}

	@AfterAll
	void stopReleases() {
		releases.shutdownNow();
	}

	@ParameterizedTest
	@EnumSource
	void command_lockHeldByAnotherTransaction_isToldSo_storesNothing_andIsDoneLater(Sent sent, CapturedOutput output)
			throws Exception {
		Command command = command(sent);
		String before = storedRows();
		int attempts = accessRows();
		int logged = output.getAll().length();

		try (Hold held = command.hold().call()) {
			ScheduledFuture<?> letGo = releaseAfter(held, LET_GO_MILLIS);
			long start = System.nanoTime();
			Result refused = command.call().call();
			long millis = millisSince(start);
			letGo.cancel(false);

			assertChangeInProgress(refused, millis);
			// The lower bound only shows that the wait was real and not refused at once; the database measures the limit
			// with its own clock, so it stays half a second under it
			assertTrue(millis >= 2_500 && millis < 6_800, "ended after " + millis + " ms");
			assertEquals(before, storedRows());
			// Counted and committed before the command that follows it (property-create paper-owner spec 7.6)
			assertEquals(attempts + (sent == Sent.LANDLORD_EVIDENCE ? 1 : 0), accessRows());
		}

		assertOneWarning(output.getAll().substring(logged), sent.logged, command.values());
		Result again = command.call().call();
		assertEquals(sent.done, again.status(), again.rawBody());
	}

	/** No wait reaches its own limit, so the bound ends the command, the landlord's record included. */
	@Test
	void paperRefusal_rowsHeldInTurn_endsWithinItsBound_andStoresNothing(CapturedOutput output) throws Exception {
		Passed passed = waitingEvidence("Bound");
		String lead = passed.leadId();
		Map<String, Object> body = refusal(checkContextOk(manager, lead), "OTHER");
		String before = storedRows();
		int logged = output.getAll().length();

		try (Hold leadRow = new Hold(LEAD, lead); Hold intakeRow = new Hold(INTAKE, intakeId(lead));
				Hold proofRow = new Hold(PROOF, proofInForce(lead)); Hold recordRow = new Hold(RECORD, partyOf(lead))) {
			long start = System.nanoTime();
			releaseAfter(leadRow, 1_700);
			releaseAfter(intakeRow, 3_400);
			releaseAfter(proofRow, 5_100);
			ScheduledFuture<?> letGo = releaseAfter(recordRow, LET_GO_MILLIS);
			Result refused = refusePaper(manager, lead, body);
			long millis = millisSince(start);
			letGo.cancel(false);

			assertChangeInProgress(refused, millis);
			// Half a second under the earliest end, which is the bound without its rounded last second
			assertTrue(millis >= 5_500 && millis < 8_500, "ended after " + millis + " ms");
			assertEquals(before, storedRows());
		}
		assertTrue(output.getAll().substring(logged).contains("A paper refusal was refused: it did not end in time"),
				"the bound ended it, not the wait for the last row");

		SurveyApiTestSupport.ok(refusePaper(manager, lead, body));
	}

	/** What a manager does about a landlord waits for the lead as everything else does: its caller has nothing to read again. */
	@Test
	void contactCommands_leadLockHeld_503() throws Exception {
		String lead = selectedHouse("Wait Contact").leadId();
		String proof = paperOwners().accepted(intakeId(lead), paperOwners().record(recordPhone()), Instant.now().minusSeconds(3600));
		contactChanged(admin, lead, null, recordPhone());
		Map<String, Object> change = with(contact(proof, NAME, null), "deadEndConfirmed", true);
		Map<String, Object> release = with(phoneRelease(proof), "deadEndConfirmed", true);
		Map<String, Object> restoration = leadPhoneRestoration(proof);
		Map<String, Object> recheck = contactCheck(proof, "NEW_CONTACT");
		Map<String, Object> correction = correction(lead);
		Map<String, Callable<Result>> commands = new LinkedHashMap<>();
		commands.put("change", () -> changeContact(admin, lead, change));
		commands.put("release", () -> releasePhone(admin, lead, release));
		commands.put("lead phone", () -> restoreLeadPhone(manager, lead, restoration));
		commands.put("recheck", () -> checkContact(manager, lead, recheck));
		commands.put("correction", () -> correct(admin, lead, correction));
		String before = storedRows();

		for (Map.Entry<String, Callable<Result>> command : commands.entrySet()) {
			try (Hold held = new Hold(LEAD, lead)) {
				ScheduledFuture<?> letGo = releaseAfter(held, LET_GO_MILLIS);
				long start = System.nanoTime();
				Result refused = command.getValue().call();
				letGo.cancel(false);
				assertEquals(503, refused.status(), command.getKey());
				assertChangeInProgress(refused, millisSince(start));
			}
			assertEquals(before, storedRows(), command.getKey());
		}
	}

	/** The refusal of a completion goes out although its access log row cannot be stored: that transaction waits no longer. */
	@Test
	void completion_staffPhone_logRowHasToWait_theRefusalStillGoesOut(CapturedOutput output) throws Exception {
		Passed passed = house(unique("Log Row"));
		String phone = recordPhone();
		acceptedEvidence(passed, NAME, phone);
		readyToComplete(passed);
		String lead = passed.leadId();
		Long version = versionOf(sale, lead);
		String hash = previewOk(lead).path("previewHash").asString();
		becomesStaffPhone(phone);
		int logged = output.getAll().length();

		try (Hold held = new Hold(ATTEMPTS, ATTEMPT_NAMESPACE, sale.userId())) {
			ScheduledFuture<?> letGo = releaseAfter(held, LET_GO_MILLIS);
			long start = System.nanoTime();
			Result refused = complete(sale, lead, version, hash);
			long millis = millisSince(start);
			letGo.cancel(false);

			assertRefused(400, "LANDLORD_CONTACT_NOT_ACCEPTED", refused);
			assertTrue(millis >= 2_500 && millis < 6_800, "ended after " + millis + " ms");
			assertEquals(0, accessRows(lead, "LANDLORD_PHONE_REFUSED"));
		}
		assertTrue(output.getAll().substring(logged).contains("The access log row LANDLORD_PHONE_REFUSED was not stored"));

		assertRefused(400, "LANDLORD_CONTACT_NOT_ACCEPTED", complete(sale, lead, version, hash));
		assertEquals(1, accessRows(lead, "LANDLORD_PHONE_REFUSED"));
	}

	// ==================== the requests ====================

	private Command command(Sent sent) throws Exception {
		return switch (sent) {
			case SELECTION -> {
				Passed passed = house(unique("Wait Selection"));
				yield ofLead(passed.leadId(), () -> select(sale, passed.leadId(), passed.spaceIds(), null));
			}
			case SELECTION_BEHIND_THE_INTAKE -> {
				Passed passed = selectedHouse("Wait Selection Again");
				Long version = versionOf(sale, passed.leadId());
				yield behindIntake(passed.leadId(), () -> select(sale, passed.leadId(), passed.spaceIds(), version));
			}
			case REQUEST_TO_CONFIRM, CHECK_START, CHECK_REFUSAL, CONFIRMATION, DECLINED, WITHDRAWAL, PHRASE,
					PHRASE_BEHIND_THE_PROOF, WRONG_CODE, WRONG_PHRASE -> ofTheAccount(sent);
			case TARGET, AVAILABILITY, COMPLETION, COMPLETION_BEHIND_THE_INTAKE, RESTORATION, SUSPENSION, RELEASE,
					CASE_DECISION, CASE_DECISION_BEHIND_THE_CASE -> afterTheCheck(sent);
			case WITHDRAWAL_BEHIND_THE_RECORD -> stopOfAResultOnPaper();
			case LANDLORD_EVIDENCE, LANDLORD_ATTEMPT, PAPER_ACCEPTANCE, PAPER_REFUSAL, PAPER_CANCELLATION -> onPaper(sent);
			case CASE_ANSWER, CASE_ANSWER_BEHIND_THE_CASE -> answer(sent);
		};
	}

	/** The commands between the selection and a checked account, on the path of an account. */
	private Command ofTheAccount(Sent sent) throws Exception {
		ports.paperPath(false);
		Passed passed = selectedHouse("Wait Account");
		String lead = passed.leadId();
		TestUser owner = owner();
		if (sent == Sent.REQUEST_TO_CONFIRM) {
			Long version = versionOf(sale, lead);
			return ofLead(lead, () -> requestOwner(sale, lead, address(owner), version));
		}
		Issued issued = issued(lead, address(owner));
		switch (sent) {
			case CONFIRMATION -> {
				return ofLead(lead, () -> confirm(owner, issued.requestId(), issued.code(), passwordOf(owner), STATEMENT));
			}
			case DECLINED -> {
				return ofLead(lead, () -> decline(owner, issued.requestId(), issued.code()));
			}
			case WRONG_CODE -> {
				return ofLead(lead, () -> decline(owner, issued.requestId(), "wrong-code"))
						.behind(() -> new Hold(REQUEST, issued.requestId()));
			}
			default -> confirmed(owner, issued);
		}
		String proof = proofIdOf(lead);
		if (sent == Sent.WITHDRAWAL) {
			return ofLead(lead, () -> withdraw(owner, issued.requestId(), passwordOf(owner)));
		}
		if (sent == Sent.CHECK_START || sent == Sent.CHECK_REFUSAL) {
			Long version = versionOf(manager, lead);
			return ofLead(lead, () -> sent == Sent.CHECK_START
					? startCheck(manager, lead, proof, "Called the number on the lead", version)
					: refuse(manager, lead, proof, "Called the number on the lead", version));
		}
		String phrase = started(manager, lead);
		Command entry = ofLead(lead, () -> enter(owner, issued.requestId(), sent == Sent.WRONG_PHRASE ? "wrong" : phrase));
		return sent == Sent.PHRASE ? entry : entry.behind(() -> new Hold(PROOF, proof));
	}

	/** The commands that ask for a checked account, and those on what it became. */
	private Command afterTheCheck(Sent sent) throws Exception {
		ports.paperPath(false);
		if (sent == Sent.CASE_DECISION || sent == Sent.CASE_DECISION_BEHIND_THE_CASE) {
			return decision(sent);
		}
		Passed passed = house(unique("Wait Checked"));
		String lead = passed.leadId();
		TestUser owner = owner();
		Issued issued = checked(passed, owner);
		if (sent == Sent.TARGET) {
			Map<String, Object> body = with(with(Map.of("mode", "CREATE"), "canonicalSpaceId", null), "expectedVersion",
					versionOf(sale, lead));
			return ofLead(lead, () -> api.put(sale, base(lead) + "/target", body));
		}
		SurveyApiTestSupport.ok(createTarget(lead, null));
		if (sent == Sent.AVAILABILITY) {
			Map<String, Object> body = with(Map.of("items", passed.spaceIds().stream()
					.map(id -> availabilityItem(id, "VACANT", today(), "Owner said so")).toList()), "expectedVersion",
					versionOf(sale, lead));
			return ofLead(lead, () -> api.put(sale, base(lead) + "/availability", body));
		}
		available(lead, passed.spaceIds(), "VACANT");
		if (sent == Sent.COMPLETION || sent == Sent.COMPLETION_BEHIND_THE_INTAKE) {
			Long version = versionOf(sale, lead);
			String hash = previewOk(lead).path("previewHash").asString();
			Callable<Result> completion = () -> complete(sale, lead, version, hash);
			return sent == Sent.COMPLETION ? ofLead(lead, completion) : behindIntake(lead, completion);
		}
		completed(lead);
		if (sent == Sent.SUSPENSION) {
			Long version = versionOf(manager, lead);
			return ofLead(lead, () -> suspend(manager, lead, null, "Somebody else says it is theirs", version));
		}
		if (sent == Sent.RELEASE) {
			SurveyApiTestSupport.ok(suspend(manager, lead, null, "Somebody else says it is theirs", versionOf(manager, lead)));
			String suspension = jdbc.queryForObject("select id from inventory_suspensions where lead_id = ?", String.class, lead);
			Long version = versionOf(manager, lead);
			return ofLead(lead, () -> release(manager, lead, suspension, "They were wrong", version));
		}
		assertEquals(204, withdraw(owner, issued.requestId(), passwordOf(owner)).status());
		Issued again = issued(lead, address(owner));
		confirmed(owner, again);
		assertEquals(204, enter(owner, again.requestId(), started(admin, lead)).status());
		Map<String, Object> body = with(Map.of(), "expectedVersion", versionOf(sale, lead));
		return ofLead(lead, () -> api.post(sale, base(lead) + "/restoration", body));
	}

	/** Two leads for one address, which a manager has to tell apart. */
	private Command decision(Sent sent) throws Exception {
		String address = unique("Wait Case");
		Passed first = house(address);
		Passed second = house(address);
		for (Passed passed : List.of(first, second)) {
			checked(passed, owner());
			SurveyApiTestSupport.ok(createTarget(passed.leadId(), null));
		}
		Map<String, Object> row = jdbc.queryForMap("select id, version from inventory_duplicate_cases where intake_id in (?, ?)",
				intakeId(first.leadId()), intakeId(second.leadId()));
		String id = (String) row.get("id");
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("outcome", "DIFFERENT_ASSET");
		body.put("basis", "Checked both files");
		body.put("expectedVersion", row.get("version"));
		// The lead that is locked second
		String later = first.leadId().compareTo(second.leadId()) > 0 ? first.leadId() : second.leadId();
		Command decision = ofLead(later, () -> api.post(manager, CASES + "/" + id + "/decision", body));
		return sent == Sent.CASE_DECISION ? decision : decision.behind(() -> new Hold(CASE, id));
	}

	/** Two leads that are one home, and nobody said yet whether their two landlords are one person. */
	private Command answer(Sent sent) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String waiting = selectedHouse("Wait Answer").leadId();
		String winner = selectedHouse("Wait Answer Winner").leadId();
		for (String lead : List.of(waiting, winner)) {
			paper.accepted(intakeId(lead), paper.record(recordPhone()), Instant.now().minusSeconds(3600));
		}
		String id = paper.pairDecided(intakeId(waiting), intakeId(winner));
		Map<String, Object> body = Map.of("proofId", proofInForce(waiting), "otherProofId", proofInForce(winner), "answer",
				"OTHER_PERSON", "basis", "Compared both files", "expectedVersion",
				jdbc.queryForObject("select version from inventory_duplicate_cases where id = ?", Long.class, id));
		Command answer = ofLead(waiting.compareTo(winner) > 0 ? waiting : winner,
				() -> api.post(manager, CASES + "/" + id + "/owner-answers", body));
		return sent == Sent.CASE_ANSWER ? answer : answer.behind(() -> new Hold(CASE, id));
	}

	private Command onPaper(Sent sent) throws Exception {
		if (sent == Sent.LANDLORD_EVIDENCE || sent == Sent.LANDLORD_ATTEMPT) {
			Passed passed = selectedHouse("Wait Evidence");
			String phone = recordPhone();
			Map<String, Object> body = evidence(NAME, phone, versionOf(sale, passed.leadId()));
			Command recording = new Command(() -> record(sale, passed.leadId(), body), () -> new Hold(LEAD, passed.leadId()),
					List.of(passed.leadId(), NAME, phone));
			return sent == Sent.LANDLORD_EVIDENCE ? recording
					: recording.behind(() -> new Hold(ATTEMPTS, ATTEMPT_NAMESPACE, sale.userId()));
		}
		String lead = waitingEvidence("Wait Check").leadId();
		if (sent == Sent.PAPER_CANCELLATION) {
			accepted(manager, lead);
			Map<String, Object> body = cancellation(checkContextOk(manager, lead));
			return ofLead(lead, () -> cancelPaper(manager, lead, body));
		}
		JsonNode context = checkContextOk(manager, lead);
		Map<String, Object> body = sent == Sent.PAPER_ACCEPTANCE ? meeting(context) : refusal(context, "OTHER");
		// The evidence, which both lock after the lead and the intake
		return ofLead(lead, () -> sent == Sent.PAPER_ACCEPTANCE ? accept(manager, lead, body) : refusePaper(manager, lead, body))
				.behind(() -> new Hold(PROOF, proofInForce(lead)));
	}

	/** The account confirmed before the lead went to paper; its word stops the result, whose landlord somebody else holds. */
	private Command stopOfAResultOnPaper() throws Exception {
		Passed passed = house(unique("Wait Account Result"));
		TestUser account = owner();
		Issued issued = onAccountPath(() -> proved(passed, account));
		String phone = recordPhone();
		recorded(passed.leadId(), NAME, phone);
		accepted(manager, passed.leadId());
		readyToComplete(passed);
		completed(passed.leadId());
		String record = partyOf(passed.leadId());
		return new Command(() -> withdraw(account, issued.requestId(), passwordOf(account)), () -> new Hold(RECORD, record),
				List.of(passed.leadId(), record, NAME, phone));
	}

	private Passed waitingEvidence(String text) throws Exception {
		Passed passed = selectedHouse(text);
		recorded(passed.leadId(), NAME, recordPhone());
		return passed;
	}

	private Command ofLead(String lead, Callable<Result> call) {
		return new Command(call, () -> new Hold(LEAD, lead), List.of(lead));
	}

	private Command behindIntake(String lead, Callable<Result> call) {
		return ofLead(lead, call).behind(() -> new Hold(INTAKE, intakeId(lead)));
	}

	// ==================== time ====================

	private ScheduledFuture<?> releaseAfter(Hold held, long millis) {
		return releases.schedule(() -> {
			held.close();
			return null;
		}, millis, TimeUnit.MILLISECONDS);
	}

	private static long millisSince(long start) {
		return Duration.ofNanos(System.nanoTime() - start).toMillis();
	}

	// ==================== what is stored ====================

	/** Every row of the intakes, of the landlords, of the homes and of the leads; the access log is counted by itself. */
	private String storedRows() {
		StringBuilder all = new StringBuilder();
		for (String table : jdbc.queryForList("select table_name from information_schema.tables where table_schema ="
				+ " current_schema() and table_name <> 'inventory_access_logs' and (table_name like 'inventory\\_%'"
				+ " or table_name like 'landlord\\_%' or table_name like 'owner\\_lead%'"
				+ " or table_name in ('properties', 'units', 'property_ownerships')) order by table_name", String.class)) {
			all.append(table).append('=').append(jdbc.queryForObject("select md5(coalesce(string_agg(r::text, '' order by"
					+ " r::text), '')) from " + table + " r", String.class)).append('\n');
		}
		return all.toString();
	}

	private int accessRows() {
		return count("select count(*) from inventory_access_logs");
	}

	private static void assertChangeInProgress(Result refused, long millis) {
		assertEquals(503, refused.status(), "after " + millis + " ms: " + refused.rawBody());
		assertEquals("CHANGE_IN_PROGRESS", refused.body().path("code").asString());
		assertEquals("2", refused.header("Retry-After"));
		assertEquals("Somebody is changing this right now. Nothing was stored. Try again.",
				refused.body().path("message").asString());
	}

	/** One line for operations, which tells this 503 from a fault; no value of the request. */
	private static void assertOneWarning(String output, String logged, List<String> values) {
		assertFalse(output.contains("Caused by:"), "no stack trace");
		List<String> lines = LogLines.warningsAndErrors(output);
		assertEquals(1, lines.stream().filter(line -> line.contains("A " + logged + " was refused: a row it needs was held"
				+ " for too long")).count(), lines.toString());
		for (String line : lines) {
			assertTrue(values.stream().noneMatch(line::contains), line);
		}
	}
}
