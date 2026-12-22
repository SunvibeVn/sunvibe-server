package vn.sunvibe.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.property.ListingPhotoHealthFixture;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The pause of listing photos is not survey's (ADR-013 decision 2; listing-publish E06-S13 spec 3.7, S13-AC-15, plan
 * P10): with listing's row paused a survey photo is recorded and its bytes are taken. In the context where survey takes
 * uploads; the other direction is {@code ListingPhotoIntakePausedApiPostgresTest}. Needs Docker.
 */
class SurveyUploadWhileListingPausedApiPostgresTest extends MediaApiTestBase {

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
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0859");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		media = new MediaApiTestSupport(checklists, jdbc);
		sale = survey.user("Two Rows Sale", "SALE");
		leader = survey.user("Two Rows Leader", "SALE_LEADER");
		MediaIntakeFixture.open(jdbc);
	}

	@AfterAll
	void tearDown() {
		ListingPhotoHealthFixture.reset(jdbc);
		MediaIntakeFixture.reset(jdbc);
		survey.cleanUp();
	}

	@Test
	void upload_listingPaused_surveyAccepts() throws Exception {
		ListingPhotoHealthFixture.pause(jdbc, PhotoPauseReason.STORE);
		String checklistId = checklists.started(sale, checklists.visited(leader, sale).appointmentId());
		byte[] bytes = MediaApiTestSupport.bytes(1_500, 58);

		String mediaId = media.created(sale, checklistId, bytes);
		Result received = media.put(sale, mediaId, bytes);

		assertEquals(202, received.status(), received.rawBody());
		assertEquals("PROCESSING", media.row(mediaId).get("status"));
		assertEquals("STORE", jdbc.queryForObject("select pause_reason from listing_media_health where id = 1",
				String.class));
	}
}
