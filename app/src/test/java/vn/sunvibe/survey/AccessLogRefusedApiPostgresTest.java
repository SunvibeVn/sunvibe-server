package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import vn.sunvibe.survey.ChecklistApiTestSupport.Visit;

/**
 * What five reads of personal data answer while the access log refuses their row: the general 500, nothing else in the
 * body, and no row. The same read then answers with the data and one row, which shows that the texts and bytes looked for
 * are the ones it carries. That each read writes a row: acquisition-owner-lead-queue BR-7, survey-schedule spec A-13,
 * survey-checklist spec A-10, survey-media spec A-6 (a thumbnail: the first in ten minutes). Needs Docker.
 */
class AccessLogRefusedApiPostgresTest extends MediaApiTestBase {

	private static final String LEAD_LOG = "owner_lead_access_logs";
	private static final String SURVEY_LOG = "survey_access_logs";
	private static final byte[] FULL = MediaApiTestSupport.bytes(5_000, 41);
	private static final byte[] PREVIEW = MediaApiTestSupport.bytes(2_000, 42);
	private static final byte[] THUMBNAIL = MediaApiTestSupport.bytes(500, 43);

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

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private MediaApiTestSupport media;
	private TestUser sale;
	private TestUser leader;

	@BeforeAll
	void setUp() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0371");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		media = new MediaApiTestSupport(checklists, jdbc);
		sale = survey.user("Refused Log Sale", "SALE");
		leader = survey.user("Refused Log Leader", "SALE_LEADER");
	}

	@AfterAll
	void tearDown() {
		survey.cleanUp();
	}

	@Test
	void leadDetail_accessLogRefused_answers500WithoutData() throws Exception {
		String leadId = survey.lead(leader, sale, "CONTACTED");
		Map<String, Object> lead = jdbc.queryForMap(
				"select contact_name, address_detail, phone_normalized from owner_leads where id = ?", leadId);

		assertAnswersOnlyWithItsRow(LEAD_LOG, leadId, SurveyApiTestSupport.LEADS + "/" + leadId,
				text(lead.get("contact_name")), text(lead.get("address_detail")), text(lead.get("phone_normalized")));
	}

	@Test
	void leadHistory_accessLogRefused_answers500WithoutData() throws Exception {
		String leadId = survey.lead(leader, sale, "CONTACTED");
		String path = SurveyApiTestSupport.LEADS + "/" + leadId + "/activities";
		Result note = survey.api().post(sale, path, Map.of("note", "The sister of the owner has the keys"));
		assertEquals(201, note.status(), note.rawBody());

		assertAnswersOnlyWithItsRow(LEAD_LOG, leadId, path, text("The sister of the owner has the keys"),
				text("Refused Log Sale"));
	}

	@Test
	void surveyBlock_accessLogRefused_answers500WithoutData() throws Exception {
		Visit visit = checklists.visited(leader, sale);

		assertAnswersOnlyWithItsRow(SURVEY_LOG, visit.leadId(),
				SurveyApiTestSupport.LEADS + "/" + visit.leadId() + "/survey", text(address(visit)),
				text("Met the owner"));
	}

	@Test
	void checklist_accessLogRefused_answers500WithoutData() throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String checklistId = checklists.started(sale, visit.appointmentId());
		checklists.saved(sale, checklistId, "identification",
				content -> content.put("generalNote", "The gate code is with the neighbour"));

		assertAnswersOnlyWithItsRow(SURVEY_LOG, visit.leadId(), ChecklistApiTestSupport.CHECKLISTS + "/" + checklistId,
				text("The gate code is with the neighbour"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"thumbnail", "preview", "full", "full?download=true"})
	void photoContent_accessLogRefused_answers500WithoutData(String variant) throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String checklistId = checklists.started(sale, visit.appointmentId());
		String photoId = media.readyWithVariants(store, checklistId, sale.userId(), FULL, PREVIEW, THUMBNAIL);
		byte[] image = switch (variant) {
			case "thumbnail" -> THUMBNAIL;
			case "preview" -> PREVIEW;
			default -> FULL;
		};

		assertAnswersOnlyWithItsRow(SURVEY_LOG, visit.leadId(),
				MediaApiTestSupport.MEDIA + "/" + photoId + "/content/" + variant, Arrays.copyOf(image, 16));
	}

	// ==================== helpers ====================

	private void assertAnswersOnlyWithItsRow(String logTable, String leadId, String path, byte[]... personal)
			throws Exception {
		int rows = rows(logTable, leadId);

		HttpResponse<byte[]> refused = whileRefusing(logTable, leadId, path);

		assertAll(
				() -> assertEquals(500, refused.statusCode()),
				() -> assertEquals(List.of(), foundIn(refused.body(), personal)),
				() -> assertGeneralError(refused),
				() -> assertEquals(rows, rows(logTable, leadId)));

		HttpResponse<byte[]> logged = get(path);
		assertEquals(200, logged.statusCode());
		assertEquals(personal.length, foundIn(logged.body(), personal).size(), "the answer carries what was looked for");
		assertEquals(rows + 1, rows(logTable, leadId));
	}

	/** The whole body is the general error, so no other part of the data is in it either. */
	private void assertGeneralError(HttpResponse<byte[]> answer) {
		assertEquals("application/json", answer.headers().firstValue("Content-Type").orElseThrow());
		assertTrue(answer.headers().firstValue("Content-Disposition").isEmpty(), "no file");
		JsonNode body = survey.api().json().readTree(answer.body());
		assertEquals(Set.of("code", "message", "errors", "correlationId"), Set.copyOf(body.propertyNames()));
		assertEquals("INTERNAL_ERROR", body.path("code").asString());
		assertEquals("Unexpected server error.", body.path("message").asString());
		assertEquals(0, body.path("errors").size());
	}

	/** Reads as the sale while the table refuses every row of the lead. */
	private HttpResponse<byte[]> whileRefusing(String logTable, String leadId, String path) throws Exception {
		jdbc.execute("create or replace function refuse_access_log() returns trigger language plpgsql as"
				+ " $$ begin raise exception 'Test double: the access log insert failed.'; end $$");
		try {
			jdbc.execute("create trigger refuse_access_log before insert on " + logTable + " for each row when"
					+ " (new.lead_id = '" + leadId + "') execute function refuse_access_log()");
			return get(path);
		} finally {
			jdbc.execute("drop function refuse_access_log() cascade");
		}
	}

	private HttpResponse<byte[]> get(String path) throws Exception {
		return survey.api().http().send(survey.api().request(sale, path).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());
	}

	private int rows(String logTable, String leadId) {
		return jdbc.queryForObject("select count(*) from " + logTable + " where lead_id = ?", Integer.class, leadId);
	}

	private String address(Visit visit) {
		return jdbc.queryForObject("select address_detail from owner_leads where id = ?", String.class, visit.leadId());
	}

	private static byte[] text(Object value) {
		return value.toString().getBytes(StandardCharsets.UTF_8);
	}

	/** Which of the values the answer holds, by their place; the bytes themselves stay out of the test report. */
	private static List<Integer> foundIn(byte[] answer, byte[]... values) {
		String all = readable(answer);
		return IntStream.range(0, values.length).filter(i -> all.contains(readable(values[i]))).boxed().toList();
	}

	/** One character per byte, so an image and a text are searched the same way. */
	private static String readable(byte[] body) {
		return new String(body, StandardCharsets.ISO_8859_1);
	}
}
