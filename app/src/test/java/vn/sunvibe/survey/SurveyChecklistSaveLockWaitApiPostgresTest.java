package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.survey.ChecklistApiTestSupport.set;
import static vn.sunvibe.survey.SurveyApiTestSupport.assertError;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistApiTestSupport.Visit;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistRateLimitedException;
import vn.sunvibe.survey.core.application.shared.checklist.ChecklistSaveLimiter;

/**
 * How long a checklist group save waits for a row that another transaction holds (SV-452), with four seconds here:
 * over HTTP, the row held on another connection. PostgreSQL looks for a deadlock once, some time after a wait begins:
 * three seconds here, so that the test of a deadlock has the time to close the circle. The whole save has eight seconds,
 * of which the last is rounded. Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false",
			"spring.datasource.hikari.connection-init-sql=set deadlock_timeout = '3s'",
			"app.survey.checklist.save-lock-wait=4s",
			"app.survey.checklist.save-bound=8s" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@ExtendWith(OutputCaptureExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SurveyChecklistSaveLockWaitApiPostgresTest {

	/**
	 * The rows a save locks; the photos themselves, locked after their set, are not among them. The saved group is the
	 * parts, except for the last two: there the identification loses a space, which changes the dimensions and the photos.
	 */
	private enum Held {
		LEAD("select id from owner_leads where id = ? for update"),
		CHECKLIST("select id from survey_checklists where id = ? for update"),
		IDENTIFICATION("select group_key from survey_checklist_groups where checklist_id = ? and group_key = 'IDENTIFICATION'"
				+ " for update"),
		OWN_GROUP("select group_key from survey_checklist_groups where checklist_id = ? and group_key = 'PARTS' for update"),
		OTHER_GROUP("select group_key from survey_checklist_groups where checklist_id = ? and group_key = 'DIMENSIONS'"
				+ " for update"),
		MEDIA_SET("select checklist_id from survey_media_sets where checklist_id = ? for update");

		private final String sql;

		Held(String sql) {
			this.sql = sql;
		}

		private Row of(Save save) {
			return new Row(sql, this == LEAD ? save.leadId() : save.checklistId());
		}
	}

	private record Row(String sql, String id) {
	}

	private record Save(String leadId, String checklistId, String group, long version, ObjectNode content,
			Map<String, Object> otherVersions) {
	}

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private ChecklistSaveLimiter saveLimiter;

	@Autowired
	private HikariDataSource pool;

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private TestUser leader;
	private TestUser sale;

	@BeforeAll
	void setUp() throws Exception {
		survey = new SurveyApiTestSupport(new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator), jdbc, "0966");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		leader = survey.user("Lock Leader", "SALE_LEADER");
		sale = survey.user("Lock Sale", "SALE");
	}

	@AfterAll
	void tearDown() {
		survey.cleanUp();
	}

	@ParameterizedTest
	@EnumSource
	void save_rowHeldByAnotherTransaction_endsWithinTheLimit(Held held) throws Exception {
		Save save = save(held);

		whileHeld(held, save, () -> {
			long start = System.nanoTime();
			Result refused = send(save);
			long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

			assertError(refused, 429, "RATE_LIMITED", null);
			assertEquals("2", refused.header("Retry-After"));
			assertEquals("Another change is still running. Try again later.", refused.body().path("message").asString());
			assertTrue(millis >= 3_900 && millis < 15_000, "ended after " + millis + " ms");
		});
	}

	@ParameterizedTest
	@EnumSource
	void save_refusedForAHeldRow_storesNothing(Held held) throws Exception {
		Save save = save(held);
		JsonNode before = checklists.readOk(sale, save.checklistId()).body().path("groups");
		int stored = storedRows(save);

		whileHeld(held, save, () -> assertEquals(429, send(save).status()));

		assertEquals(stored, storedRows(save));
		assertEquals(before, checklists.readOk(sale, save.checklistId()).body().path("groups"));
	}

	/** A caller who may not see the lead learns nothing from the held row: the answer is that of an unknown checklist. */
	@Test
	void save_ofALeadTheCallerMayNotSee_isNotFoundWithoutWaiting() throws Exception {
		TestUser other = survey.user("Lock Other Sale", "SALE");
		Save save = save(Held.LEAD);

		whileHeld(Held.LEAD, save, () -> {
			long start = System.nanoTime();
			assertError(checklists.put(other, save.checklistId(), save.group(), save.version(), save.content(), null, null),
					404, "NOT_FOUND", null);
			assertTrue(Duration.ofNanos(System.nanoTime() - start).toMillis() < 3_900);
		});
	}

	@Test
	void save_refusedForAHeldRow_sentAgainLater_isStored() throws Exception {
		Save save = save(Held.OWN_GROUP);
		whileHeld(Held.OWN_GROUP, save, () -> assertEquals(429, send(save).status()));

		Result again = send(save);

		assertEquals(200, again.status(), again.rawBody());
		assertEquals(save.version() + 1, ChecklistApiTestSupport.version(again.body(), "parts"));
		assertEquals("Alley", again.body().path("groups").path("parts").path("content").path("accessRoute").path("value")
				.asString());
	}

	@Test
	void save_refusedForAHeldRow_isNoLongerInProgress() throws Exception {
		Save save = save(Held.LEAD);

		whileHeld(Held.LEAD, save, () -> {
			assertEquals(429, send(save).status());

			await("a place is still taken", this::everyPlaceIsFree);
		});
	}

	@Test
	void save_refusedForAHeldRow_holdsNoConnection() throws Exception {
		Save save = save(Held.LEAD);

		whileHeld(Held.LEAD, save, () -> {
			assertEquals(429, send(save).status());

			// the one left is this test's, which holds the row
			await("a connection is still in use", () -> pool.getHikariPoolMXBean().getActiveConnections() == 1);
		});
	}

	/** A held row must not hide behind the 429: one line for each refused save, without the values of the request. */
	@Test
	void save_refusedForAHeldRow_leavesOneWarning(CapturedOutput output) throws Exception {
		Save save = save(Held.OWN_GROUP);
		int before = output.getAll().length();

		whileHeld(Held.OWN_GROUP, save, () -> assertEquals(429, send(save).status()));

		// Hibernate adds two of its own, the SQL state and "canceling statement due to lock timeout"
		List<String> lines = output.getAll().substring(before).lines().filter(line -> line.contains("WARN")
				|| line.contains("ERROR")).toList();
		assertEquals(1, lines.stream().filter(line -> line.contains("A checklist save was refused: a row it needs was"
				+ " held for too long")).count(), lines.toString());
		for (String line : lines) {
			assertFalse(line.contains(save.checklistId()) || line.contains(save.leadId())
					|| line.contains(sale.userId()) || line.contains("Alley"), line);
		}
	}

	/** No wait reaches its own limit: four rows, each held three seconds longer than the one before. */
	@Test
	void save_rowsHeldInTurn_endsWithinItsBound() throws Exception {
		Save save = save(Held.OWN_GROUP);

		assertEndsWithinItsBound(save, List.of(Held.LEAD.of(save), Held.CHECKLIST.of(save), Held.IDENTIFICATION.of(save),
				Held.OWN_GROUP.of(save)));
	}

	/** The photos of a removed space are locked by one statement, which waits for each of them. */
	@Test
	void save_photosHeldInTurn_endsWithinItsBound() throws Exception {
		Save save = save(Held.MEDIA_SET);

		assertEndsWithinItsBound(save, photosOfTheRemovedSpace(save, 4).stream().sorted()
				.map(SurveyChecklistSaveLockWaitApiPostgresTest::photo).toList());
	}

	/** The statement for the photos begins when less than half a second is left, and each photo is held after that. */
	@Test
	void save_photosHeldAtTheEndOfItsBound_endsWithinIt() throws Exception {
		Save save = save(Held.MEDIA_SET);
		List<Row> rows = new ArrayList<>(List.of(Held.LEAD.of(save), Held.CHECKLIST.of(save), Held.MEDIA_SET.of(save)));
		photosOfTheRemovedSpace(save, 3).stream().sorted().map(SurveyChecklistSaveLockWaitApiPostgresTest::photo)
				.forEach(rows::add);

		assertEndsWithinItsBound(save, rows, List.of(3_000, 6_000, 7_750, 10_500, 13_500, 16_500));
	}

	/** The same for a statement that waits for one row. */
	@Test
	void save_rowHeldAtTheEndOfItsBound_endsWithinIt() throws Exception {
		Save save = save(Held.OWN_GROUP);

		assertEndsWithinItsBound(save, List.of(Held.LEAD.of(save), Held.CHECKLIST.of(save), Held.IDENTIFICATION.of(save),
				Held.OWN_GROUP.of(save)), List.of(3_000, 6_000, 7_750, 14_000));
	}

	private static Row photo(String id) {
		return new Row("select id from survey_media where id = ? for update", id);
	}

	private void assertEndsWithinItsBound(Save save, List<Row> rows) throws Exception {
		assertEndsWithinItsBound(save, rows, IntStream.rangeClosed(1, rows.size()).mapToObj(i -> i * 3_000).toList());
	}

	private void assertEndsWithinItsBound(Save save, List<Row> rows, List<Integer> heldMillis) throws Exception {
		JsonNode before = checklists.readOk(sale, save.checklistId()).body().path("groups");
		int stored = storedRows(save);

		whileHeldInTurn(rows, heldMillis, () -> {
			long start = System.nanoTime();
			Result refused = send(save);
			long millis = Duration.ofNanos(System.nanoTime() - start).toMillis();

			assertError(refused, 429, "RATE_LIMITED", null);
			assertEquals("2", refused.header("Retry-After"));
			assertTrue(millis >= 6_900 && millis < 10_500, "ended after " + millis + " ms");
			await("a place is still taken", this::everyPlaceIsFree);
		});

		await("a connection is still in use", () -> pool.getHikariPoolMXBean().getActiveConnections() == 0);
		assertEquals(stored, storedRows(save));
		assertEquals(before, checklists.readOk(sale, save.checklistId()).body().path("groups"));
		Result again = send(save);
		assertEquals(200, again.status(), again.rawBody());
	}

	/** A statement that somebody else cancels is not the end of the bound. */
	@Test
	void save_cancelledByAnother_keepsItsAnswer() throws Exception {
		Save save = save(Held.OWN_GROUP);

		whileHeld(Held.OWN_GROUP, save, () -> {
			CompletableFuture<Result> sent = CompletableFuture.supplyAsync(() -> called(() -> send(save)));
			awaitOneWaitsForALock();
			jdbc.queryForList("select pg_cancel_backend(pid) from pg_stat_activity where wait_event_type = 'Lock'"
					+ " and datname = current_database()");

			assertError(sent.get(30, TimeUnit.SECONDS), 500, "INTERNAL_ERROR", null);
		});

		assertEquals(200, send(save).status());
	}

	/** Only the wait for a lock has this answer: a deadlock that the database ends keeps its own. */
	@Test
	void save_endedByTheDatabaseForADeadlock_keepsItsAnswer() throws Exception {
		Save save = save(Held.OWN_GROUP);

		CompletableFuture<Result> answer = new TransactionTemplate(transactionManager).execute(status -> {
			// The save looks for a deadlock after three seconds, this transaction only later: the save is ended
			jdbc.execute("set local deadlock_timeout = '20s'");
			jdbc.queryForList(Held.OWN_GROUP.sql, save.checklistId());
			CompletableFuture<Result> sent = CompletableFuture.supplyAsync(() -> called(() -> send(save)));
			awaitOneWaitsForALock();
			jdbc.queryForList(Held.LEAD.sql, save.leadId());
			return sent;
		});

		assertError(answer.get(30, TimeUnit.SECONDS), 409, "CONCURRENT_MODIFICATION", "expectedVersion");
		assertEquals(200, send(save).status());
	}

	/** The limit ends with the transaction: no connection keeps it for the next request. */
	@Test
	void save_leavesNoLimitOnItsConnection() throws Exception {
		Save save = save(Held.OWN_GROUP);
		whileHeld(Held.OWN_GROUP, save, () -> assertEquals(429, send(save).status()));
		assertEquals(200, send(save).status());

		List<Connection> connections = new ArrayList<>();
		try {
			for (int i = pool.getHikariPoolMXBean().getTotalConnections(); i > 0; i--) {
				Connection connection = pool.getConnection();
				connections.add(connection);
				try (Statement statement = connection.createStatement();
						ResultSet limit = statement.executeQuery("select current_setting('lock_timeout'),"
								+ " current_setting('statement_timeout')")) {
					limit.next();
					assertEquals("0", limit.getString(1));
					assertEquals("0", limit.getString(2));
				}
			}
		} finally {
			for (Connection connection : connections) {
				connection.close();
			}
		}
	}

	/** The limit and the bound belong to the transaction of a save. */
	@Test
	void start_rowHeldForLongerThanASaveMayTake_waits() throws Exception {
		Visit visit = checklists.visited(leader, sale);

		CompletableFuture<Result> started = new TransactionTemplate(transactionManager).execute(status -> {
			jdbc.queryForList(Held.LEAD.sql, visit.leadId());
			CompletableFuture<Result> sent = CompletableFuture.supplyAsync(
					() -> called(() -> checklists.start(sale, visit.appointmentId(), null)));
			awaitOneWaitsForALock();
			LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(10));
			assertFalse(sent.isDone());
			return sent;
		});

		assertEquals(201, started.get(30, TimeUnit.SECONDS).status());
	}

	// ==================== fixtures ====================

	private Save save(Held held) throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String id = checklists.started(sale, visit.appointmentId());
		ObjectNode[] spaces = { checklists.space(checklists.newId(), "P1"), checklists.space(checklists.newId(), "P2") };
		checklists.saved(sale, id, "identification", c -> c.setAll(checklists.identification("PARTS", spaces)));
		if (held == Held.OTHER_GROUP || held == Held.MEDIA_SET) {
			jdbc.update("insert into survey_media_sets (checklist_id, set_version, last_media_no, updated_at)"
					+ " values (?, 0, 0, now() - interval '1 hour')", id);
			checklists.saved(sale, id, "dimensions",
					c -> set(c, "spaces.1.area", checklists.sourced(new BigDecimal("25"), "MEASURED")));
			JsonNode read = checklists.readOk(sale, id).body();
			ObjectNode content = ChecklistApiTestSupport.input(read, "identification");
			((ArrayNode) content.path("spaces")).remove(1);
			return new Save(visit.leadId(), id, "identification", ChecklistApiTestSupport.version(read, "identification"),
					content, ChecklistApiTestSupport.otherVersions(read));
		}
		JsonNode read = checklists.readOk(sale, id).body();
		ObjectNode content = ChecklistApiTestSupport.input(read, "parts");
		set(content, "accessRoute", checklists.value("Alley"));
		return new Save(visit.leadId(), id, "parts", ChecklistApiTestSupport.version(read, "parts"), content, null);
	}

	private Result send(Save save) throws Exception {
		return checklists.put(sale, save.checklistId(), save.group(), save.version(), save.content(), null,
				save.otherVersions());
	}

	/** Runs it while a transaction on another connection holds the row. */
	private void whileHeld(Held held, Save save, Work work) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			jdbc.queryForList(held.sql, held.of(save).id());
			called(() -> {
				work.run();
				return null;
			});
		});
	}

	/** Runs it while each row is held by a transaction of its own, for its time from the same begin. */
	private void whileHeldInTurn(List<Row> rows, List<Integer> heldMillis, Work work) throws Exception {
		CountDownLatch held = new CountDownLatch(rows.size());
		CompletableFuture<Long> begin = new CompletableFuture<>();
		try (ExecutorService holders = Executors.newCachedThreadPool()) {
			for (int i = 0; i < rows.size(); i++) {
				Row row = rows.get(i);
				long nanos = TimeUnit.MILLISECONDS.toNanos(heldMillis.get(i));
				holders.execute(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
					jdbc.queryForList(row.sql(), row.id());
					held.countDown();
					long end = begin.join() + nanos;
					while (System.nanoTime() < end) {
						LockSupport.parkNanos(end - System.nanoTime());
					}
				}));
			}
			boolean all = held.await(20, TimeUnit.SECONDS);
			begin.complete(System.nanoTime());
			assertTrue(all, "a row is not held");
			work.run();
		}
	}

	/** Photos the caller uploaded to the space that the save removes. */
	private List<String> photosOfTheRemovedSpace(Save save, int count) throws Exception {
		List<String> ids = new MediaApiTestSupport(checklists, jdbc).insertPhotos(save.checklistId(), sale.userId(),
				MediaApiTestSupport.Row.READY, count, Instant.now().minusSeconds(600), 1_000, save.checklistId());
		String space = ChecklistApiTestSupport.input(checklists.readOk(sale, save.checklistId()).body(), "identification")
				.path("spaces").path(1).path("spaceId").asString();
		jdbc.update("update survey_media set space_id = ?, space_code_at_upload = 'P2', category = 'KITCHEN'"
				+ " where checklist_id = ?", space, save.checklistId());
		return ids;
	}

	private interface Work {
		void run() throws Exception;
	}

	private static <T> T called(Callable<T> call) {
		try {
			return call.call();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** The rows a save adds: its log, the access log and the History entry of the lead. */
	private int storedRows(Save save) {
		return checklists.rows("select count(*) from survey_checklist_saves where checklist_id = ?", save.checklistId())
				+ checklists.accessLogs(save.leadId()).size()
				+ checklists.rows("select count(*) from owner_lead_activities where lead_id = ?", save.leadId());
	}

	private boolean everyPlaceIsFree() {
		List<ChecklistSaveLimiter.Lease> places = new ArrayList<>();
		try {
			for (int i = 0; i < 4; i++) {
				places.add(saveLimiter.take(sale.userId()));
			}
			return true;
		} catch (ChecklistRateLimitedException e) {
			return false;
		} finally {
			places.forEach(ChecklistSaveLimiter.Lease::close);
		}
	}

	private void awaitOneWaitsForALock() {
		await("nothing waits for a lock", () -> {
			// Within a transaction PostgreSQL keeps showing the activity it showed first
			jdbc.queryForList("select pg_stat_clear_snapshot()");
			return checklists.rows("select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = "
					+ "current_database()") == 1;
		});
	}

	private static void await(String otherwise, Callable<Boolean> condition) {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (!called(condition)) {
			assertTrue(System.nanoTime() < end, otherwise);
			LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
		}
	}
}
