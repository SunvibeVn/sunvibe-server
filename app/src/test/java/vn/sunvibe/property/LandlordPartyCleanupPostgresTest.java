package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ContextAnnotationAutowireCandidateResolver;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.service.intake.LandlordPartyCleanupService;
import vn.sunvibe.property.core.application.usecase.intake.LandlordPartyCleanupUseCase;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.PostgresLockWaitAdapter;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What the daily clean-up of the landlords ends, frees and erases (property-create paper-owner spec 4.2, 6.3; BR-23), and what it
 * leaves alone. It looks at the whole database, so each test starts once nothing of an earlier one is due, and may then count.
 * Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class LandlordPartyCleanupPostgresTest extends LandlordApiTestBase {

	private static final String NAME = "Nguyễn Thị Dọn Dẹp";
	private static final Path STATUS_SCRIPT = Path.of("..", "scripts", "ops", "landlord-path-status.sql");
	private static final String LIMITS = "app.property.intake.landlord-cleanup.";
	/** Around the 30 days, by more than a slow test takes. */
	private static final Duration DUE = Duration.ofDays(30).plusSeconds(1);
	private static final Duration NOT_YET = Duration.ofDays(30).minusMinutes(5);
	private static final Duration LONG_AGO = Duration.ofDays(90);

	@Autowired
	private LandlordPartyCleanupUseCase cleanUp;

	@Autowired
	private OwnerProofDomainRepository proofs;

	@Autowired
	private ConfigurableApplicationContext context;

	@Autowired
	private PostgresTestDatabase database;

	@Override
	String phonePrefix() {
		return "0376";
	}

	@BeforeEach
	void nothingIsDue() {
		LandlordPartyCleanupUseCase.Result before = cleanUp.run();
		assertEquals(0, before.failed() + before.skipped(), before.toString());
	}

	// ==================== helpers ====================

	private static LandlordPartyCleanupUseCase.Result changed(int voided, int discarded, int forgotten, int typedCleared) {
		return new LandlordPartyCleanupUseCase.Result(voided, discarded, forgotten, typedCleared, 0, 0, false);
	}

	private static final LandlordPartyCleanupUseCase.Result NOTHING = changed(0, 0, 0, 0);

	/** The clean-up of this context with other settings, and with these beans in the place of those of the same name. */
	private LandlordPartyCleanupUseCase with(Map<String, Object> settings, Map<String, Object> beans) {
		MutablePropertySources sources = new MutablePropertySources();
		sources.addFirst(new MapPropertySource("test", settings));
		PropertySourcesPropertyResolver resolver = new PropertySourcesPropertyResolver(sources);
		DefaultListableBeanFactory factory = new DefaultListableBeanFactory(context.getBeanFactory());
		factory.setConversionService(ApplicationConversionService.getSharedInstance());
		factory.setAutowireCandidateResolver(new ContextAnnotationAutowireCandidateResolver());
		factory.addEmbeddedValueResolver(resolver::resolveRequiredPlaceholders);
		beans.forEach(factory::registerSingleton);
		return (LandlordPartyCleanupUseCase) factory.createBean(LandlordPartyCleanupService.class,
				AutowireCapableBeanFactory.AUTOWIRE_CONSTRUCTOR, false);
	}

	private LandlordPartyCleanupUseCase atMost(int changedRows) {
		return with(Map.of(LIMITS + "max-changed", changedRows), Map.of());
	}

	/** A lead whose landlord was recorded by the Sale and waits for a check. */
	private Passed waitingLead(String text) throws Exception {
		Passed passed = selectedHouse(text);
		recorded(passed.leadId(), NAME, recordPhone());
		return passed;
	}

	private static Timestamp ago(Duration time) {
		return Timestamp.from(Instant.now().minus(time));
	}

	/** This time of the evidence lies so far back, and it was recorded long before. */
	private void ended(String proofId, String column, Duration time) {
		assertEquals(1, jdbc.update("update inventory_owner_proofs set recorded_at = ?, " + column + " = ? where id = ?", ago(LONG_AGO),
				ago(time), proofId));
	}

	private void discarded(String record, Duration time) {
		assertEquals(1, jdbc.update("update landlord_parties set checked_at = null, discarded_at = ? where id = ?", ago(time), record));
	}

	/** A record that nobody uses any more, as an answer about two owners can leave one. */
	private String unused() {
		String record = paperOwners().record(recordPhone());
		jdbc.update("update landlord_parties set checked_at = null where id = ?", record);
		return record;
	}

	private void assertTyped(boolean there, String proofId) {
		Map<String, Object> row = proofRow(proofId);
		assertEquals(there, row.get("name_on_document") != null, proofId);
		assertEquals(there, row.get("typed_phone") != null, proofId);
		assertEquals(there, row.get("typed_cleared_at") == null, proofId);
	}

	/** Nobody did it, and no lead was the reason. */
	private void assertByTheJob(String type, String record) {
		Map<String, Object> entry = lastHistory(record);
		assertEquals(type, entry.get("type"));
		assertNull(entry.get("actor_user_id"));
		assertNull(entry.get("lead_id"));
	}

	/** While the body runs, a write of this row fails. */
	private void whileWriteFails(String table, String id, Callable<?> body) throws Exception {
		jdbc.execute("create function fail_landlord_cleanup() returns trigger language plpgsql as"
				+ " $$ begin raise exception 'Test double: the write of % failed.', new.id; end $$");
		jdbc.execute("create trigger fail_landlord_cleanup before update on " + table + " for each row when (new.id = '" + id
				+ "') execute function fail_landlord_cleanup()");
		try {
			body.call();
		} finally {
			jdbc.execute("drop trigger fail_landlord_cleanup on " + table);
			jdbc.execute("drop function fail_landlord_cleanup()");
		}
	}

	private Hold leadHeld(String leadId) throws Exception {
		return new Hold("select id from owner_leads where id = ? for no key update", leadId);
	}

	/** Whoever writes the table waits until this is closed, with the row locks they have by then; reads go on. */
	private Hold noNewRowIn(String table) throws Exception {
		return new Hold(() -> jdbc.execute("lock table " + table + " in share mode"));
	}

	private <T> T inTime(Future<T> work) throws Exception {
		return work.get(60, TimeUnit.SECONDS);
	}

	// ==================== pass 1: evidence that waits on a lost source ====================

	@Test
	void voids_waitingEvidenceOfADeadSource() throws Exception {
		Map<String, Passed> leads = new LinkedHashMap<>();
		for (String why : List.of("Closed", "Resurveyed", "Another Cycle", "Stopped Too")) {
			leads.put(why, waitingLead("Cleanup " + why));
		}
		Map<String, Map<String, Object>> evidence = new LinkedHashMap<>();
		Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
		leads.forEach((why, passed) -> evidence.put(why, evidenceInForce(passed.leadId())));
		leads.forEach((why, passed) -> rows.put(why, intakeRow(passed.leadId())));
		closed(leads.get("Closed").leadId());
		newSurvey(leads.get("Resurveyed"), "Cleanup Resurveyed Again");
		jdbc.update("update owner_leads set intent_cycle = intent_cycle + 1 where id = ?", leads.get("Another Cycle").leadId());
		closed(leads.get("Stopped Too").leadId());
		paperOwners().stopAll((String) evidence.get("Stopped Too").get("party_id"), leads.get("Stopped Too").leadId(),
				Instant.now().minus(NOT_YET));

		assertEquals(changed(4, 4, 0, 0), cleanUp.run());

		evidence.forEach((why, before) -> {
			String proofId = (String) before.get("id");
			Map<String, Object> after = proofRow(proofId);
			assertNotNull(after.get("voided_at"), why);
			Map<String, Object> expected = new LinkedHashMap<>(before);
			expected.put("voided_at", after.get("voided_at"));
			assertEquals(expected, after, why);
			assertEquals(rows.get(why), jdbc.queryForMap("select * from inventory_intakes where id = ?", before.get("intake_id")), why);
			Map<String, Object> record = party(before.get("party_id"));
			assertNotNull(record.get("discarded_at"), why);
			assertEquals(NAME, record.get("full_name"), why);
			assertByTheJob("DISCARDED", (String) before.get("party_id"));
		});
	}

	@Test
	void voids_onCompletedRow_versionMoves() throws Exception {
		Passed passed = house(unique("Cleanup Result"));
		String phone = recordPhone();
		completedOnPaper(passed, NAME, phone);
		homeWithdrawn(sale, passed.leadId());
		recorded(passed.leadId(), NAME, phone);
		String waiting = proofInForce(passed.leadId());
		String record = partyOf(passed.leadId());
		closed(passed.leadId());
		Map<String, Object> before = intakeRow(passed.leadId());

		// An account that withdraws holds the lead side by side with the job, and what it writes on the row stays
		Future<LandlordPartyCleanupUseCase.Result> job;
		try (Hold account = new Hold(() -> jdbc.update("update inventory_intakes set version = version + 1 where id = ?",
				before.get("id")))) {
			job = executor.submit(cleanUp::run);
			awaitWaiters(1);
		}
		assertEquals(changed(1, 0, 0, 0), inTime(job));

		assertNotNull(proofRow(waiting).get("voided_at"));
		Map<String, Object> after = intakeRow(passed.leadId());
		assertEquals("COMPLETED", after.get("status"));
		assertEquals(((Number) before.get("version")).longValue() + 2, ((Number) after.get("version")).longValue());
		assertEquals(before.get("proof_id"), after.get("proof_id"));
		assertNull(party(record).get("discarded_at"));
	}

	@Test
	void keeps_acceptedEvidence() throws Exception {
		Passed passed = waitingLead("Cleanup Accepted");
		accepted(manager, passed.leadId());
		closed(passed.leadId());
		List<Object> before = storedOf(passed.leadId());

		assertEquals(NOTHING, cleanUp.run());

		assertEquals(before, storedOf(passed.leadId()));

		// Beside evidence that is over: the lead has its turn, and what was accepted for its result stays
		Passed withResult = house(unique("Cleanup Accepted Result"));
		completedOnPaper(withResult, NAME, recordPhone());
		String lead = withResult.leadId();
		String accepted = proofInForce(lead);
		Map<String, Object> result = intakeRow(lead);
		Passed later = newSurvey(withResult, "Cleanup Accepted Later");
		selected(lead, later.spaceIds());
		String waiting = paperOwners().waiting(intakeId(lead), partyOfProof(accepted));
		closed(lead);
		Map<String, Object> kept = proofRow(accepted);

		assertEquals(changed(1, 0, 0, 0), cleanUp.run());

		assertNotNull(proofRow(waiting).get("voided_at"));
		assertEquals(kept, proofRow(accepted));
		assertEquals(result, jdbc.queryForMap("select * from inventory_intakes where id = ?", result.get("id")));
	}

	private String partyOfProof(String proofId) {
		return (String) proofRow(proofId).get("party_id");
	}

	@Test
	void job_leavesAccountRowsAlone() throws Exception {
		Passed passed = house(unique("Cleanup Account"));
		onAccountPath(() -> proved(passed, owner()));
		closed(passed.leadId());
		String ofLead = "select * from %s where lead_id = '" + passed.leadId() + "' order by id";
		List<Object> before = List.of(jdbc.queryForList(ofLead.formatted("inventory_owner_proofs")),
				jdbc.queryForList(ofLead.formatted("inventory_intakes")));

		assertEquals(NOTHING, cleanUp.run());

		assertEquals(before, List.of(jdbc.queryForList(ofLead.formatted("inventory_owner_proofs")),
				jdbc.queryForList(ofLead.formatted("inventory_intakes"))));
	}

	/** What a landlord answered is kept as long as the basis of a check, also about evidence whose name and phone go. */
	@Test
	void job_leavesAnswersAlone() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String record = paper.record(recordPhone());
		String proof = paper.waiting(intakeId(selectedHouse("Cleanup Answers").leadId()), record);
		paper.oldConfirmations(proof, "AGREED", Instant.now().minus(LONG_AGO));
		paper.oldConfirmations(proof, "IN_DOUBT", Instant.now().minus(LONG_AGO));
		ended(proof, "voided_at", DUE);
		String answers = "select * from inventory_old_confirmation_answers where proof_id = '" + proof + "' order by id";
		List<Map<String, Object>> before = jdbc.queryForList(answers);
		assertEquals(2, before.size());

		cleanUp.run();

		assertTyped(false, proof);
		assertEquals(before, jdbc.queryForList(answers));
	}

	// ==================== pass 1: evidence that a stop killed ====================

	@Test
	void keeps_evidenceKilledByAStop() throws Exception {
		Passed lately = waitingLead("Cleanup Stopped Lately");
		Passed before = waitingLead("Cleanup Stopped Before");
		paperOwners().stopAll(partyOf(lately.leadId()), lately.leadId(), Instant.now().minus(NOT_YET));
		paperOwners().stopAll(partyOf(before.leadId()), before.leadId(), Instant.now().minus(DUE));
		String kept = proofInForce(lately.leadId());
		String cleared = proofInForce(before.leadId());

		assertEquals(changed(0, 0, 0, 1), cleanUp.run());

		assertTyped(true, kept);
		assertTyped(false, cleared);
		for (Passed passed : List.of(lately, before)) {
			assertNull(evidenceInForce(passed.leadId()).get("voided_at"));
			assertNull(party(partyOf(passed.leadId())).get("discarded_at"));
			assertPaperState("CHECK_REQUIRED", passed.leadId());
		}
		paperRefused(manager, before.leadId(), "OTHER");
		assertNotNull(proofRow(cleared).get("voided_at"));
	}

	/** Each piece of evidence ended with the stop that came next after it, whatever stops came later. */
	@Test
	void clears_killedEvidence_byTheCounter() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String record = paper.record(recordPhone());
		String lead = selectedHouse("Cleanup First Stop").leadId();
		String beforeTheFirst = paper.waiting(intakeId(lead), record);
		paper.stopAll(record, lead, Instant.now().minus(DUE));
		String between = paper.waiting(intakeId(selectedHouse("Cleanup Second Stop").leadId()), record);
		paper.stopAll(record, lead, Instant.now().minus(NOT_YET));
		String withoutItsEntry = paper.waiting(intakeId(selectedHouse("Cleanup Third Stop").leadId()), record);
		paper.stopAll(record);

		assertEquals(changed(0, 0, 0, 1), cleanUp.run());
		assertTyped(false, beforeTheFirst);
		assertTyped(true, between);
		assertTyped(true, withoutItsEntry);

		jdbc.update("update landlord_party_history set occurred_at = ? where party_id = ? and type = 'STOPPED'", ago(DUE), record);
		assertEquals(changed(0, 0, 0, 1), cleanUp.run());
		assertTyped(false, between);
		assertTyped(true, withoutItsEntry);
	}

	/** It was typed before the landlord stopped everything and stored after that, so it carries the counter of the stop. */
	@Test
	void keeps_evidenceThatWaitedBehindTheStop() throws Exception {
		String phone = recordPhone();
		String record = paperOwners().record(phone);
		Passed passed = selectedHouse("Cleanup Behind The Stop");
		Instant stop = Instant.now().minus(Duration.ofDays(31));
		paperOwners().stopAll(record, passed.leadId(), stop);
		recorded(passed.leadId(), NAME, phone);
		String proofId = proofInForce(passed.leadId());
		assertEquals(record, partyOf(passed.leadId()));
		jdbc.update("update inventory_owner_proofs set recorded_at = ? where id = ?", Timestamp.from(stop.minusSeconds(60)), proofId);

		assertEquals(NOTHING, cleanUp.run());

		assertTyped(true, proofId);
		acceptedRightNow(manager, passed.leadId());
		assertEquals("DONE", proofRow(proofId).get("owner_check"));
	}

	private record Answers(LandlordPartyCleanupUseCase.Result job, Result command) {
	}

	/** The job and the command wait behind the held row in this order; then it lets go. */
	private Answers inOrder(Hold held, boolean jobFirst, Callable<Result> command) throws Exception {
		return ports.withRecordWaitOfTheCommand(() -> {
			Future<LandlordPartyCleanupUseCase.Result> job;
			Future<Result> sent;
			try (held) {
				if (jobFirst) {
					job = executor.submit(cleanUp::run);
					awaitWaiters(1);
					sent = executor.submit(command);
				} else {
					sent = executor.submit(command);
					awaitWaiters(1);
					job = executor.submit(cleanUp::run);
				}
				awaitWaiters(2);
			}
			return new Answers(inTime(job), inTime(sent));
		});
	}

	@Test
	void clear_vsRecordAgain_bothOrders() throws Exception {
		for (boolean jobFirst : List.of(true, false)) {
			Passed passed = waitingLead("Cleanup Race Record " + jobFirst);
			String lead = passed.leadId();
			String old = proofInForce(lead);
			jdbc.update("update inventory_owner_proofs set recorded_at = ? where id = ?", ago(LONG_AGO), old);
			paperOwners().stopAll(partyOf(lead), lead, Instant.now().minus(DUE));
			Map<String, Object> body = evidence(NAME, recordPhone(), versionOf(sale, lead));

			Answers answers = inOrder(leadHeld(lead), jobFirst, () -> record(sale, lead, body));

			SurveyApiTestSupport.ok(answers.command());
			assertEquals(0, answers.job().failed() + answers.job().skipped(), answers.job().toString());
			assertNotNull(proofRow(old).get("voided_at"));
			assertNotEquals(old, proofInForce(lead));
			assertTyped(true, proofInForce(lead));
			cleanUp.run();
			assertTyped(false, old);
			assertTyped(true, proofInForce(lead));
		}
	}

	// ==================== pass 2: records that nobody uses ====================

	@Test
	void discards_unusedRecords_eachRoad() throws Exception {
		String afterAnAnswer = unused();
		jdbc.update("update inventory_owner_proofs set voided_at = ? where id = ?", ago(Duration.ofHours(1)),
				paperOwners().waiting(intakeId(selectedHouse("Cleanup Answer").leadId()), afterAnAnswer));
		assertEquals(changed(0, 1, 0, 0), cleanUp.run());
		assertByTheJob("DISCARDED", afterAnAnswer);

		// The command leaves the record to the evidence of the other lead, whose source is lost later
		for (String road : List.of("Cancellation", "Withdrawal")) {
			String phone = recordPhone();
			Passed first = selectedHouse("Cleanup First " + road);
			Passed other = selectedHouse("Cleanup Other " + road);
			recorded(first.leadId(), NAME, phone);
			recorded(other.leadId(), NAME, phone);
			String record = partyOf(first.leadId());
			assertEquals(record, partyOf(other.leadId()));
			if ("Cancellation".equals(road)) {
				accepted(manager, first.leadId());
				paperCancelled(admin, first.leadId());
			} else {
				homeWithdrawn(sale, first.leadId());
			}
			assertNull(party(record).get("discarded_at"), road);
			assertEquals(NOTHING, cleanUp.run(), road);
			closed(other.leadId());

			assertEquals(changed(1, 1, 0, 0), cleanUp.run(), road);

			assertNotNull(party(record).get("discarded_at"), road);
			assertEquals(List.of(), recordsWith(phone), road);
			Passed next = selectedHouse("Cleanup Next " + road);
			recorded(next.leadId(), "Trần Văn Khác", phone);
			assertNotEquals(record, partyOf(next.leadId()), road);
		}
	}

	@Test
	void keeps_usedRecords() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String verified = paper.record(recordPhone());
		String recheck = unused();
		paper.recheck(recheck, Instant.now());
		String withdrawn = unused();
		paper.withdraw(paper.accepted(intakeId(selectedHouse("Cleanup Used").leadId()), withdrawn, Instant.now().minusSeconds(3600)),
				Instant.now());
		String waiting = partyOf(waitingLead("Cleanup Still Waits").leadId());

		assertEquals(NOTHING, cleanUp.run());

		for (String record : List.of(verified, recheck, withdrawn, waiting)) {
			assertNull(party(record).get("discarded_at"));
			assertFalse(historyOf(record).contains("DISCARDED"));
		}
	}

	// ==================== pass 3: forgetting ====================

	@Test
	void forgets_after30Days_notBefore() {
		String due = paperOwners().record(recordPhone());
		String notYet = paperOwners().record(recordPhone());
		String withoutPhone = paperOwners().record(recordPhone());
		discarded(due, DUE);
		discarded(notYet, NOT_YET);
		discarded(withoutPhone, DUE);
		jdbc.update("update landlord_parties set phone = null where id = ?", withoutPhone);
		Map<String, Object> before = party(due);
		Map<String, Object> kept = party(notYet);

		assertEquals(changed(0, 0, 2, 0), cleanUp.run());

		Map<String, Object> after = party(due);
		Map<String, Object> expected = new LinkedHashMap<>(before);
		// Who typed the name and the phone is no data of the landlord, and a check of another lead can ask for it
		for (String value : List.of("full_name", "phone", "pending_name", "pending_phone", "pending_name_by_user_id",
				"pending_phone_by_user_id")) {
			expected.put(value, null);
		}
		expected.put("version", ((Number) before.get("version")).longValue() + 1);
		expected.put("forgotten_at", after.get("forgotten_at"));
		expected.put("updated_at", after.get("forgotten_at"));
		assertEquals(expected, after);
		assertNotNull(after.get("forgotten_at"));
		assertByTheJob("FORGOTTEN", due);
		assertNull(party(withoutPhone).get("full_name"));
		assertEquals(kept, party(notYet));
	}

	@Test
	void clears_typedNameAndPhone_earliestEnd() throws Exception {
		PaperOwnerFixture paper = paperOwners();
		String record = paper.record(recordPhone());
		String stopped = paper.record(recordPhone());
		String lead = selectedHouse("Cleanup Ends").leadId();
		String intake = intakeId(lead);
		List<String> due = new ArrayList<>();
		List<String> notYet = new ArrayList<>();
		for (Duration time : List.of(DUE, NOT_YET)) {
			List<String> group = time.equals(DUE) ? due : notYet;
			String refused = paper.waiting(intake, record);
			paper.refuse(refused, "OTHER", "NOT_ASKED", manager.userId());
			ended(refused, "voided_at", time);
			group.add(refused);
			for (String end : List.of("withdrawn_at", "voided_at")) {
				String proof = paper.waiting(intake, record);
				ended(proof, end, time);
				group.add(proof);
			}
			String withdrawnFirst = paper.waiting(intake, record);
			ended(withdrawnFirst, "voided_at", Duration.ofMinutes(1));
			ended(withdrawnFirst, "withdrawn_at", time);
			group.add(withdrawnFirst);
			String killedFirst = paper.waiting(intake, stopped);
			paper.stopAll(stopped, lead, Instant.now().minus(time));
			ended(killedFirst, "voided_at", Duration.ofMinutes(1));
			group.add(killedFirst);
		}
		Map<String, Object> before = proofRow(due.getFirst());

		assertEquals(changed(0, 0, 0, due.size()), cleanUp.run());

		due.forEach(proof -> assertTyped(false, proof));
		notYet.forEach(proof -> assertTyped(true, proof));
		Map<String, Object> after = proofRow(due.getFirst());
		Map<String, Object> expected = new LinkedHashMap<>(before);
		expected.put("name_on_document", null);
		expected.put("typed_phone", null);
		expected.put("typed_cleared_at", after.get("typed_cleared_at"));
		assertEquals(expected, after);
	}

	/** Without the constraint that would refuse half a pair. */
	@Test
	void clears_bothOrNone() throws Exception {
		Passed killed = waitingLead("Cleanup Pair Killed");
		paperOwners().stopAll(partyOf(killed.leadId()), killed.leadId(), Instant.now().minus(DUE));
		String voided = paperOwners().waiting(intakeId(selectedHouse("Cleanup Pair Voided").leadId()),
				paperOwners().record(recordPhone()));
		ended(voided, "voided_at", DUE);
		String constraint = "chk_inventory_owner_proofs_typed_pair";
		String definition = jdbc.queryForObject("select pg_get_constraintdef(oid) from pg_constraint where conname = ?", String.class,
				constraint);
		jdbc.execute("alter table inventory_owner_proofs drop constraint " + constraint);
		try {
			assertEquals(changed(0, 0, 0, 2), cleanUp.run());
			assertEquals(0, count("select count(*) from inventory_owner_proofs where num_nonnulls(name_on_document, typed_phone) = 1"));
			assertTyped(false, proofInForce(killed.leadId()));
			assertTyped(false, voided);
		} finally {
			jdbc.execute("alter table inventory_owner_proofs add constraint " + constraint + " " + definition);
		}
	}

	// ==================== the run as a whole ====================

	/** One row for each pass: evidence on a closed lead with its record, a record nobody uses, one to forget, and evidence to clear. */
	private void oneOfEach(String text) throws Exception {
		closed(waitingLead("Cleanup Dead " + text).leadId());
		unused();
		discarded(paperOwners().record(recordPhone()), DUE);
		ended(paperOwners().waiting(intakeId(selectedHouse("Cleanup Ended " + text).leadId()), paperOwners().record(recordPhone())),
				"voided_at", DUE);
	}

	private List<Object> everything() {
		return List.of(jdbc.queryForList("select * from landlord_parties order by id"),
				jdbc.queryForList("select * from landlord_party_history order by id"),
				jdbc.queryForList("select * from inventory_owner_proofs order by id"),
				jdbc.queryForList("select * from inventory_intakes order by id"));
	}

	@Test
	void runsTwice_secondChangesNothing() throws Exception {
		oneOfEach("Twice");

		assertEquals(changed(1, 2, 1, 1), cleanUp.run());

		List<Object> after = everything();
		assertEquals(NOTHING, cleanUp.run());
		assertEquals(after, everything());
	}

	@Test
	void runsAtOnce_eachRowOnce() throws Exception {
		for (int i = 0; i < 3; i++) {
			oneOfEach("At Once " + i);
		}
		int discarded = count("select count(*) from landlord_party_history where type = 'DISCARDED'");
		int forgotten = count("select count(*) from landlord_party_history where type = 'FORGOTTEN'");
		LandlordPartyCleanupUseCase.Result one;
		LandlordPartyCleanupUseCase.Result two;
		Future<LandlordPartyCleanupUseCase.Result> first;
		Future<LandlordPartyCleanupUseCase.Result> second;
		// Both runs have looked by the time either may write, so each finds every row of the first pass
		try (Hold held = noNewRowIn("inventory_owner_proofs")) {
			first = executor.submit(cleanUp::run);
			second = executor.submit(cleanUp::run);
			awaitWaiters(2);
		}
		one = inTime(first);
		two = inTime(second);

		String both = one + " " + two;
		assertEquals(3, one.voided() + two.voided(), both);
		assertEquals(6, one.discarded() + two.discarded(), both);
		assertEquals(3, one.forgotten() + two.forgotten(), both);
		assertEquals(3, one.typedCleared() + two.typedCleared(), both);
		assertEquals(0, one.failed() + two.failed(), both);
		assertEquals(discarded + 6, count("select count(*) from landlord_party_history where type = 'DISCARDED'"));
		assertEquals(forgotten + 3, count("select count(*) from landlord_party_history where type = 'FORGOTTEN'"));
	}

	/** Pass 1 and an acceptance queue for the lead; pass 2 leaves a record that a recording holds, or has taken since the look. */
	@Test
	void job_vsRecordOrAccept_bothOrders(CapturedOutput output) throws Exception {
		for (boolean jobFirst : List.of(true, false)) {
			String lead = waitingLead("Cleanup Race Accept " + jobFirst).leadId();
			String proof = proofInForce(lead);
			paperOwners().stopAll(partyOf(lead), lead, Instant.now().minus(DUE));
			Map<String, Object> body = meeting(checkContextOk(manager, lead));

			Answers answers = inOrder(leadHeld(lead), jobFirst, () -> accept(manager, lead, body));

			assertEquals(409, answers.command().status(), answers.command().rawBody());
			assertEquals(changed(0, 0, 0, 1), answers.job());
			assertEquals("REQUIRED", proofRow(proof).get("owner_check"));
			assertTyped(false, proof);
		}

		String held = unused();
		String toForget = paperOwners().record(recordPhone());
		discarded(toForget, DUE);
		String over = paperOwners().waiting(intakeId(selectedHouse("Cleanup Race Held").leadId()), paperOwners().record(recordPhone()));
		ended(over, "voided_at", DUE);
		try (Hold records = new Hold("select id from landlord_parties where id in (?, ?) for no key update", held, toForget);
				Hold evidence = new Hold("select id from inventory_owner_proofs where id = ? for no key update", over)) {
			assertEquals(new LandlordPartyCleanupUseCase.Result(0, 0, 0, 0, 3, 0, false), cleanUp.run());
		}
		assertFalse(output.getAll().contains("clean-up of a landlord's data was refused"), "it waited for a row that was held");
		assertEquals(changed(0, 1, 1, 1), cleanUp.run());

		// The job has seen both records and waits in the first; a recording takes the second one meanwhile. It goes by their ids,
		// and two of one millisecond are in any order
		List<String> inTurn = Stream.of(unused(), unused()).sorted().toList();
		String first = inTurn.getFirst();
		String second = inTurn.getLast();
		String lead = selectedHouse("Cleanup Race Record Taken").leadId();
		Future<LandlordPartyCleanupUseCase.Result> job;
		try (Hold history = noNewRowIn("landlord_party_history")) {
			job = executor.submit(cleanUp::run);
			awaitWaiters(1);
			recorded(lead, NAME, (String) party(second).get("phone"));
		}
		assertEquals(changed(0, 1, 0, 0), inTime(job));
		assertNotNull(party(first).get("discarded_at"));
		assertEquals(second, partyOf(lead));
		assertNull(party(second).get("discarded_at"));

		// The other way round: the recording finds a record that is being discarded and starts over with a new one
		String going = unused();
		String phone = (String) party(going).get("phone");
		String next = selectedHouse("Cleanup Race Record New").leadId();
		Map<String, Object> body = evidence(NAME, phone, versionOf(sale, next));
		Answers answers = inOrder(noNewRowIn("landlord_party_history"), true, () -> record(sale, next, body));
		SurveyApiTestSupport.ok(answers.command());
		assertEquals(changed(0, 1, 0, 0), answers.job());
		assertNotNull(party(going).get("discarded_at"));
		assertNotEquals(going, partyOf(next));
	}

	@Test
	void job_leadLocked_skippedAndCounted(CapturedOutput output) throws Exception {
		String held = waitingLead("Cleanup Held").leadId();
		String free = waitingLead("Cleanup Free").leadId();
		closed(held);
		closed(free);
		String waiting = proofInForce(held);

		try (Hold command = leadHeld(held)) {
			assertEquals(new LandlordPartyCleanupUseCase.Result(1, 1, 0, 0, 1, 0, false), impatient().run());
		}

		assertNull(proofRow(waiting).get("voided_at"));
		assertFalse(output.getAll().contains("LANDLORD_CLEANUP_FAILED"));
		assertEquals(changed(1, 1, 0, 0), cleanUp.run());
	}

	/** The clean-up of this context that waits for no lock for long. */
	private LandlordPartyCleanupUseCase impatient() {
		return waitingFor(Duration.ofMillis(200), Map.of());
	}

	private LandlordPartyCleanupUseCase waitingFor(Duration lock, Map<String, Object> settings) {
		PostgresLockWaitAdapter waits = new PostgresLockWaitAdapter(jdbc, lock, Duration.ofSeconds(20));
		context.getBeanFactory().autowireBean(waits);
		return with(settings, Map.of("postgresLockWaitAdapter", waits, "commandTransaction",
				new CommandTransaction(waits, transactionManager)));
	}

	/**
	 * Other jobs wait for the thread of this one, so its reads wait for a table no longer than its writes for a row, and once in
	 * each pass: a page that waited in vain is not gone through lead by lead.
	 */
	@Test
	void job_tableHeld_looksGiveUp() throws Exception {
		waitingLead("Cleanup Table Held");
		unused();
		Future<LandlordPartyCleanupUseCase.Result> run;
		try (Hold maintenance = new Hold(() -> jdbc.execute("lock table landlord_parties in access exclusive mode"))) {
			run = executor.submit(impatient()::run);
			assertEquals(new LandlordPartyCleanupUseCase.Result(0, 0, 0, 0, 0, 4, false), run.get(30, TimeUnit.SECONDS));
		}
		assertEquals(changed(0, 1, 0, 0), cleanUp.run());
	}

	/** The time is that of the run, and a pass that uses up its share leaves theirs to the later ones. */
	@Test
	void job_firstPassHeldUp_leavesTimeToTheOthers() throws Exception {
		String one = waitingLead("Cleanup Share One").leadId();
		String other = waitingLead("Cleanup Share Other").leadId();
		closed(one);
		closed(other);
		unused();
		// The first pass has a quarter of the time, well below one wait: the database's clock may end that wait early
		LandlordPartyCleanupUseCase hurried = waitingFor(Duration.ofSeconds(4), Map.of(LIMITS + "max-time", "10s"));

		try (Hold first = leadHeld(one); Hold second = leadHeld(other)) {
			assertEquals(new LandlordPartyCleanupUseCase.Result(0, 1, 0, 0, 1, 0, true), hurried.run());
		}

		assertEquals(changed(2, 2, 0, 0), cleanUp.run());
	}

	/** A page that cannot be read as a whole is gone through lead by lead, so only the lead without an answer is left. */
	@Test
	void job_oneLeadUnreadable_othersOfItsPageGoOn() throws Exception {
		String unreadable = waitingLead("Cleanup Unreadable").leadId();
		String dead = waitingLead("Cleanup Same Page").leadId();
		closed(dead);
		String nobody = ids.generateId();
		nameInItsRows(unreadable, nobody);
		try {
			assertEquals(new LandlordPartyCleanupUseCase.Result(1, 1, 0, 0, 0, 2, false), cleanUp.run());
		} finally {
			nameInItsRows(nobody, unreadable);
		}
		assertEquals(NOTHING, cleanUp.run());
	}

	private void nameInItsRows(String leadId, String another) {
		for (String table : List.of("inventory_intakes", "inventory_owner_proofs")) {
			assertEquals(1, jdbc.update("update " + table + " set lead_id = ? where lead_id = ?", another, leadId), table);
		}
	}

	@Test
	void job_oneRowFails_othersGoOn(CapturedOutput output) throws Exception {
		String deadLead = waitingLead("Cleanup Fails").leadId();
		String otherLead = waitingLead("Cleanup Goes On").leadId();
		String deadProof = proofInForce(deadLead);
		String deadRecord = partyOf(deadLead);
		closed(deadLead);
		closed(otherLead);
		assertOneFails("inventory_owner_proofs", deadProof, changed(1, 1, 0, 0), changed(1, 1, 0, 0), output);
		assertNotNull(party(deadRecord).get("discarded_at"));

		String unused = unused();
		unused();
		assertOneFails("landlord_parties", unused, changed(0, 1, 0, 0), changed(0, 1, 0, 0), output);

		String toForget = paperOwners().record(recordPhone());
		String another = paperOwners().record(recordPhone());
		discarded(toForget, DUE);
		discarded(another, DUE);
		assertOneFails("landlord_parties", toForget, changed(0, 0, 1, 0), changed(0, 0, 1, 0), output);

		String record = paperOwners().record(recordPhone());
		String ended = paperOwners().waiting(intakeId(selectedHouse("Cleanup Typed Fails").leadId()), record);
		String alsoEnded = paperOwners().waiting(intakeId(selectedHouse("Cleanup Typed Goes On").leadId()), record);
		ended(ended, "voided_at", DUE);
		ended(alsoEnded, "voided_at", DUE);
		assertOneFails("inventory_owner_proofs", ended, changed(0, 0, 0, 1), changed(0, 0, 0, 1), output);
	}

	/** The survey cannot be asked, neither about the page nor about one of its leads; the other passes do not need it. */
	@Test
	void job_onePassFails_othersGoOn() throws Exception {
		waitingLead("Cleanup Look Fails");
		unused();
		int waiting = proofs.findLeadsWithWaitingPaper("", 200).size();
		jdbc.execute("alter table survey_checklists rename to not_there");
		try {
			assertEquals(new LandlordPartyCleanupUseCase.Result(0, 1, 0, 0, 0, 1 + waiting, false), cleanUp.run());
		} finally {
			jdbc.execute("alter table not_there rename to survey_checklists");
		}
	}

	/** The run with a row that cannot be written does the others, and the next one does this row too. The log names no row. */
	private void assertOneFails(String table, String id, LandlordPartyCleanupUseCase.Result others,
			LandlordPartyCleanupUseCase.Result next, CapturedOutput output) throws Exception {
		int logged = output.getAll().length();
		whileWriteFails(table, id, () -> {
			assertEquals(new LandlordPartyCleanupUseCase.Result(others.voided(), others.discarded(), others.forgotten(),
					others.typedCleared(), 0, 1, false), cleanUp.run());
			return null;
		});
		List<String> lines = output.getAll().substring(logged).lines().filter(line -> line.contains("LANDLORD_CLEANUP_FAILED")).toList();
		assertEquals(1, lines.size(), lines.toString());
		assertTrue(lines.getFirst().contains("Exception"), lines.getFirst());
		assertFalse(lines.getFirst().contains(id) || lines.getFirst().contains("Test double"), lines.getFirst());
		assertEquals(next, cleanUp.run());
	}

	@Test
	void job_healthyLeadsDoNotCount() throws Exception {
		List<String> healthy = List.of(waitingLead("Cleanup Healthy One").leadId(), waitingLead("Cleanup Healthy Two").leadId());
		String dead = waitingLead("Cleanup Behind Them").leadId();
		assertTrue(healthy.stream().allMatch(lead -> lead.compareTo(dead) < 0), "leads are read in the order of their ids");
		closed(dead);

		// Nor does the job wait for them: a Sale works on one meanwhile
		try (Hold sale = leadHeld(healthy.getFirst())) {
			assertEquals(changed(1, 1, 0, 0), atMost(1).run());
		}
	}

	@Test
	void job_bounded_saysMore() throws Exception {
		List<String> records = List.of(unused(), unused(), unused());

		assertEquals(new LandlordPartyCleanupUseCase.Result(0, 2, 0, 0, 0, 0, true), atMost(2).run());
		assertEquals(1, records.stream().filter(record -> party(record).get("discarded_at") == null).count());
		assertEquals(new LandlordPartyCleanupUseCase.Result(0, 0, 0, 0, 0, 0, true),
				with(Map.of(LIMITS + "max-time", "0s"), Map.of()).run());
		assertEquals(changed(0, 1, 0, 0), atMost(1).run());
	}

	/** Evidence whose number is gone still stands for one, by its record. */
	@Test
	void context_numbersOnLead_afterTheJob() throws Exception {
		String lead = waitingLead("Cleanup Numbers").leadId();
		List<String> refused = new ArrayList<>();
		for (TestUser checker : List.of(manager, admin)) {
			refused.add(proofInForce(lead));
			paperRefused(checker, lead, "OTHER");
			recorded(lead, NAME, recordPhone());
		}
		JsonNode before = checkContextOk(manager, lead).path("signals");
		assertEquals(3, before.path("numbersOnLead").asInt(), before.toString());
		for (String proof : refused) {
			ended(proof, "voided_at", DUE);
			discarded((String) proofRow(proof).get("party_id"), DUE);
		}

		assertEquals(changed(0, 0, 2, 2), cleanUp.run());

		assertEquals(3, checkContextOk(manager, lead).path("signals").path("numbersOnLead").asInt());
		JsonNode signals = api.get(admin, "/v3/api-docs").body().path("components").path("schemas").path("PaperCheckSignals");
		String says = signals.path("properties").path("numbersOnLead").path("description").asString();
		assertTrue(says.contains("whose own phone was erased counts as one more"), says);
	}

	/** The script counts with 31 days what the job ends after 30, by the same ends. */
	@Test
	void status_afterTheJob_allZero() throws Exception {
		oneOfEach("Status");
		PaperOwnerFixture paper = paperOwners();
		String lead = selectedHouse("Cleanup Status Killed").leadId();
		String record = paper.record(recordPhone());
		String killed = paper.waiting(intakeId(lead), record);
		paper.stopAll(record, lead, Instant.now().minus(Duration.ofDays(31)).minusSeconds(60));
		String voidedLater = paper.waiting(intakeId(selectedHouse("Cleanup Status Voided").leadId()), record);
		jdbc.update("update inventory_owner_proofs set party_stops = 0 where id = ?", voidedLater);
		ended(voidedLater, "voided_at", Duration.ofMinutes(1));
		jdbc.update("update landlord_parties set discarded_at = discarded_at - interval '2 days' where discarded_at < ?", ago(DUE));
		Map<String, Integer> due = statusCounts();
		assertTrue(due.get("unused_records_not_discarded") > 0, due.toString());
		assertTrue(due.get("contact_kept_over_31_days") >= 3, due.toString());

		LandlordPartyCleanupUseCase.Result result = cleanUp.run();

		assertEquals(changed(1, 2, 1, 3), result);
		assertTyped(false, killed);
		assertTyped(false, voidedLater);
		Map<String, Integer> after = statusCounts();
		for (String check : List.of("unused_records_not_discarded", "contact_kept_over_31_days", "live_evidence_without_its_phone",
				"forgotten_with_a_value", "typed_value_alone", "evidence_in_force_on_discarded_record")) {
			assertEquals(0, after.get(check), check);
		}
	}

	private Map<String, Integer> statusCounts() throws Exception {
		String copy = "/tmp/cleanup-" + STATUS_SCRIPT.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(STATUS_SCRIPT), copy);
		ExecResult run = database.container().execInContainer("psql", "-X", "-U", database.container().getUsername(), "-d",
				database.name(), "-f", copy);
		assertEquals(0, run.getExitCode(), run.getStderr());
		Map<String, Integer> counts = new LinkedHashMap<>();
		run.getStdout().lines().map(line -> line.split("\\|", -1)).forEach(fields -> counts.put(fields[0], Integer.valueOf(fields[1])));
		return counts;
	}
}
