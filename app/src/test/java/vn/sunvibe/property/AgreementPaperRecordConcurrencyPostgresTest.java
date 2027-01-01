package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.brokerage.AgreementFixture;
import vn.sunvibe.brokerage.core.application.usecase.AgreementCommandUseCase;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The races of the paper record and of the activation on the paper basis on PostgreSQL (brokerage-agreement BR-5,
 * BR-10, BR-11, US-2 AC-1, AC-4, US-3 AC-4; E05-S11 spec S11-D4, S11-D8, criteria RC-1 to RC-6). Every interleaving is
 * forced on a row a test transaction holds FOR UPDATE, a basis lead's or an agreement's: the test starts the sides one
 * after another, each on its own thread, and waits after each until that many ungranted locks of this database show in
 * {@code pg_locks} (each side has read its agreements by then), then releases. PostgreSQL queues the waiters of a row in
 * arrival order, so the side started first goes first, and a side whose read was overtaken fails its guarded update.
 * The one wait for a time, not for an order, is the clock passing a deadline 10 s away. The context of
 * {@link OwnerAgreementConcurrencyPostgresTest} (the lapse job held off), whose database it shares with classes that
 * count a lapse run's stores exactly, so each test deletes every agreement and outbox row it made (E05-S11 plan S11-P3).
 * Times a fixture moves back come from the JVM clock. Needs Docker; a Linux run is the evidence of a race test
 * (testing.md).
 */
@TestPropertySource(properties = "app.brokerage.lapse-delay=1h")
class AgreementPaperRecordConcurrencyPostgresTest extends IntakeApiTestBase {

	private static final String AGREEMENTS = "/api/v1/staff/brokerage-agreements";
	private static final String PAPER_RECORDS = AGREEMENTS + "/paper-records";
	private static final String FIRST_NUMBER = "HDMG-2026/041";
	private static final String SECOND_NUMBER = "HDMG-2026/042";
	private static final String NOT_AWAITING = "This version cannot be recorded now.";
	private static final String STALE = "This value is out of date.";
	private static final Duration SEVEN_DAYS = Duration.ofDays(7);
	private static final Duration FOURTEEN_DAYS = Duration.ofDays(14);

	private final ExecutorService executor = Executors.newCachedThreadPool();
	private final List<String> created = new CopyOnWriteArrayList<>();
	private final List<String> units = new CopyOnWriteArrayList<>();
	private final List<String> owners = new CopyOnWriteArrayList<>();
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private AgreementCommandUseCase commands;

	@Override
	String phonePrefix() {
		return "0893";
	}

	/** Every log line of the test, for the SQLSTATE of a failed statement (see {@link #assertNoDeadlock()}). */
	@BeforeEach
	void watchLogs() {
		logs.start();
		rootLogger().addAppender(logs);
	}

	/** A run stores every due row of this context's database, so every agreement goes after its test. */
	@AfterEach
	void deleteRows() {
		rootLogger().detachAppender(logs);
		synchronized (logs) {
			logs.list.clear();
		}
		AgreementFixture.delete(jdbc, created);
		created.clear();
		for (String unit : units) {
			jdbc.update("delete from outbox_events where aggregate_id = ?", unit);
		}
		units.clear();
		for (String owner : owners) {
			jdbc.update("delete from auth_email_notifications where user_id = ?", owner);
		}
		owners.clear();
	}

	@AfterAll
	void stopExecutor() {
		executor.shutdownNow();
	}

	// ==================== fixtures: the chain of E05-S2 to E05-S4 over HTTP ====================

	private record Chain(String leadId, TestUser owner, String unitId, String agreementId) {
	}

	private TestUser newOwner() throws Exception {
		TestUser owner = owner();
		owners.add(owner.userId());
		return owner;
	}

	/** A house lead of {@code sale} with a completed intake for this owner, its version 1 locked for signing now. */
	private Chain locked(TestUser owner) throws Exception {
		Passed passed = house(unique("Paper Race Street"));
		checked(passed, owner);
		SurveyApiTestSupport.ok(createTarget(passed.leadId(), null));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		String unit = completed(passed.leadId()).path("units").path(0).path("unitId").asString();
		return new Chain(passed.leadId(), owner, unit, lockedAgreement(passed.leadId(), unit));
	}

	/**
	 * A building lead of {@code sale} surveyed in three rooms of one new owner and completed as three units of one
	 * property, each with its version 1 locked for signing now: three agreements resting on one basis lead.
	 */
	private List<Chain> building() throws Exception {
		TestUser owner = newOwner();
		Passed passed = fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Paper Race Building"), "P101", "P102",
				"P103");
		checked(passed, owner);
		SurveyApiTestSupport.ok(createTarget(passed.leadId(), passed.spaceIds().getFirst()));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		completed(passed.leadId());
		List<String> unitIds = jdbc.queryForList("select unit_id from inventory_unit_mappings where intake_id = ?"
				+ " order by space_code", String.class, intakeRow(passed.leadId()).get("id"));
		assertEquals(3, unitIds.size(), unitIds.toString());
		List<Chain> chains = new ArrayList<>();
		for (String unit : unitIds) {
			chains.add(new Chain(passed.leadId(), owner, unit, lockedAgreement(passed.leadId(), unit)));
		}
		return chains;
	}

	/** The Sale's complete draft on this unit of the lead, sent to its owner: version 1 AWAITING_OWNER. */
	private String lockedAgreement(String leadId, String unitId) throws Exception {
		units.add(unitId);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("leadId", leadId);
		body.put("unitId", unitId);
		body.put("transactionType", "LONG_TERM_RENT");
		// a start still ahead in Vietnam, so an activation stays ACTIVATED (brokerage-agreement BR-6)
		LocalDate start = today().plusDays(60);
		String startDate = start.toString();
		String endDate = start.plusMonths(12).minusDays(1).toString();
		body.put("startDate", startDate);
		body.put("endDate", endDate);
		Result answer = api.post(sale, AGREEMENTS, body);
		assertEquals(201, answer.status(), answer.rawBody());
		String id = answer.body().path("agreementId").asString();
		created.add(id);
		Map<String, Object> draft = AgreementFeePolicyApiPostgresTest.complete(rowVersion(id));
		draft.put("startDate", startDate);
		draft.put("endDate", endDate);
		Result saved = api.put(sale, AGREEMENTS + "/" + id + "/draft", draft);
		assertEquals(204, saved.status(), saved.rawBody());
		Result sent = api.post(sale, AGREEMENTS + "/" + id + "/draft/submission",
				Map.of("expectedDataVersion", rowVersion(id)));
		assertEquals(204, sent.status(), sent.rawBody());
		return id;
	}

	/** The chain's version 1 with its signed paper recorded by the Sale now: it awaits activation on the paper basis. */
	private void recorded(Chain chain) throws Exception {
		Result answer = record(FIRST_NUMBER, List.of(item(chain, rowVersion(chain.agreementId()))));
		assertEquals(204, answer.status(), answer.rawBody());
	}

	/** Moves the lock of version 1 back by {@code ago}; answers the version's 7-day deadline. */
	private Instant sentAgo(String agreementId, Duration ago) {
		Instant sentAt = now().minus(ago);
		jdbc.update("update brokerage_agreement_versions set sent_at = ? where agreement_id = ? and version_no = 1",
				Timestamp.from(sentAt), agreementId);
		return sentAt.plus(SEVEN_DAYS);
	}

	/** Moves version 1's lock and its paper record back together so that the record was {@code ago} before now. */
	private Instant recordedAgo(String agreementId, Duration ago) {
		Map<String, Object> version = versionRow(agreementId, 1);
		Instant at = now().minus(ago);
		Duration back = Duration.between(at, instant(version.get("paper_recorded_at")));
		Instant sent = instant(version.get("sent_at")).minus(back);
		jdbc.update("update brokerage_agreement_versions set sent_at = ?, paper_recorded_at = ? where agreement_id = ?"
				+ " and version_no = 1", Timestamp.from(sent), Timestamp.from(at), agreementId);
		return at;
	}

	// ==================== HTTP ====================

	/** A signed contract of today with this number. */
	private static Map<String, Object> document(String number) {
		Map<String, Object> document = new LinkedHashMap<>();
		document.put("type", "CONTRACT");
		document.put("number", number);
		document.put("signedOn", today().toString());
		document.put("ownerSignatoryName", "Tran Thi B");
		document.put("sunvibeSignatoryName", "Nguyen Van A");
		document.put("sunvibeSignatoryTitle", "Director");
		return document;
	}

	/** Version 1 of the chain's agreement at the data version the caller read. */
	private static Map<String, Object> item(Chain chain, long dataVersion) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("agreementId", chain.agreementId());
		item.put("versionNo", 1);
		item.put("expectedDataVersion", dataVersion);
		return item;
	}

	/** The Sale records the signed contract of this number for these versions, under the current statement. */
	private Result record(String number, List<Map<String, Object>> versions) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("statementVersion", RecordingStatement.VERSION);
		body.put("document", document(number));
		body.put("versions", versions);
		return api.post(sale, PAPER_RECORDS, body);
	}

	/** The cancellation of E05-S8 by the assigned Sale. */
	private Result cancel(String agreementId, long dataVersion) throws Exception {
		return api.post(sale, AGREEMENTS + "/" + agreementId + "/cancellation", Map.of("expectedDataVersion", dataVersion));
	}

	/** The Sale's new draft of E05-S5. */
	private Result openDraft(String agreementId, long dataVersion) throws Exception {
		return api.post(sale, AGREEMENTS + "/" + agreementId + "/draft", Map.of("expectedDataVersion", dataVersion));
	}

	/** The paper body of the activation (E05-S11 spec 4.3) by an independent manager who called the owner then. */
	private Result activateOnPaper(String agreementId, long dataVersion, Instant calledAt) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedDataVersion", dataVersion);
		body.put("versionNo", 1);
		body.put("statementVersion", PaperActivationStatement.VERSION);
		body.put("ownerCalledAt", calledAt.toString());
		return api.post(manager, AGREEMENTS + "/" + agreementId + "/activation", body);
	}

	// ==================== reading rows ====================

	private long rowVersion(String agreementId) {
		return jdbc.queryForObject("select version from brokerage_agreements where id = ?", Long.class, agreementId);
	}

	private String agreementStatus(String agreementId) {
		return jdbc.queryForObject("select status from brokerage_agreements where id = ?", String.class, agreementId);
	}

	private Map<String, Object> versionRow(String agreementId, int versionNo) {
		return jdbc.queryForMap("select * from brokerage_agreement_versions where agreement_id = ? and version_no = ?",
				agreementId, versionNo);
	}

	private int events(String agreementId, String type) {
		return count("select count(*) from brokerage_agreement_events where agreement_id = ? and event_type = ?",
				agreementId, type);
	}

	/** The time of the agreement's one history row of this type. */
	private Instant eventTime(String agreementId, String type) {
		return jdbc.queryForObject("select occurred_at from brokerage_agreement_events where agreement_id = ? and"
				+ " event_type = ?", Timestamp.class, agreementId, type).toInstant();
	}

	private static Instant instant(Object value) {
		return ((Timestamp) value).toInstant();
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	private static void assertError(Result answer, int status, String code, String errors) {
		assertEquals(status, answer.status(), answer.rawBody());
		assertEquals(code, answer.body().path("code").asString(), answer.rawBody());
		assertEquals(errors, answer.body().path("errors").toString(), answer.rawBody());
	}

	private static Logger rootLogger() {
		return (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
	}

	/**
	 * Spec RC-1, RC-4: no side failed on a deadlock (SQLSTATE 40P01). The API answers a deadlock with the same 409
	 * CONCURRENT_MODIFICATION as a lost guarded update (BrokerageExceptionHandler's ConcurrencyFailureException), so the
	 * answers alone cannot tell the two apart; the JDBC layer logs the SQLSTATE of every failed statement.
	 */
	private void assertNoDeadlock() {
		List<String> lines = new ArrayList<>();
		synchronized (logs) {
			for (ILoggingEvent event : logs.list) {
				lines.add(event.getFormattedMessage());
				for (IThrowableProxy cause = event.getThrowableProxy(); cause != null; cause = cause.getCause()) {
					lines.add(cause.getMessage());
				}
			}
		}
		for (String line : lines) {
			assertFalse(line != null && (line.contains("40P01") || line.contains("deadlock detected")), line);
		}
	}

	// ==================== the forced order (as OwnerAgreementConcurrencyPostgresTest's) ====================

	/** A row lock a test transaction holds until it is closed. */
	private final class Hold implements AutoCloseable {

		private final CountDownLatch held = new CountDownLatch(1);
		private final CountDownLatch release = new CountDownLatch(1);
		private final Future<?> owner;

		Hold(String sql, Object... arguments) throws Exception {
			owner = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
				jdbc.query(sql, (RowCallbackHandler) row -> { }, arguments);
				held.countDown();
				try {
					release.await(120, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}));
			assertTrue(held.await(30, TimeUnit.SECONDS), "the test never took its lock");
		}

		@Override
		public void close() throws Exception {
			release.countDown();
			owner.get(30, TimeUnit.SECONDS);
		}
	}

	/** The basis lead's row, which every command of this slice locks before any agreement row (spec S11-D4). */
	private Hold holdLead(String leadId) throws Exception {
		return new Hold("select id from owner_leads where id = ? for update", leadId);
	}

	/** The agreement's row, which every guarded update of the agreement needs. */
	private Hold holdAgreement(String agreementId) throws Exception {
		return new Hold("select id from brokerage_agreements where id = ? for update", agreementId);
	}

	/** Waits until this database shows {@code count} ungranted locks: that many sides wait on a held row. */
	private void awaitWaiters(int count) throws InterruptedException {
		awaitWaiters(count, null);
	}

	/** {@link #awaitWaiters(int)}, ending early once {@code sideOrNull} has answered, which a later assertion refuses. */
	private void awaitWaiters(int count, Future<?> sideOrNull) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (System.nanoTime() < deadline) {
			if ((sideOrNull != null && sideOrNull.isDone())
					|| count("select count(*) from pg_locks l join pg_stat_activity a on a.pid = l.pid where not l.granted"
							+ " and a.datname = current_database()") >= count) {
				return;
			}
			Thread.sleep(20);
		}
		throw new AssertionError(count + " sides never waited on a lock");
	}

	/** Waits for the JVM clock to pass the deadline: a time, never an order; bounded at 20 s. */
	private static void awaitPast(Instant deadline) throws InterruptedException {
		long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (!Instant.now().isAfter(deadline.plusMillis(50))) {
			if (System.nanoTime() > limit) {
				throw new AssertionError("the clock never passed " + deadline);
			}
			Thread.sleep(50);
		}
	}

	// ==================== RC-1: two batches over the same agreements ====================

	/**
	 * RC-1 ([DEL-9] S11-D4): the test holds the lead both batches lock first; batch X, then batch Y over the same two
	 * agreements in the opposite request order, each waiting on that lead; released, both lock the leads in lead-id
	 * order, so no deadlock: X records both, Y's reads predate X's commit and its guarded update fails, nothing of Y.
	 */
	@Test
	void twoBatches_oppositeOrder_oneRecordedNoDeadlock() throws Exception {
		TestUser owner = newOwner();
		List<Chain> chains = new ArrayList<>(List.of(locked(owner), locked(owner)));
		chains.sort(Comparator.comparing(Chain::leadId));
		Chain first = chains.get(0);
		Chain second = chains.get(1);
		long firstVersion = rowVersion(first.agreementId());
		long secondVersion = rowVersion(second.agreementId());
		Future<Result> batchX;
		Future<Result> batchY;
		try (Hold hold = holdLead(first.leadId())) {
			batchX = executor.submit(() -> record(FIRST_NUMBER,
					List.of(item(first, firstVersion), item(second, secondVersion))));
			awaitWaiters(1);
			batchY = executor.submit(() -> record(SECOND_NUMBER,
					List.of(item(second, secondVersion), item(first, firstVersion))));
			awaitWaiters(2);
		}

		Result x = batchX.get(60, TimeUnit.SECONDS);
		Result y = batchY.get(60, TimeUnit.SECONDS);

		assertNoDeadlock();
		assertEquals(204, x.status(), x.rawBody());
		assertError(y, 409, "CONCURRENT_MODIFICATION", "[]");
		for (Chain chain : chains) {
			Map<String, Object> version = versionRow(chain.agreementId(), 1);
			assertEquals("OWNER_CONFIRMED", version.get("status"));
			assertEquals("SIGNED", version.get("paper_outcome"));
			assertEquals(FIRST_NUMBER, version.get("paper_document_number"));
			assertEquals(1, events(chain.agreementId(), "PAPER_RECORDED"));
		}
		assertEquals(firstVersion + 1, rowVersion(first.agreementId()));
		assertEquals(secondVersion + 1, rowVersion(second.agreementId()));
	}

	// ==================== RC-2: the record and the cancellation ====================

	/**
	 * RC-2 (S8-D8): the test holds the basis lead; the record, then a cancellation sent with the data version read
	 * before, each waiting on it; released, the record commits and the cancellation, reading the agreement again under
	 * its row lock, fails its data-version check.
	 */
	@Test
	void recordAndCancel_recordFirst_cancelConflicts() throws Exception {
		Chain chain = locked(newOwner());
		long dataVersion = rowVersion(chain.agreementId());
		Future<Result> recording;
		Future<Result> cancellation;
		try (Hold hold = holdLead(chain.leadId())) {
			recording = executor.submit(() -> record(FIRST_NUMBER, List.of(item(chain, dataVersion))));
			awaitWaiters(1);
			cancellation = executor.submit(() -> cancel(chain.agreementId(), dataVersion));
			awaitWaiters(2);
		}

		Result recorded = recording.get(60, TimeUnit.SECONDS);
		Result cancelled = cancellation.get(60, TimeUnit.SECONDS);

		assertEquals(204, recorded.status(), recorded.rawBody());
		assertError(cancelled, 409, "CONCURRENT_MODIFICATION",
				"[{\"field\":\"expectedDataVersion\",\"message\":\"" + STALE + "\"}]");
		Map<String, Object> version = versionRow(chain.agreementId(), 1);
		assertEquals("OWNER_CONFIRMED", version.get("status"));
		assertEquals("SIGNED", version.get("paper_outcome"));
		assertEquals("AWAITING_CONFIRMATION", agreementStatus(chain.agreementId()));
		assertEquals(1, events(chain.agreementId(), "PAPER_RECORDED"));
		assertEquals(0, events(chain.agreementId(), "CANCELLED"));
		assertEquals(dataVersion + 1, rowVersion(chain.agreementId()));
	}

	/**
	 * RC-2 (BR-5, S8-D18): the cancellation first, then the record, each waiting on the basis lead; released, the
	 * agreement is CANCELLED and the record, whose reads predate that commit, fails its guarded update: nothing of it.
	 */
	@Test
	void recordAndCancel_cancelFirst_recordConflicts() throws Exception {
		Chain chain = locked(newOwner());
		long dataVersion = rowVersion(chain.agreementId());
		Future<Result> cancellation;
		Future<Result> recording;
		try (Hold hold = holdLead(chain.leadId())) {
			cancellation = executor.submit(() -> cancel(chain.agreementId(), dataVersion));
			awaitWaiters(1);
			recording = executor.submit(() -> record(FIRST_NUMBER, List.of(item(chain, dataVersion))));
			awaitWaiters(2);
		}

		Result cancelled = cancellation.get(60, TimeUnit.SECONDS);
		Result recorded = recording.get(60, TimeUnit.SECONDS);

		assertEquals(204, cancelled.status(), cancelled.rawBody());
		assertError(recorded, 409, "CONCURRENT_MODIFICATION", "[]");
		assertEquals("CANCELLED", agreementStatus(chain.agreementId()));
		Map<String, Object> version = versionRow(chain.agreementId(), 1);
		assertEquals("CANCELLED", version.get("status"));
		assertNull(version.get("paper_outcome"));
		assertNull(version.get("paper_recorded_at"));
		assertEquals(0, events(chain.agreementId(), "PAPER_RECORDED"));
		assertEquals(1, events(chain.agreementId(), "CANCELLED"));
		assertEquals(dataVersion + 1, rowVersion(chain.agreementId()));
	}

	// ==================== RC-5: the record and the new draft across the 7 days ====================

	/**
	 * RC-5 (a) (US-2 AC-1 "trong 7 ngày", BR-5; the order of OC-7): the record passes its checks 10 s before the deadline
	 * and waits on the held agreement row at its guarded update; after the deadline the new draft, sent with the data
	 * version read before, waits on the basis lead the record holds; released, the record commits with its own time
	 * and the new draft's guarded update fails: no lapse, no new version.
	 */
	@Test
	void recordAndNewDraft_recordFirstAcrossDeadline_recorded() throws Exception {
		Chain chain = locked(newOwner());
		long dataVersion = rowVersion(chain.agreementId());
		Instant deadline = sentAgo(chain.agreementId(), SEVEN_DAYS.minusSeconds(10));
		Future<Result> recording;
		Future<Result> draft;
		try (Hold hold = holdAgreement(chain.agreementId())) {
			recording = executor.submit(() -> record(FIRST_NUMBER, List.of(item(chain, dataVersion))));
			awaitWaiters(1);
			awaitPast(deadline);
			draft = executor.submit(() -> openDraft(chain.agreementId(), dataVersion));
			awaitWaiters(2);
		}

		Result recorded = recording.get(60, TimeUnit.SECONDS);
		Result opened = draft.get(60, TimeUnit.SECONDS);

		assertEquals(204, recorded.status(), recorded.rawBody());
		assertError(opened, 409, "CONCURRENT_MODIFICATION", "[]");
		Map<String, Object> version = versionRow(chain.agreementId(), 1);
		assertEquals("OWNER_CONFIRMED", version.get("status"));
		assertEquals("SIGNED", version.get("paper_outcome"));
		assertEquals(0, events(chain.agreementId(), "VERSION_LAPSED"));
		assertEquals(0, events(chain.agreementId(), "DRAFT_OPENED"));
		assertEquals(1, AgreementFixture.rows(jdbc, "brokerage_agreement_versions", chain.agreementId()));
		assertEquals(1, events(chain.agreementId(), "PAPER_RECORDED"));
	}

	/**
	 * RC-5 (b): the lock is 7 days and 5 s old, due and not stored; the new draft waits on the held agreement row at the
	 * guarded update that stores the lapse; the record waits on the basis lead the new draft holds; released, the new
	 * draft commits and the record's step 5, on its own clock read after the lock, refuses its item before the data
	 * version of step 6.
	 */
	@Test
	void recordAndNewDraft_newDraftFirstPastDeadline_recordNotAwaiting() throws Exception {
		Chain chain = locked(newOwner());
		long dataVersion = rowVersion(chain.agreementId());
		sentAgo(chain.agreementId(), SEVEN_DAYS.plusSeconds(5));
		Future<Result> draft;
		Future<Result> recording;
		try (Hold hold = holdAgreement(chain.agreementId())) {
			draft = executor.submit(() -> openDraft(chain.agreementId(), dataVersion));
			awaitWaiters(1);
			recording = executor.submit(() -> record(FIRST_NUMBER, List.of(item(chain, dataVersion))));
			awaitWaiters(2);
		}

		Result opened = draft.get(60, TimeUnit.SECONDS);
		Result recorded = recording.get(60, TimeUnit.SECONDS);

		assertEquals(204, opened.status(), opened.rawBody());
		assertError(recorded, 409, "AGREEMENT_NOT_AWAITING_PAPER_RECORD",
				"[{\"field\":\"versions[0]\",\"message\":\"" + NOT_AWAITING + "\"}]");
		assertEquals("LAPSED", versionRow(chain.agreementId(), 1).get("status"));
		assertNull(versionRow(chain.agreementId(), 1).get("paper_outcome"));
		assertEquals("DRAFT", versionRow(chain.agreementId(), 2).get("status"));
		assertEquals(0, events(chain.agreementId(), "PAPER_RECORDED"));
		assertEquals(1, events(chain.agreementId(), "VERSION_LAPSED"));
		assertEquals(1, events(chain.agreementId(), "DRAFT_OPENED"));
	}

	// ==================== RC-6: the record and the lapse run across the 7 days ====================

	/**
	 * RC-6 (the order of OC-7's third case): the record passes its checks before the deadline and waits on the held
	 * agreement row; after the deadline the lapse run selects the agreement and waits on the same row; released, the
	 * record commits and the run stores nothing.
	 */
	@Test
	void recordAndLapseRun_recordFirstAcrossDeadline_recordedNotLapsed() throws Exception {
		Chain chain = locked(newOwner());
		long dataVersion = rowVersion(chain.agreementId());
		Instant deadline = sentAgo(chain.agreementId(), SEVEN_DAYS.minusSeconds(10));
		Future<Result> recording;
		Future<Integer> run;
		try (Hold hold = holdAgreement(chain.agreementId())) {
			recording = executor.submit(() -> record(FIRST_NUMBER, List.of(item(chain, dataVersion))));
			awaitWaiters(1);
			awaitPast(deadline);
			run = executor.submit(() -> commands.storeDueLapses());
			awaitWaiters(2);
		}

		Result recorded = recording.get(60, TimeUnit.SECONDS);
		int stored = run.get(60, TimeUnit.SECONDS);

		assertEquals(204, recorded.status(), recorded.rawBody());
		assertEquals(0, stored);
		Map<String, Object> version = versionRow(chain.agreementId(), 1);
		assertEquals("OWNER_CONFIRMED", version.get("status"));
		assertEquals("SIGNED", version.get("paper_outcome"));
		assertEquals(0, events(chain.agreementId(), "VERSION_LAPSED"));
		assertEquals(1, events(chain.agreementId(), "PAPER_RECORDED"));
	}

	// ==================== RC-3: the activation and the lapse run across the 14 days ====================

	/**
	 * RC-3 (US-3 AC-4, S11-D8; the order of RC-6): the record is moved to 14 days less 10 s ago; the activation passes its
	 * checks before the deadline and waits on the held agreement row; after the deadline the run selects the agreement
	 * through its third selection and waits on the same row; released, the activation commits and the run stores
	 * nothing. The version is ACTIVATED as stored and as the detail reads it now, after its record's 14 days.
	 */
	@Test
	void activationAndLapseRun_activationFirstAcrossDeadline_activated() throws Exception {
		Chain chain = locked(newOwner());
		recorded(chain);
		Instant deadline = recordedAgo(chain.agreementId(), FOURTEEN_DAYS.minusSeconds(10)).plus(FOURTEEN_DAYS);
		long dataVersion = rowVersion(chain.agreementId());
		Instant calledAt = now();
		Future<Result> activation;
		Future<Integer> run;
		try (Hold hold = holdAgreement(chain.agreementId())) {
			activation = executor.submit(() -> activateOnPaper(chain.agreementId(), dataVersion, calledAt));
			awaitWaiters(1);
			awaitPast(deadline);
			run = executor.submit(() -> commands.storeDueLapses());
			awaitWaiters(2);
		}

		Result activated = activation.get(60, TimeUnit.SECONDS);
		int stored = run.get(60, TimeUnit.SECONDS);

		assertEquals(204, activated.status(), activated.rawBody());
		assertEquals(0, stored);
		assertEquals("ACTIVATED", versionRow(chain.agreementId(), 1).get("status"));
		assertEquals(1, events(chain.agreementId(), "ACTIVATED"));
		assertEquals(0, events(chain.agreementId(), "VERSION_LAPSED"));
		Result detail = api.get(manager, AGREEMENTS + "/" + chain.agreementId());
		assertEquals(200, detail.status(), detail.rawBody());
		assertEquals("ACTIVATED", detail.body().path("versions").path(0).path("status").asString(), detail.rawBody());
	}

	// ==================== RC-4: the activation and a batch on one basis lead ====================

	/**
	 * RC-4 (S2-D4, S11-D4): three units of one property rest on one basis lead; the test holds X1's agreement row; the
	 * activation of X1 takes the lead and waits on that row; a batch record of X2 and X3 waits on the lead; released,
	 * both commit, the batch after the activation, without a deadlock.
	 */
	@Test
	void activationAndBatch_sharedLead_bothRecordedNoDeadlock() throws Exception {
		List<Chain> chains = building();
		Chain first = chains.get(0);
		Chain second = chains.get(1);
		Chain third = chains.get(2);
		recorded(first);
		long firstVersion = rowVersion(first.agreementId());
		long secondVersion = rowVersion(second.agreementId());
		long thirdVersion = rowVersion(third.agreementId());
		Instant calledAt = now();
		Future<Result> activation;
		Future<Result> batch;
		boolean answeredBeforeRelease;
		try (Hold hold = holdAgreement(first.agreementId())) {
			activation = executor.submit(() -> activateOnPaper(first.agreementId(), firstVersion, calledAt));
			awaitWaiters(1);
			batch = executor.submit(() -> record(SECOND_NUMBER,
					List.of(item(second, secondVersion), item(third, thirdVersion))));
			awaitWaiters(2, batch);
			answeredBeforeRelease = batch.isDone();
		}

		Result activated = activation.get(60, TimeUnit.SECONDS);
		Result recorded = batch.get(60, TimeUnit.SECONDS);

		assertFalse(answeredBeforeRelease, "the batch answered before the activation committed");
		assertNoDeadlock();
		assertEquals(204, activated.status(), activated.rawBody());
		assertEquals(204, recorded.status(), recorded.rawBody());
		assertEquals("ACTIVATED", versionRow(first.agreementId(), 1).get("status"));
		Instant activatedAt = eventTime(first.agreementId(), "ACTIVATED");
		for (Chain chain : List.of(second, third)) {
			Map<String, Object> version = versionRow(chain.agreementId(), 1);
			assertEquals("OWNER_CONFIRMED", version.get("status"));
			assertEquals(SECOND_NUMBER, version.get("paper_document_number"));
			assertEquals(1, events(chain.agreementId(), "PAPER_RECORDED"));
			Instant recordedAt = eventTime(chain.agreementId(), "PAPER_RECORDED");
			assertTrue(recordedAt.isAfter(activatedAt), recordedAt + " " + activatedAt);
		}
	}
}
