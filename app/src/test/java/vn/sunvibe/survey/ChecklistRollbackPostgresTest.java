package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static vn.sunvibe.survey.ChecklistApiTestSupport.set;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.integration.AcquisitionSurveyLeadAdapter;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistApiTestSupport.Visit;
import vn.sunvibe.survey.ChecklistReviewApiSupport.Ready;
import vn.sunvibe.survey.core.application.shared.external.lead.SurveyLeadPort;

/**
 * A checklist command is one transaction (survey-checklist spec 5.5): when its History insert, the last write (only a
 * decision logs its access after it), fails, nothing of the command stays. The double delegates to the real port, then
 * throws, only for the lead the test names. The commands of a submitted record and its photos are checked against the
 * lead's checklist and photo rows, and each runs once more without the failure, so a refusal for another reason cannot
 * pass for a rollback (SV-254). Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false",
			MediaApiTestBase.STORE,
			ChecklistRollbackPostgresTest.OWN_STORE_ROOT,
			MediaApiTestBase.SPOOL_DIR,
			MediaApiTestBase.NO_BACKGROUND_SWEEP,
			MediaApiTestBase.NO_BACKGROUND_SWEEP_INTERVAL,
			MediaApiTestBase.NO_BACKGROUND_PROBES,
			MediaApiTestBase.NO_BACKGROUND_DELETION,
			MediaApiTestBase.NO_BACKGROUND_LISTING })
@ActiveProfiles("test")
@Import({ PostgresContainerConfig.class, MediaTestSwitches.Config.class,
		ChecklistRollbackPostgresTest.FailingDoubles.class })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
// The doubles make a context (and a database on the shared server) no other class reuses: close it after the class so
// the cached contexts of the suite fit in the test JVM
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ChecklistRollbackPostgresTest {

	/**
	 * A folder of its own, emptied with the shared one ({@code MediaTestStoreReset}): this context has its own database,
	 * so in the shared store its photos would be files without a row and could stop the orphan deletion of other tests.
	 */
	static final String OWN_STORE_ROOT = "app.survey.media.local.root=${media.test.dir:${java.io.tmpdir}}"
			+ "/sunvibe-media-api-test/rollback-store";

	/**
	 * The tables that hold a lead's checklists and photos, with the condition that picks the lead's rows. The security
	 * events are not here: a refusal writes them in a transaction of its own, on purpose.
	 */
	private static final Map<String, String> LEAD_ROWS = leadRows();

	private static final String RECORD = PortMethods.named(SurveyLeadPort.class, "recordChecklistActivity");
	/** The lead move of a decision, which writes the History with it. */
	private static final String LEAD_APPLY = PortMethods.named(SurveyLeadPort.class, "apply");

	/** The lead whose checklist History insert fails after the real insert. */
	static final AtomicReference<String> FAILING_LEAD = new AtomicReference<>();

	/** The port method that writes the command's History: a decision writes it with the lead's move. */
	static final AtomicReference<String> FAILING_METHOD = new AtomicReference<>(RECORD);

	@TestConfiguration
	static class FailingDoubles {

		@Bean
		@Primary
		SurveyLeadPort failingChecklistActivity(AcquisitionSurveyLeadAdapter real) {
			return (SurveyLeadPort) Proxy.newProxyInstance(getClass().getClassLoader(),
					new Class<?>[] { SurveyLeadPort.class }, (proxy, method, args) -> {
						Object answer = invoke(real, method, args);
						if (method.getName().equals(FAILING_METHOD.get())
								&& args[0].equals(FAILING_LEAD.get())) {
							throw new IllegalStateException("Test double: the History insert failed.");
						}
						return answer;
					});
		}

		private static Object invoke(Object target, Method method, Object[] args) throws Throwable {
			try {
				return method.invoke(target, args);
			} catch (InvocationTargetException e) {
				throw e.getCause();
			}
		}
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
	private MediaTestStore store;

	@Autowired
	private MediaTestSwitches switches;

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private ChecklistReviewApiSupport review;
	private MediaApiTestSupport media;
	private TestUser sale;
	private TestUser otherSale;
	private TestUser leader;

	@BeforeAll
	void setUp() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0969");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		media = new MediaApiTestSupport(checklists, jdbc);
		review = new ChecklistReviewApiSupport(checklists, media, store, jdbc);
		sale = survey.user("Checklist Rollback Sale", "SALE");
		otherSale = survey.user("Checklist Rollback Other Sale", "SALE");
		leader = survey.user("Checklist Rollback Leader", "SALE_LEADER");
	}

	@BeforeEach
	void open() {
		MediaIntakeFixture.open(jdbc);
		switches.submission(true);
	}

	@AfterEach
	void stopFailing() {
		FAILING_LEAD.set(null);
		FAILING_METHOD.set(RECORD);
		store.reset();
		switches.reset();
	}

	@AfterAll
	void tearDown() {
		MediaIntakeFixture.reset(jdbc);
		survey.cleanUp();
	}

	@Test
	void start_historyInsertFails_leavesNoChecklistRowAndNoAccessLogRow() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		int logs = checklists.accessLogs(visit.leadId()).size();
		int history = historyRows(visit.leadId());
		FAILING_LEAD.set(visit.leadId());

		Result result = checklists.start(sale, visit.appointmentId(), null);

		assertEquals(500, result.status(), result.rawBody());
		assertEquals("INTERNAL_ERROR", result.body().path("code").asString());
		assertEquals(0, checklists.rows("select count(*) from survey_checklists where lead_id = ?", visit.leadId()));
		assertEquals(0, checklists.rows("select count(*) from survey_checklist_groups g join survey_checklists c on "
				+ "c.id = g.checklist_id where c.lead_id = ?", visit.leadId()));
		assertEquals(0, checklists.rows("select count(*) from survey_checklist_takeovers t join survey_checklists c on "
				+ "c.id = t.checklist_id where c.lead_id = ?", visit.leadId()));
		assertEquals(logs, checklists.accessLogs(visit.leadId()).size());
		assertEquals(history, historyRows(visit.leadId()));
	}

	@Test
	void save_historyInsertFails_keepsTheGroupVersionAndWritesNoSaveRow() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String id = checklists.started(sale, visit.appointmentId());
		String spaceId = checklists.newId();
		checklists.saved(sale, id, "identification", c -> c.setAll(checklists.identification("WHOLE",
				checklists.space(spaceId, "P101"))));
		int saves = checklists.rows("select count(*) from survey_checklist_saves where checklist_id = ?", id);
		int logs = checklists.accessLogs(visit.leadId()).size();
		FAILING_LEAD.set(visit.leadId());

		Result result = checklists.save(sale, id, "parts", c -> set(c, "accessRoute", checklists.value("Alley")));

		assertEquals(500, result.status(), result.rawBody());
		assertEquals(0L, jdbc.queryForObject("select version from survey_checklist_groups where checklist_id = ? and "
				+ "group_key = 'PARTS'", Long.class, id));
		assertEquals(saves, checklists.rows("select count(*) from survey_checklist_saves where checklist_id = ?", id));
		assertEquals(logs + 1, checklists.accessLogs(visit.leadId()).size(), "only the read before the save");
	}

	@Test
	void submit_historyInsertFails_keepsTheDraftAndNoSubmission() throws Exception {
		Ready ready = review.ready(leader, sale);

		assertNothingStays(ready.leadId(), 200, List.of("survey_checklists", "survey_checklist_submissions",
				"survey_checklist_evidence", "owner_lead_activities"), () -> review.submit(sale, ready.checklistId()));
	}

	/** The decision is the one command here that also moves the lead: that write, of the other module, goes too. */
	@Test
	void decide_historyInsertFails_keepsTheRecordSubmittedAndTheLeadUnmoved() throws Exception {
		Ready ready = review.ready(leader, sale);
		review.submitted(sale, ready.checklistId());
		FAILING_METHOD.set(LEAD_APPLY);

		assertNothingStays(ready.leadId(), 200, List.of("survey_checklists", "survey_checklist_decisions",
				"owner_leads", "owner_lead_activities"), () -> review.decide(leader, ready.checklistId(), "PASSED"));

		assertEquals("QUALIFIED", survey.leadStatus(ready.leadId()), "the second run, without the failure");
	}

	@Test
	void takeOver_historyInsertFails_keepsTheHolderAndTheirOpenUpload() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String id = checklists.started(sale, visit.appointmentId());
		byte[] bytes = MediaApiTestSupport.bytes(1500, 7);
		Result upload = media.create(sale, id, MediaApiTestSupport.body(MediaApiTestSupport.newKey(), null,
				"EXTERIOR_ACCESS", null, (long) bytes.length, MediaApiTestSupport.sha(bytes)));
		assertEquals(201, upload.status(), upload.rawBody());
		checklists.reassign(leader, visit.leadId(), otherSale);

		assertNothingStays(visit.leadId(), 201, List.of("survey_checklists", "survey_checklist_takeovers",
				"survey_media", "survey_media_sets", "owner_lead_activities"),
				() -> checklists.takeOver(otherSale, id, visit));
	}

	@Test
	void revision_historyInsertFails_leavesNoNextRecordGroupsOrCarriedPhotos() throws Exception {
		Ready ready = returnedForDocuments();

		assertNothingStays(ready.leadId(), 201, List.of("survey_checklists", "survey_checklist_groups",
				"survey_checklist_media_selections", "survey_media_sets", "owner_lead_activities"),
				() -> revise(ready.checklistId()));
	}

	@Test
	void deselection_historyInsertFails_keepsTheCarriedPhotoSelected() throws Exception {
		Ready ready = returnedForDocuments();
		Result revised = revise(ready.checklistId());
		assertEquals(201, revised.status(), revised.rawBody());
		String next = revised.body().path("checklist").path("id").asString();
		Map<String, Object> noCorrection = new LinkedHashMap<>();
		noCorrection.put("correction", null);

		assertNothingStays(ready.leadId(), 200, List.of("survey_checklist_media_selections", "survey_media_sets",
				"owner_lead_activities"), () -> checklists.api().post(sale, ChecklistReviewApiSupport.CHECKLISTS + "/"
				+ next + "/media/" + ready.photos().get(0) + "/deselection", noCorrection));
	}

	// ==================== helpers ====================

	/**
	 * With the failure the command answers 500 and leaves every row of the lead as it was; without it the same command
	 * succeeds and changes the named tables, so each of them was at stake.
	 */
	private void assertNothingStays(String leadId, int successStatus, List<String> written, Callable<Result> command)
			throws Exception {
		Map<String, List<String>> before = rowsOf(leadId);
		FAILING_LEAD.set(leadId);

		Result failed = command.call();

		assertEquals(500, failed.status(), failed.rawBody());
		assertEquals("INTERNAL_ERROR", failed.body().path("code").asString());
		Map<String, List<String>> after = rowsOf(leadId);
		LEAD_ROWS.keySet().forEach(table -> assertEquals(before.get(table), after.get(table), table));

		FAILING_LEAD.set(null);
		Result done = command.call();
		assertEquals(successStatus, done.status(), done.rawBody());
		Map<String, List<String>> changed = rowsOf(leadId);
		written.forEach(table -> assertNotEquals(before.get(table), changed.get(table), table));
	}

	private Map<String, List<String>> rowsOf(String leadId) {
		Map<String, List<String>> rows = new LinkedHashMap<>();
		LEAD_ROWS.forEach((table, condition) -> rows.put(table, jdbc.queryForList("select t::text from " + table
				+ " t where " + condition + " order by 1", String.class, leadId)));
		return rows;
	}

	private static Map<String, String> leadRows() {
		Map<String, String> tables = new LinkedHashMap<>();
		tables.put("owner_leads", "t.id = ?");
		for (String table : List.of("owner_lead_activities", "survey_appointments", "survey_access_logs",
				"survey_checklists")) {
			tables.put(table, "t.lead_id = ?");
		}
		for (String table : List.of("survey_checklist_groups", "survey_checklist_saves", "survey_checklist_takeovers",
				"survey_checklist_submissions", "survey_checklist_evidence", "survey_checklist_decisions",
				"survey_checklist_evidence_rejections", "survey_checklist_requalifications",
				"survey_checklist_media_selections", "survey_media_sets", "survey_media")) {
			tables.put(table, "t.checklist_id in (select c.id from survey_checklists c where c.lead_id = ?)");
		}
		for (String table : List.of("survey_media_variants", "survey_media_jobs")) {
			tables.put(table, "t.media_id in (select m.id from survey_media m join survey_checklists c"
					+ " on c.id = m.checklist_id where c.lead_id = ?)");
		}
		return tables;
	}

	private Ready returnedForDocuments() throws Exception {
		Ready ready = review.ready(leader, sale);
		review.submitted(sale, ready.checklistId());
		review.needsChanges(leader, ready.checklistId(), "DOCUMENTS_ONLY");
		return ready;
	}

	private Result revise(String checklistId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("intake", null);
		return checklists.api().post(sale, ChecklistReviewApiSupport.CHECKLISTS + "/" + checklistId + "/revisions",
				body);
	}

	private int historyRows(String leadId) {
		return checklists.rows("select count(*) from owner_lead_activities where lead_id = ?", leadId);
	}
}
