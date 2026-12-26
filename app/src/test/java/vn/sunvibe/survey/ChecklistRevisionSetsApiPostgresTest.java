package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.survey.ChecklistApiTestSupport.set;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
import vn.sunvibe.HibernateStatementCounter;
import vn.sunvibe.HibernateStatementCounter.Measured;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistReviewApiSupport.Ready;

/**
 * The survey block and the checklist read of a visit with several revisions: each revision keeps its own photos, saves
 * and refused photos, in the revision's order, and the number of statements is the same for two and for four returned
 * revisions. Needs Docker.
 */
class ChecklistRevisionSetsApiPostgresTest extends MediaApiTestBase {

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
	private TestUser performer;
	private TestUser sale;
	private TestUser leader;

	@BeforeAll
	void setUp() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0810");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		review = new ChecklistReviewApiSupport(checklists, new MediaApiTestSupport(checklists, jdbc), store, jdbc);
		performer = survey.user("Sets Performer", "SALE");
		sale = survey.user("Sets Sale", "SALE");
		leader = survey.user("Sets Leader", "SALE_LEADER");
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

	/** survey-media spec 4.6: the count of a revision reads the photos it holds, its own and the carried ones. */
	@Test
	void surveyBlock_eachRevisionCountsItsOwnPhotos_newestFirst() throws Exception {
		Visited visited = returned(3);
		List<String> ids = visited.revisions();
		List<String> photos = visited.first().photos();
		// the first holds all of its own; the second keeps the exterior and its own kitchen; the third misses the exterior
		drop(ids.get(1), photos.get(1), photos.get(2), photos.get(3));
		drop(ids.get(2), photos.get(0), photos.get(2));
		drop(ids.get(3), photos.toArray(String[]::new));

		for (TestUser viewer : List.of(sale, leader)) {
			assertEquals(List.of(ids.get(3) + "/4", ids.get(2) + "/1", ids.get(1) + "/2", ids.get(0) + "/0"),
					counts(viewer, visited), "a revision and its missing items");
			for (String id : ids) {
				JsonNode missing = checklists.readOk(viewer, id).body().path("readiness").path("missing");
				assertTrue(counts(viewer, visited).contains(id + "/" + missing.size()), id + ": " + missing);
			}
		}
	}

	/** survey-media A-1: without a set row the photos are not available while uploads are off, else none are there. */
	@Test
	void surveyBlock_revisionWithoutSetRow_countsAsItsOwnRead() throws Exception {
		Visited visited = returned(2);
		List<String> ids = visited.revisions();
		assertEquals(List.of(ids.get(2) + "/0", ids.get(1) + "/0", ids.get(0) + "/0"), counts(sale, visited));
		// it keeps its carried photos selected
		for (String table : List.of("survey_media_jobs", "survey_media_variants")) {
			jdbc.update("delete from " + table + " where media_id in (select id from survey_media where checklist_id = ?)",
					visited.newest());
		}
		jdbc.update("delete from survey_media where checklist_id = ?", visited.newest());
		assertEquals(1, jdbc.update("delete from survey_media_sets where checklist_id = ?", visited.newest()));

		assertEquals(List.of(ids.get(2) + "/4", ids.get(1) + "/0", ids.get(0) + "/0"), counts(sale, visited));

		switches.uploads(false);
		assertEquals(List.of(ids.get(2) + "/1", ids.get(1) + "/0", ids.get(0) + "/0"), counts(sale, visited));
	}

	/** survey-checklist spec 4.6: the corrections of the visit up to this revision, by revision, then as saved. */
	@Test
	void checklistRead_correctionsAndRefusals_ofEveryEarlierRevision() throws Exception {
		Visited visited = returned(3);
		List<String> ids = visited.revisions();
		// the second revision's save gets the oldest time: the revision comes before the time
		jdbc.update("update survey_checklist_saves set saved_at = saved_at - interval '30 days' where checklist_id = ?",
				ids.get(1));

		for (TestUser viewer : List.of(sale, leader)) {
			assertEquals(List.of("Again 1a", "Again 1b", "Again 2a", "Again 2b", "Again 3a", "Again 3b"),
					reasons(checklists.readOk(viewer, ids.get(3)).body()));
			assertEquals(List.of("Again 1a", "Again 1b", "Again 2a", "Again 2b"),
					reasons(checklists.readOk(viewer, ids.get(1)).body()));
			assertEquals(List.of("Again 1a", "Again 1b"), reasons(checklists.readOk(viewer, ids.get(0)).body()));
		}

		// every earlier refusal of the same content, newest decision first
		String last = kitchen(visited, ids.get(3));
		for (String refused : visited.refused()) {
			jdbc.update("update survey_media set source_sha256 = (select source_sha256 from survey_media where id = ?)"
					+ " where id = ?", last, refused);
		}
		review.submitted(sale, ids.get(3));
		for (TestUser viewer : List.of(sale, leader)) {
			assertEquals(List.of(ids.get(2) + "/" + visited.refused().get(2), ids.get(1) + "/" + visited.refused().get(1),
					ids.get(0) + "/" + visited.refused().get(0)), sameContent(viewer, ids.get(3), last));
		}
	}

	@Test
	void revisionsOfAVisit_sameStatementsForTwoAndForFour() throws Exception {
		Visited two = returned(2);
		Visited four = returned(4);

		for (TestUser viewer : List.of(sale, leader)) {
			sameStatements("survey block", () -> counts(viewer, two), () -> counts(viewer, four));
			sameStatements("read of a draft", () -> checklists.readOk(viewer, two.newest()),
					() -> checklists.readOk(viewer, four.newest()));
		}
		review.submitted(sale, two.newest());
		review.submitted(sale, four.newest());
		for (TestUser viewer : List.of(sale, leader)) {
			sameStatements("read of a submitted revision", () -> checklists.readOk(viewer, two.newest()),
					() -> checklists.readOk(viewer, four.newest()));
		}
	}

	// ==================== helpers ====================

	/** The revisions of one visit, the last a DRAFT, and the photo refused in each returned one. */
	private record Visited(Ready first, List<String> revisions, List<String> refused) {

		String newest() {
			return revisions.getLast();
		}
	}

	/**
	 * A visit with this many returned revisions and the draft after them. The assignee took the first one over, corrects
	 * the area twice in each, and a kitchen photo of each is refused.
	 */
	private Visited returned(int rounds) throws Exception {
		Ready first = review.ready(leader, performer);
		checklists.reassign(leader, first.leadId(), sale);
		assertEquals(201, checklists.takeOver(sale, first.checklistId(), first.visit()).status());
		Visited visited = new Visited(first, new ArrayList<>(List.of(first.checklistId())), new ArrayList<>());
		for (int round = 1; round <= rounds; round++) {
			String id = visited.newest();
			correct(visited, id, "Again " + round + "a", 100 + round);
			correct(visited, id, "Again " + round + "b", 200 + round);
			String photo = kitchen(visited, id);
			visited.refused().add(photo);
			review.submitted(sale, id);
			returnedWithMark(id, photo);
			visited.revisions().add(revised(id));
		}
		return visited;
	}

	private void correct(Visited visited, String checklistId, String reason, int area) throws Exception {
		checklists.saved(sale, checklistId, "dimensions", ChecklistApiTestSupport.correction(reason,
				visited.first().visit().arrivalDate(), "Owner confirmed"), c -> set(c, "spaces.0.area",
				checklists.sourced(new BigDecimal(area), "MEASURED")));
	}

	private String kitchen(Visited visited, String checklistId) {
		return review.photo(sale, checklistId, visited.first().spaceId(), "A1", "KITCHEN");
	}

	private void returnedWithMark(String checklistId, String mediaId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("expectedVersion", review.version(checklistId));
		body.put("outcome", "NEEDS_CHANGES");
		body.put("needsChangesKind", "DOCUMENTS_ONLY");
		body.put("reason", "Bring a sharper kitchen photo");
		body.put("rejectedEvidence", List.of(Map.of("mediaId", mediaId, "reason", "Blurred")));
		SurveyApiTestSupport.ok(checklists.api().post(leader, ChecklistReviewApiSupport.CHECKLISTS + "/" + checklistId
				+ "/decision", body));
	}

	private String revised(String checklistId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("intake", null);
		Result answer = checklists.api().post(sale, ChecklistReviewApiSupport.CHECKLISTS + "/" + checklistId
				+ "/revisions", body);
		assertEquals(201, answer.status(), answer.rawBody());
		return answer.body().path("checklist").path("id").asString();
	}

	/** The revision no longer holds these carried photos. */
	private void drop(String checklistId, String... mediaIds) {
		for (String mediaId : mediaIds) {
			assertEquals(1, jdbc.update("delete from survey_checklist_media_selections where checklist_id = ?"
					+ " and media_id = ?", checklistId, mediaId));
		}
	}

	/** The revisions of the visit in the block, as {@code id/missingCount}. */
	private List<String> counts(TestUser viewer, Visited visited) throws Exception {
		Result block = survey.api().get(viewer, SurveyApiTestSupport.LEADS + "/" + visited.first().leadId() + "/survey");
		assertEquals(200, block.status(), block.rawBody());
		List<String> counts = new ArrayList<>();
		SurveyApiTestSupport.appointmentOf(block.body(), visited.first().visit().appointmentId()).path("checklists")
				.forEach(item -> counts.add(item.path("id").asString() + "/" + item.path("missingCount").asInt()));
		assertEquals(visited.revisions().size(), counts.size(), block.rawBody());
		return counts;
	}

	private static List<String> reasons(JsonNode checklist) {
		List<String> reasons = new ArrayList<>();
		checklist.path("corrections").forEach(correction -> reasons.add(correction.path("reason").asString()));
		return reasons;
	}

	private List<String> sameContent(TestUser viewer, String checklistId, String mediaId) throws Exception {
		List<String> refused = new ArrayList<>();
		for (JsonNode entry : checklists.readOk(viewer, checklistId).body().path("submission").path("evidence")) {
			if (mediaId.equals(entry.path("mediaId").asString())) {
				entry.path("refusedSameContent").forEach(item -> refused.add(item.path("checklistId").asString() + "/"
						+ item.path("mediaId").asString()));
			}
		}
		return refused;
	}

	/** The statements of both requests, each sent once before it is counted. */
	private static void sameStatements(String what, HibernateStatementCounter.Work small,
			HibernateStatementCounter.Work large) throws Exception {
		small.run();
		large.run();
		Measured ofSmall = HibernateStatementCounter.ofRequests(small);
		Measured ofLarge = HibernateStatementCounter.ofRequests(large);
		assertTrue(ofSmall.statements() > 0, "the request's statements are counted");
		assertEquals(ofSmall.statements(), ofLarge.statements(), what);
	}
}
