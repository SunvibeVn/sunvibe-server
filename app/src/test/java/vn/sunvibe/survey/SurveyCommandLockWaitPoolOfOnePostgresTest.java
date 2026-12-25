package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static vn.sunvibe.survey.SurveyApiTestSupport.assertError;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.TestPropertySource;

import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistApiTestSupport.Visit;

/**
 * The limits of a survey command end with its transaction (SV-461): with a pool of one, every later request has the same
 * connection. The rows are held outside the pool. A command also needs no second connection. Needs Docker.
 */
@TestPropertySource(properties = {
		"app.survey.command.lock-wait=1s",
		"app.survey.command.bound=3s",
		"spring.datasource.hikari.maximum-pool-size=1",
		"spring.datasource.hikari.connection-timeout=20000" })
class SurveyCommandLockWaitPoolOfOnePostgresTest extends MediaApiTestBase {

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
	private PostgresTestDatabase database;

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private MediaApiTestSupport media;
	private TestUser sale;
	private TestUser leader;

	@BeforeAll
	void setUp() throws Exception {
		survey = new SurveyApiTestSupport(new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator), jdbc, "0962");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		media = new MediaApiTestSupport(checklists, jdbc);
		sale = survey.user("Pool Wait Sale", "SALE");
		leader = survey.user("Pool Wait Leader", "SALE_LEADER");
	}

	@AfterAll
	void tearDown() {
		MediaIntakeFixture.reset(jdbc);
		survey.cleanUp();
	}

	/**
	 * A command of the leads that comes next, and what it calls of the survey in its own transaction, wait as before: the
	 * lead goes on hold, and its scheduled appointment, held here, is cancelled with it.
	 */
	@Test
	@Timeout(120)
	void refusedCommand_leavesNoLimitToTheNextCommandOfTheConnection() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String lead = survey.lead(leader, sale, "CONTACTED");
		String appointment = survey.booked(sale, lead, SurveyApiTestSupport.startIn(24));

		try (Connection held = hold("select id from owner_leads where id = ? for update", visit.leadId())) {
			assertError(checklists.start(sale, visit.appointmentId(), null), 503, "CHANGE_IN_PROGRESS", null);
		}
		assertEquals("0 0", jdbc.queryForObject("select current_setting('lock_timeout') || ' '"
				+ " || current_setting('statement_timeout')", String.class));

		CompletableFuture<Result> sent;
		try (Connection held = hold("select id from survey_appointments where id = ? for update", appointment)) {
			sent = CompletableFuture.supplyAsync(() -> {
				try {
					return survey.moveTo(leader, lead, "ON_HOLD");
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
			});
			LockSupport.parkNanos(TimeUnit.SECONDS.toNanos(6));
			assertFalse(sent.isDone(), "a command of the leads has no limit");
		}
		assertEquals(200, sent.get(30, TimeUnit.SECONDS).status());
		assertEquals("CANCELLED", jdbc.queryForObject("select status from survey_appointments where id = ?", String.class,
				appointment));
	}

	@Test
	@Timeout(120)
	void upload_needsNoSecondConnection() throws Exception {
		MediaIntakeFixture.open(jdbc);
		byte[] bytes = MediaApiTestSupport.bytes(20_000, 462);
		String photo = media.created(sale, checklists.started(sale, checklists.visited(leader, sale).appointmentId()), bytes);

		assertEquals(202, media.put(sale, photo, bytes).status());
	}

	/** Holds the row on a connection of its own, until that is closed. */
	private Connection hold(String sql, String id) throws SQLException {
		Connection connection = DriverManager.getConnection(database.jdbcUrl(), database.container().getUsername(),
				database.container().getPassword());
		connection.setAutoCommit(false);
		try (PreparedStatement lock = connection.prepareStatement(sql)) {
			lock.setString(1, id);
			assertEquals(true, lock.executeQuery().next(), "there is no row to hold");
		}
		return connection;
	}
}
