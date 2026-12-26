package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.MediaApiTestSupport.RawUpload;

/**
 * SV-474: the commit of a photo upload fails for the server and nobody can say whether the database stored it, so the
 * received file stays with a photo that is stored. The claim that can be given back proves that this one is not, and its
 * file goes at once (SV-488). Needs Docker.
 */
@Import(MediaCommitAnswerLostPostgresTest.LostAnswers.class)
class MediaCommitAnswerLostPostgresTest extends MediaApiTestBase {

	private static final byte[] PHOTO = MediaApiTestSupport.bytes(40_000, 474);

	/** The next commit reaches the database, and its answer does not come back. */
	private static final AtomicBoolean LOSE_NEXT_ANSWER = new AtomicBoolean();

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

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private MediaApiTestSupport media;
	private TestUser sale;
	private TestUser leader;

	@BeforeAll
	void setUp() throws Exception {
		survey = new SurveyApiTestSupport(new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator), jdbc, "0890");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		media = new MediaApiTestSupport(checklists, jdbc);
		sale = survey.user("Lost Sale", "SALE");
		leader = survey.user("Lost Leader", "SALE_LEADER");
		MediaIntakeFixture.open(jdbc);
	}

	@AfterAll
	void tearDown() {
		LOSE_NEXT_ANSWER.set(false);
		MediaIntakeFixture.reset(jdbc);
		survey.cleanUp();
	}

	@Test
	void commitStored_answerLost_thePhotoKeepsItsFile() throws Exception {
		String photo = photo();

		try (RawUpload upload = claimed(photo)) {
			LOSE_NEXT_ANSWER.set(true);
			upload.send(Arrays.copyOfRange(PHOTO, 1_000, PHOTO.length));
			assertEquals("500", upload.answer(20_000).get(":status"));
		}

		Map<String, Object> stored = media.row(photo);
		assertEquals("PROCESSING", stored.get("status"));
		assertTrue(MediaApiTestSupport.objectExists(Bucket.QUARANTINE, (String) stored.get("source_storage_key")),
				"the photo has its file");
		assertEquals(202, media.put(sale, photo, PHOTO).status());
		assertEquals(1, media.jobs(photo).size());
	}

	/** The same failure for the server; this time nothing is stored, and the photo takes its file again at once. */
	@Test
	void commitNotStored_theFileOfTheAttemptGoes_andIsTakenAgain() throws Exception {
		String photo = photo();
		String attempt;
		jdbc.execute("create function refuse_photo_commit() returns trigger language plpgsql as $$ begin"
				+ " raise exception 'refused'; end $$");
		jdbc.execute("create constraint trigger refuse_photo_commit after insert on survey_media_jobs"
				+ " deferrable initially deferred for each row execute function refuse_photo_commit()");
		try (RawUpload upload = claimed(photo)) {
			attempt = (String) media.row(photo).get("receive_key");
			upload.send(Arrays.copyOfRange(PHOTO, 1_000, PHOTO.length));
			assertEquals("500", upload.answer(20_000).get(":status"));
		} finally {
			jdbc.execute("drop trigger refuse_photo_commit on survey_media_jobs");
			jdbc.execute("drop function refuse_photo_commit()");
		}

		assertFalse(MediaApiTestSupport.objectExists(Bucket.QUARANTINE, attempt), "no photo names it");
		assertEquals("AWAITING_CONTENT", media.row(photo).get("status"));
		assertNull(media.row(photo).get("receive_token"));
		assertEquals(202, media.put(sale, photo, PHOTO).status());
	}

	private String photo() throws Exception {
		return media.created(sale, checklists.started(sale, checklists.visited(leader, sale).appointmentId()), PHOTO);
	}

	/** The upload has its claim, and the server waits for the rest of the file; its next commit is the photo's own. */
	private RawUpload claimed(String photo) throws Exception {
		RawUpload upload = media.openUpload(sale, photo, PHOTO.length, MediaApiTestSupport.digest(PHOTO));
		upload.send(Arrays.copyOf(PHOTO, 1_000));
		long end = System.nanoTime() + 20_000_000_000L;
		while (!"RECEIVING".equals(media.row(photo).get("status"))) {
			assertTrue(System.nanoTime() < end, "the photo is not claimed");
			Thread.sleep(20);
		}
		return upload;
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class LostAnswers {

		@Bean
		static BeanPostProcessor connectionsThatLoseAnAnswer() {
			return new BeanPostProcessor() {
				@Override
				public Object postProcessAfterInitialization(Object bean, String name) {
					return bean instanceof DataSource dataSource ? new DelegatingDataSource(dataSource) {
						@Override
						public Connection getConnection() throws SQLException {
							return losing(super.getConnection());
						}
					} : bean;
				}
			};
		}

		private static Connection losing(Connection connection) {
			return (Connection) Proxy.newProxyInstance(LostAnswers.class.getClassLoader(), new Class<?>[] {Connection.class},
					(proxy, method, arguments) -> {
						Object result;
						try {
							result = method.invoke(connection, arguments);
						} catch (InvocationTargetException e) {
							throw e.getCause();
						}
						if ("commit".equals(method.getName()) && LOSE_NEXT_ANSWER.getAndSet(false)) {
							throw new SQLException("The connection is gone.", "08006");
						}
						return result;
					});
		}
	}
}
