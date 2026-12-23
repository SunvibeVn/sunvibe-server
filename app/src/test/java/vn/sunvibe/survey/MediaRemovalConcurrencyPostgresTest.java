package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistApiTestSupport.Visit;
import vn.sunvibe.survey.MediaApiTestSupport.RawUpload;
import vn.sunvibe.survey.MediaApiTestSupport.Row;

/**
 * Removal against the content commit and other media commands (survey-media spec 5.4, 4.7; SM-11 race; plan Task A19):
 * in both orders one consistent outcome and no deadlock. Each order is forced: the commands queue behind the media-set
 * row the test holds ({@link MediaApiTestSupport#race}). Needs Docker.
 */
class MediaRemovalConcurrencyPostgresTest extends MediaApiTestBase {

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

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private MediaApiTestSupport media;
	private TestUser sale;
	private TestUser leader;
	private final ExecutorService pool = Executors.newFixedThreadPool(8);

	@BeforeAll
	void setUp() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0989");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		media = new MediaApiTestSupport(checklists, jdbc);
		sale = survey.user("Race Sale", "SALE");
		leader = survey.user("Race Leader", "SALE_LEADER");
	}

	@BeforeEach
	void openIntake() {
		MediaIntakeFixture.open(jdbc);
	}

	@AfterAll
	void tearDown() {
		pool.shutdownNow();
		MediaIntakeFixture.reset(jdbc);
		survey.cleanUp();
	}

	@Test
	void removalRacingCommit_bothOrdersInLoop_oneOutcomeNoDeadlock() throws Exception {
		String checklistId = draft();
		for (int round = 0; round < 4; round++) {
			byte[] bytes = MediaApiTestSupport.bytes(4000, 100 + round);
			String id = media.created(sale, checklistId, bytes);
			try (RawUpload upload = media.openUpload(sale, id, bytes.length, MediaApiTestSupport.digest(bytes))) {
				upload.send(Arrays.copyOf(bytes, bytes.length - 1));
				awaitStatus(id, "RECEIVING");
				Callable<String> commit = () -> {
					upload.send(Arrays.copyOfRange(bytes, bytes.length - 1, bytes.length));
					return upload.answer(20_000).get(":status");
				};
				Callable<String> remove = () -> String.valueOf(media.remove(sale, id, null).status());
				boolean commitFirst = round % 2 == 0;
				long versionBefore = media.setVersion(checklistId);
				List<String> answers = MediaApiTestSupport.race(MediaApiTestSupport.holdSet(dataSource, jdbc, checklistId),
						pool, commitFirst ? List.of(commit, remove) : List.of(remove, commit), 2);
				String commitStatus = answers.get(commitFirst ? 0 : 1);
				String removeStatus = answers.get(commitFirst ? 1 : 0);

				assertEquals("200", removeStatus, "round " + round);
				assertEquals(commitFirst ? "202" : "409", commitStatus, "round " + round);
				if (commitFirst) {
					assertEquals(versionBefore + 2, media.setVersion(checklistId), "one step per accepted command");
				}
			}
			Map<String, Object> row = media.row(id);
			assertNotNull(row.get("removed_at"), "round " + round);
			assertNotEquals("READY", row.get("status"), "round " + round);
		}
	}

	@Test
	void pgStatDeadlocks_unchanged() throws Exception {
		long before = deadlocks();
		String checklistId = draft();
		String secondSpace = media.withTwoSpaces(sale, checklistId);
		List<String> ids = new ArrayList<>();
		ids.add(media.insertPhoto(checklistId, sale.userId(), Row.READY, Instant.now().minus(Duration.ofMinutes(5)),
				MediaApiTestSupport.sha(MediaApiTestSupport.newKey()), secondSpace, "P102", "KITCHEN"));
		for (int i = 0; i < 12; i++) {
			ids.add(media.insertPhoto(checklistId, sale.userId(), i % 2 == 0 ? Row.READY : Row.PROCESSING,
					Instant.now().minus(Duration.ofMinutes(5)), MediaApiTestSupport.sha(MediaApiTestSupport.newKey())));
		}
		List<Callable<Result>> calls = new ArrayList<>();
		for (String id : ids) {
			calls.add(() -> media.remove(sale, id, null));
		}
		// first: the save gets the set row and then wants the photo of its space, which the removal after it removes too
		calls.add(0, media.takingOutTheSecondSpace(sale, checklistId));
		calls.add(2, () -> media.create(sale, checklistId, MediaApiTestSupport.exterior(
				MediaApiTestSupport.sha(MediaApiTestSupport.newKey()))));
		calls.add(() -> media.list(sale, checklistId, null));

		long versionBefore = media.setVersion(checklistId);
		List<Result> results = MediaApiTestSupport.race(MediaApiTestSupport.holdSet(dataSource, jdbc, checklistId), pool,
				calls, 8);
		for (Result result : results) {
			assertTrue(result.status() < 500, result.rawBody());
		}
		assertEquals(200, results.get(0).status(), results.get(0).rawBody());
		assertEquals(201, results.get(2).status(), results.get(2).rawBody());
		// one step each: the save (its photo), the create and the other twelve removals; the removal of the photo the
		// save took out finds it gone, whichever of the two comes first
		assertEquals(versionBefore + 14, media.setVersion(checklistId), "no lost update of the set");
		Thread.sleep(1500);
		assertEquals(before, deadlocks(), "no deadlock in PostgreSQL");
	}

	// ==================== helpers ====================

	private String draft() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		return checklists.started(sale, visit.appointmentId());
	}

	private long deadlocks() {
		return jdbc.queryForObject("select deadlocks from pg_stat_database where datname = current_database()",
				Long.class);
	}

	private void awaitStatus(String id, String status) throws InterruptedException {
		long until = System.nanoTime() + Duration.ofSeconds(10).toNanos();
		while (!status.equals(media.row(id).get("status")) && System.nanoTime() < until) {
			Thread.sleep(50);
		}
		assertEquals(status, media.row(id).get("status"));
	}
}
