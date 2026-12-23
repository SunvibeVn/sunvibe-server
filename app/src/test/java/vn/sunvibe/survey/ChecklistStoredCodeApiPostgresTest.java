package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static vn.sunvibe.survey.ChecklistApiTestSupport.set;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistReviewApiSupport.Ready;

/**
 * SV-445: a stored space code is read, submitted, reviewed and copied into a new revision as it stands, and another group
 * is saved beside it, whatever a code must hold when it is typed. Needs Docker.
 */
class ChecklistStoredCodeApiPostgresTest extends MediaApiTestBase {

	/** A code without a letter or digit. */
	private static final String REFUSED = "-";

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
	private TestUser sale;
	private TestUser leader;

	@BeforeAll
	void setUp() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0995");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		review = new ChecklistReviewApiSupport(checklists, new MediaApiTestSupport(checklists, jdbc), store, jdbc);
		sale = survey.user("Stored Code Sale", "SALE");
		leader = survey.user("Stored Code Leader", "SALE_LEADER");
	}

	@BeforeEach
	void open() {
		MediaIntakeFixture.open(jdbc);
		switches.submission(true);
	}

	@AfterEach
	void reset() {
		store.reset();
		switches.reset();
	}

	@AfterAll
	void tearDown() {
		MediaIntakeFixture.reset(jdbc);
		survey.cleanUp();
	}

	// ==================== what goes on as before ====================

	@Test
	void read_storedCode_isShownAsStored() throws Exception {
		Ready draft = draft(REFUSED);

		assertEquals(REFUSED, code(checklists.readOk(sale, draft.checklistId()).body(), 0));
	}

	@Test
	void saveOfAnotherGroup_storedCode_isWritten() throws Exception {
		Ready draft = draft(REFUSED);

		JsonNode saved = checklists.saved(sale, draft.checklistId(), "parts",
				c -> set(c, "accessRoute", checklists.value("The other alley")));

		assertEquals("The other alley", saved.path("groups").path("parts").path("content").path("accessRoute")
				.path("value").asString());
		assertEquals(REFUSED, code(saved, 0));
	}

	@Test
	void submit_storedCode_isFrozenAsStored() throws Exception {
		Ready draft = draft(REFUSED);

		review.submitted(sale, draft.checklistId());

		assertEquals("SUBMITTED", jdbc.queryForObject("select status from survey_checklists where id = ?", String.class,
				draft.checklistId()));
		assertEquals(REFUSED, code(checklists.readOk(leader, draft.checklistId()).body(), 0));
	}

	@Test
	void review_storedCode_isPassed() throws Exception {
		Ready draft = draft(REFUSED);
		review.submitted(sale, draft.checklistId());

		review.passed(leader, draft.checklistId());

		assertEquals("PASSED", jdbc.queryForObject("select outcome from survey_checklist_decisions where checklist_id"
				+ " = ?", String.class, draft.checklistId()));
	}

	@Test
	void newRevision_storedCode_isCopiedAsStored() throws Exception {
		assertEquals(REFUSED, code(checklists.readOk(sale, revisionOf(draft(REFUSED))).body(), 0));
	}

	// ==================== helpers ====================

	/** A draft ready to submit whose one space holds the code, written as an earlier rule let it in. */
	private Ready draft(String code) throws Exception {
		Ready ready = review.ready(leader, sale);
		store(ready.checklistId(), code);
		return ready;
	}

	private void store(String checklistId, String code) {
		String where = " where checklist_id = ? and group_key = 'IDENTIFICATION'";
		String before = jdbc.queryForObject("select content from survey_checklist_groups" + where, String.class,
				checklistId);
		String after = before.replaceAll("\"code\"\\s*:\\s*\"A1\"", "\"code\":\"" + code + "\"");
		assertNotEquals(before, after, "the fixture's code is A1");
		jdbc.update("update survey_checklist_groups set content = ?" + where, after, checklistId);
	}

	/** The new revision after the reviewer returned this one for documents. */
	private String revisionOf(Ready draft) throws Exception {
		review.submitted(sale, draft.checklistId());
		review.needsChanges(leader, draft.checklistId(), "DOCUMENTS_ONLY");
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("intake", null);
		Result started = checklists.api().post(sale, ChecklistReviewApiSupport.CHECKLISTS + "/" + draft.checklistId()
				+ "/revisions", body);
		assertEquals(201, started.status(), started.rawBody());
		return started.body().path("checklist").path("id").asString();
	}

	private static String code(JsonNode checklist, int space) {
		return checklist.path("groups").path("identification").path("content").path("spaces").path(space).path("code")
				.asString();
	}
}
