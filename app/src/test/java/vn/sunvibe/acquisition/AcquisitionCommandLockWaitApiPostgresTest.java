package vn.sunvibe.acquisition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.survey.SurveyApiTestSupport.assertError;

import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import javax.sql.DataSource;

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

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.MediaApiTestSupport.HeldLock;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * How long a command of the leads, of the territories and of the public form waits for a lock that another transaction
 * holds (SV-472), with three seconds for each wait and seven for the whole here: over HTTP, the lock held on another
 * connection. Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false",
			"app.command.lock-wait=3s",
			"app.command.bound=7s" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class AcquisitionCommandLockWaitApiPostgresTest {

	/** What every writer of a lead takes; it lets the key-share locks of new history rows pass. */
	private static final String LEAD = "select id from owner_leads where id = ? for no key update";
	private static final String TERRITORIES = "/api/v1/staff/sale-territories/";
	/** Hòa Vang, which no lead here belongs to. */
	private static final String WARD = "20320";
	private static final int WARD_NAMESPACE = 2022;
	/** "NOTE". */
	private static final int NOTE_NAMESPACE = 0x4E4F5445;
	private static final String CALL_BACK = "2027-01-20T03:00:00Z";
	private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

	/** The commands, each with what the log calls it and its answer when nothing is in the way. */
	private enum Sent {
		ASSIGNMENT("lead assignment", 200),
		REASSIGNMENT_WITH_SURVEY("lead assignment", 200),
		BULK_ASSIGNMENT("lead bulk assignment", 200),
		STATUS("lead status change", 200),
		CLOSE_WITH_SURVEY("lead status change", 200),
		DUPLICATE("lead status change", 200),
		REQUIREMENT("lead requirement change", 200),
		NOTE("lead note", 201),
		NOTE_WITH_KEY("lead note", 201),
		NOTE_WITH_NEXT_ACTION("lead note", 201),
		NOTE_ENDING_NEXT_ACTION("lead note", 201),
		TERRITORY("territory assignment", 200),
		TERRITORY_REMOVAL("territory removal", 204),
		FORM_SAME_KEY("owner intake", 202),
		FORM_SAME_PHONE("owner intake", 202);

		private final String logged;
		private final int done;

		Sent(String logged, int done) {
			this.logged = logged;
			this.done = done;
		}
	}

	/** Its call, the lock that stands in its way, and values of it that no log line may hold. */
	private record Command(Callable<Result> call, Callable<HeldLock> hold, List<String> values) {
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
	private DataSource dataSource;

	private AcquisitionApiTestSupport api;
	private SurveyApiTestSupport survey;
	private TestUser sale;
	private TestUser other;
	private TestUser leader;
	private TestUser admin;
	private int phones;

	@BeforeAll
	void setUp() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0847");
		sale = survey.user("Lead Wait Sale", "SALE");
		other = survey.user("Lead Wait Other", "SALE");
		leader = survey.user("Lead Wait Leader", "SALE_LEADER");
		admin = survey.user("Lead Wait Admin", "ADMIN");
	}

	@AfterAll
	void tearDown() {
		jdbc.update("delete from sale_territories where ward_code = ?", WARD);
		jdbc.update("delete from sale_territory_changes where ward_code = ?", WARD);
		AcquisitionApiTestSupport.deleteLeads(jdbc, jdbc.queryForList(
				"select id from owner_leads where phone_normalized like '+84849%'", String.class));
		survey.cleanUp();
	}

	@ParameterizedTest
	@EnumSource
	void command_lockHeldByAnotherTransaction_isToldSo_storesNothing_andIsDoneLater(Sent sent, CapturedOutput output)
			throws Exception {
		Command command = command(sent);
		String before = storedRows();
		int logged = output.getAll().length();

		try (HeldLock held = command.hold().call()) {
			long start = System.nanoTime();
			Result refused = command.call().call();
			long millis = millisSince(start);

			assertChangeInProgress(refused);
			// The lower bound only shows that the wait was real and not refused at once; the database measures the limit
			// with its own clock, so it stays half a second under it
			assertTrue(millis >= 2_500 && millis < 6_800, "ended after " + millis + " ms");
			assertEquals(before, storedRows());
		}

		assertOneWarning(output.getAll().substring(logged), sent.logged, command.values());
		Result again = command.call().call();
		assertEquals(sent.done, again.status(), again.rawBody());
	}

	/** No wait reaches its own limit, and the leads that came first are not assigned either. */
	@Test
	void bulkAssignment_leadsHeldInTurn_endsWithinItsBound_andAssignsNone(CapturedOutput output) throws Exception {
		List<String> leads = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			leads.add(survey.lead(leader, null, "NEW"));
		}
		leads.sort(null);
		String before = storedRows();
		int logged = output.getAll().length();

		try (HeldLock first = hold(LEAD, leads.get(1)); HeldLock second = hold(LEAD, leads.get(2));
				HeldLock third = hold(LEAD, leads.get(3)); HeldLock fourth = hold(LEAD, leads.get(4))) {
			long start = System.nanoTime();
			CompletableFuture<Result> sent = sent(() -> assignAll(leads));
			// Taken when the answer comes, which may be before the last lead is let go
			CompletableFuture<Long> ended = sent.thenApply(answer -> System.nanoTime());
			releaseAt(start, 2_000, first);
			releaseAt(start, 4_000, second);
			releaseAt(start, 6_000, third);
			Result refused = sent.get(20, TimeUnit.SECONDS);
			long millis = Duration.ofNanos(ended.get(20, TimeUnit.SECONDS) - start).toMillis();

			assertChangeInProgress(refused);
			// Half a second under the earliest end, which is the bound without its rounded last second; under three
			// seconds after the third lead was let go, which is where the limit of the last wait would end it
			assertTrue(millis >= 5_500 && millis < 8_500, "ended after " + millis + " ms");
			assertEquals(before, storedRows());
		}
		assertTrue(output.getAll().substring(logged).contains(
				"A lead bulk assignment was refused: it did not end in time"),
				"the bound ended it, not the wait for the last lead");

		assertEquals(200, assignAll(leads).status());
	}

	/** SV-245: this 409 names the key as the reason, and tells the client to keep it. */
	@Test
	void note_keyOfAnEarlierSendingStillInUse_keepsItsAnswer() throws Exception {
		String lead = survey.lead(leader, sale, "ASSIGNED");
		String key = UUID.randomUUID().toString();

		try (HeldLock held = advisory("select pg_advisory_xact_lock(" + NOTE_NAMESPACE + ", hashtext(?))",
				sale.userId() + ":" + key)) {
			long start = System.nanoTime();
			assertError(note(lead, key, Map.of("note", "Called")), 409, "CONCURRENT_MODIFICATION", null);
			long millis = millisSince(start);
			assertTrue(millis >= 2_500 && millis < 6_800, "ended after " + millis + " ms");
		}

		assertEquals(201, note(lead, key, Map.of("note", "Called")).status());
	}

	// ==================== the requests ====================

	private Command command(Sent sent) throws Exception {
		return switch (sent) {
			case ASSIGNMENT -> {
				String lead = survey.lead(leader, null, "NEW");
				yield ofLead(lead, leader, "/assign", body("assigneeUserId", sale.userId(), "expectedVersion",
						survey.version(lead)));
			}
			case REASSIGNMENT_WITH_SURVEY -> {
				String lead = survey.lead(leader, sale, "CONTACTED");
				String appointment = survey.booked(sale, lead, SurveyApiTestSupport.startIn(24));
				yield behindAppointment(appointment, ofLead(lead, leader, "/assign", body("assigneeUserId",
						other.userId(), "expectedVersion", survey.version(lead))));
			}
			case BULK_ASSIGNMENT -> {
				List<String> leads = new ArrayList<>();
				for (int i = 0; i < 3; i++) {
					leads.add(survey.lead(leader, null, "NEW"));
				}
				leads.sort(null);
				// The first of them is written by the time the second is waited for
				yield new Command(() -> assignAll(leads), () -> hold(LEAD, leads.get(1)), leads);
			}
			case STATUS -> {
				String lead = survey.lead(leader, sale, "ASSIGNED");
				yield ofLead(lead, sale, "/status-changes", body("toStatus", "CONTACTED", "expectedVersion",
						survey.version(lead)));
			}
			case CLOSE_WITH_SURVEY -> {
				String lead = survey.lead(leader, sale, "CONTACTED");
				String appointment = survey.booked(sale, lead, SurveyApiTestSupport.startIn(24));
				yield behindAppointment(appointment, ofLead(lead, sale, "/status-changes", body("toStatus", "WITHDRAWN",
						"expectedVersion", survey.version(lead), "reason", "The owner sold it")));
			}
			case DUPLICATE -> {
				String original = survey.lead(leader, sale, "ASSIGNED");
				String lead = survey.lead(leader, sale, "ASSIGNED");
				Command close = ofLead(lead, sale, "/status-changes", body("toStatus", "DUPLICATE", "expectedVersion",
						survey.version(lead), "reason", "The same house", "duplicateOfLeadId", original));
				yield new Command(close.call(), () -> hold(LEAD, original), List.of(lead, original));
			}
			case REQUIREMENT -> {
				String lead = survey.lead(leader, sale, "CONTACTED");
				yield ofLead(lead, sale, "/intent-changes", requirement(survey.version(lead)));
			}
			case NOTE -> ofNote(null, body("note", "Called"));
			case NOTE_WITH_KEY -> ofNote(UUID.randomUUID().toString(), body("note", "Called"));
			case NOTE_WITH_NEXT_ACTION -> ofNote(null, body("note", "Called", "nextActionAt", CALL_BACK));
			case NOTE_ENDING_NEXT_ACTION -> ofNote(null, body("note", "Called", "completedNextActionAt", CALL_BACK));
			case TERRITORY -> {
				noTerritory();
				yield new Command(() -> api.put(admin, TERRITORIES + WARD, Map.of("userId", sale.userId())),
						this::holdWard, List.of(sale.userId()));
			}
			case TERRITORY_REMOVAL -> {
				noTerritory();
				assertEquals(200, api.put(admin, TERRITORIES + WARD, Map.of("userId", sale.userId())).status());
				yield new Command(() -> api.delete(admin, TERRITORIES + WARD), this::holdWard, List.of(sale.userId()));
			}
			case FORM_SAME_KEY -> {
				String key = UUID.randomUUID().toString();
				yield form(key, "idem:" + key);
			}
			case FORM_SAME_PHONE -> form(null, null);
		};
	}

	private Command ofLead(String lead, TestUser caller, String action, Map<String, Object> body) {
		return new Command(() -> api.post(caller, SurveyApiTestSupport.LEADS + "/" + lead + action, body),
				() -> hold(LEAD, lead), List.of(lead));
	}

	private Command behindAppointment(String appointment, Command command) {
		return new Command(command.call(),
				() -> hold("select id from survey_appointments where id = ? for update", appointment), command.values());
	}

	private Command ofNote(String keyOrNull, Map<String, Object> body) throws Exception {
		String lead = survey.lead(leader, sale, "ASSIGNED");
		if (body.containsKey("completedNextActionAt")) {
			assertEquals(201, note(lead, null, Map.of("note", "Call again", "nextActionAt", CALL_BACK)).status());
		}
		return new Command(() -> note(lead, keyOrNull, body), () -> hold(LEAD, lead), List.of(lead));
	}

	/** The form of a new owner; the lock is that of the phone when none is named. */
	private Command form(String keyOrNull, String lockOrNull) {
		String digits = "849" + String.format("%06d", ++phones);
		Map<String, Object> body = AcquisitionApiTestSupport.intakeBody(SurveyApiTestSupport.WARD, "0" + digits,
				digits + " Bạch Đằng");
		String lock = lockOrNull == null ? "phone:+84" + digits : lockOrNull;
		return new Command(() -> sendJson(null, "/api/v1/public/owner-intake-requests", keyOrNull, body),
				() -> advisory("select pg_advisory_xact_lock(hashtext(?))", lock), List.of(digits, lock));
	}

	private static Map<String, Object> requirement(long version) {
		return body("expectedVersion", version, "newIntent", "SHORT_TERM_RENT", "askingPrice", null, "reason",
				"The owner wants guests now", "basis", body("confirmedOn", LocalDate.now(VIETNAM).toString(), "text",
						"The owner said so"));
	}

	private Result assignAll(List<String> leads) throws Exception {
		return api.post(leader, SurveyApiTestSupport.LEADS + "/assignments", body("assigneeUserId", sale.userId(),
				"leads", leads.stream().map(lead -> body("leadId", lead, "expectedVersion", survey.version(lead)))
						.toList()));
	}

	private Result note(String lead, String keyOrNull, Map<String, Object> body) throws Exception {
		return sendJson(sale, SurveyApiTestSupport.LEADS + "/" + lead + "/activities", keyOrNull, body);
	}

	private Result sendJson(TestUser callerOrNull, String path, String keyOrNull, Map<String, Object> body)
			throws Exception {
		HttpRequest.Builder request = api.request(callerOrNull, path).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(api.json().writeValueAsString(body), StandardCharsets.UTF_8));
		if (keyOrNull != null) {
			request.header("Idempotency-Key", keyOrNull);
		}
		return api.send(request.build());
	}

	private static Map<String, Object> body(Object... namesAndValues) {
		Map<String, Object> body = new LinkedHashMap<>();
		for (int i = 0; i < namesAndValues.length; i += 2) {
			body.put((String) namesAndValues[i], namesAndValues[i + 1]);
		}
		return body;
	}

	private void noTerritory() throws Exception {
		assertEquals(204, api.delete(admin, TERRITORIES + WARD).status());
	}

	// ==================== the held locks ====================

	private HeldLock hold(String sql, String id) throws SQLException {
		Connection connection = dataSource.getConnection();
		connection.setAutoCommit(false);
		try (PreparedStatement lock = connection.prepareStatement(sql)) {
			lock.setString(1, id);
			assertTrue(lock.executeQuery().next(), "there is no row to hold");
		}
		return new HeldLock(connection, jdbc);
	}

	private HeldLock holdWard() throws SQLException {
		return advisory("select pg_advisory_xact_lock(" + WARD_NAMESPACE + ", hashtext(?))", WARD);
	}

	private HeldLock advisory(String sql, String text) throws SQLException {
		return hold(sql, text);
	}

	private static void releaseAt(long start, long millis, HeldLock held) throws SQLException {
		long end = start + TimeUnit.MILLISECONDS.toNanos(millis);
		while (System.nanoTime() < end) {
			LockSupport.parkNanos(end - System.nanoTime());
		}
		held.connection().rollback();
	}

	private static CompletableFuture<Result> sent(Callable<Result> call) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return call.call();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}, task -> Thread.ofVirtual().start(task));
	}

	private static long millisSince(long start) {
		return Duration.ofNanos(System.nanoTime() - start).toMillis();
	}

	// ==================== what is stored ====================

	/** Every row of the leads, of the form, of the territories and of the survey. */
	private String storedRows() {
		StringBuilder all = new StringBuilder();
		for (String table : jdbc.queryForList("select table_name from information_schema.tables where table_schema ="
				+ " current_schema() and (table_name like 'owner\\_%' or table_name like 'sale\\_territor%'"
				+ " or table_name like 'survey\\_appointment%' or table_name = 'consent_records') order by table_name",
				String.class)) {
			all.append(table).append('=').append(jdbc.queryForObject("select md5(coalesce(string_agg(r::text, '' order by"
					+ " r::text), '')) from " + table + " r", String.class)).append('\n');
		}
		return all.toString();
	}

	private static void assertChangeInProgress(Result refused) {
		assertError(refused, 503, "CHANGE_IN_PROGRESS", null);
		assertEquals("2", refused.header("Retry-After"));
		assertEquals("Somebody is changing this right now. Nothing was stored. Try again.",
				refused.body().path("message").asString());
	}

	/** One line for operations, which tells this 503 from a fault; no value of the request. */
	private static void assertOneWarning(String output, String logged, List<String> values) {
		assertFalse(output.contains("Caused by:"), "no stack trace");
		List<String> lines = output.lines().filter(line -> line.contains("WARN") || line.contains("ERROR")).toList();
		assertEquals(1, lines.stream().filter(line -> line.contains("A " + logged + " was refused: a row it needs was held"
				+ " for too long")).count(), lines.toString());
		for (String line : lines) {
			assertTrue(values.stream().noneMatch(line::contains), line);
		}
	}
}
