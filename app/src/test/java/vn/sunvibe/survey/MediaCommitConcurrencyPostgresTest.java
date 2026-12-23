package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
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

/**
 * Concurrent content uploads on PostgreSQL (survey-media spec 4.4 step 2, 5.4; SM-9; plan Task A14): the conditional
 * claim lets one upload of a photo in, the other answers 409 MEDIA_UPLOAD_IN_PROGRESS, one source is stored, and
 * concurrent commits on one checklist never deadlock. The commands of a race all wait at once behind the media-set row the
 * test holds ({@link MediaApiTestSupport#race}). Needs Docker.
 */
class MediaCommitConcurrencyPostgresTest extends MediaApiTestBase {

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
	private final ExecutorService pool = Executors.newFixedThreadPool(6);

	@BeforeAll
	void setUp() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0977");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		media = new MediaApiTestSupport(checklists, jdbc);
		sale = survey.user("Commit Concurrency Sale", "SALE");
		leader = survey.user("Commit Concurrency Leader", "SALE_LEADER");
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
	void twoConcurrentPuts_one202One409InProgress_oneSource() throws Exception {
		String checklistId = draft();
		byte[] bytes = MediaApiTestSupport.bytes(256 * 1024, 70);
		String id = media.created(sale, checklistId, bytes);

		Result second;
		Map<String, String> first;
		try (RawUpload upload = media.openUpload(sale, id, bytes.length, MediaApiTestSupport.digest(bytes))) {
			upload.send(Arrays.copyOf(bytes, 1024));
			awaitStatus(id, "RECEIVING");
			second = media.put(sale, id, bytes);
			upload.send(Arrays.copyOfRange(bytes, 1024, bytes.length));
			first = upload.answer(30_000);
		}

		assertEquals("202", first.get(":status"), first.toString());
		assertEquals(409, second.status(), second.rawBody());
		assertEquals("MEDIA_UPLOAD_IN_PROGRESS", second.body().path("code").asString());
		assertEquals(1, sources(id));
	}

	@Test
	void parallelPutsOfOnePhoto_oneClaimWins() throws Exception {
		String checklistId = draft();
		byte[] bytes = MediaApiTestSupport.bytes(512 * 1024, 71);
		String id = media.created(sale, checklistId, bytes);

		Callable<Result> put = () -> media.put(sale, id, bytes);
		// both have read the photo as waiting for its content when the first of them claims it
		List<Result> results = MediaApiTestSupport.race(MediaApiTestSupport.holdSet(dataSource, jdbc, checklistId), pool,
				List.of(put, put), 2);

		assertEquals(202, results.get(0).status(), results.get(0).rawBody());
		assertEquals(409, results.get(1).status(), results.get(1).rawBody());
		assertEquals("MEDIA_UPLOAD_IN_PROGRESS", results.get(1).body().path("code").asString());
		assertEquals("PROCESSING", status(id));
		assertEquals(1, sources(id));
	}

	@Test
	void pgStatDeadlocks_unchanged() throws Exception {
		long before = deadlocks();
		String checklistId = draft();
		media.withTwoSpaces(sale, checklistId);
		List<RawUpload> uploads = new ArrayList<>();
		List<Callable<String>> commits = new ArrayList<>();
		List<String> statuses;
		try {
			for (int i = 0; i < 3; i++) {
				byte[] bytes = MediaApiTestSupport.bytes(128 * 1024, 80 + i);
				String id = media.created(sale, checklistId, bytes);
				RawUpload upload = media.openUpload(sale, id, bytes.length, MediaApiTestSupport.digest(bytes));
				uploads.add(upload);
				upload.send(Arrays.copyOf(bytes, bytes.length - 1));
				awaitStatus(id, "RECEIVING");
				if (i == 0) {
					// first: it gets the set row and then wants the photo the commit after it wants too
					commits.add(() -> String.valueOf(media.remove(sale, id, null).status()));
				}
				commits.add(() -> upload.send(Arrays.copyOfRange(bytes, bytes.length - 1, bytes.length))
						.answer(30_000).get(":status"));
			}
			// last: it wants G1 for itself and then the set row, a cycle with a commit that would take them the other way
			Callable<Result> save = media.takingOutTheSecondSpace(sale, checklistId);
			commits.add(() -> String.valueOf(save.call().status()));
			statuses = MediaApiTestSupport.race(MediaApiTestSupport.holdSet(dataSource, jdbc, checklistId), pool, commits,
					5);
		} finally {
			for (RawUpload upload : uploads) {
				upload.close();
			}
		}
		Thread.sleep(1_500);

		assertEquals(List.of("200", "409", "202", "202", "200"), statuses, "removal, its commit, two commits, the save");
		assertEquals(before, deadlocks());
	}

	// ==================== helpers ====================

	private String draft() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		return checklists.started(sale, visit.appointmentId());
	}

	private String status(String mediaId) {
		return jdbc.queryForObject("select status from survey_media where id = ?", String.class, mediaId);
	}

	private int sources(String mediaId) {
		return jdbc.queryForObject("select count(*) from survey_media where id = ? and source_storage_key is not"
				+ " null", Integer.class, mediaId);
	}

	private void awaitStatus(String mediaId, String expected) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
		while (!expected.equals(status(mediaId))) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError(mediaId + " never became " + expected);
			}
			Thread.sleep(20);
		}
	}

	private long deadlocks() {
		return jdbc.queryForObject("select deadlocks from pg_stat_database where datname = current_database()",
				Long.class);
	}
}
