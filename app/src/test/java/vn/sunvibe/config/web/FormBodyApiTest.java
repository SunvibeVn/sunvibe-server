package vn.sunvibe.config.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.RawHttp;
import vn.sunvibe.RawHttp.Answer;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * An operation that takes a JSON body refuses a form with 415, whatever the form holds, and an operation without a body
 * does not look at the content type. Real HTTP. The annotations of {@code SecurityErrorBodyApiTest}, so its context is
 * reused.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
class FormBodyApiTest {

	private static final String LOGIN = "/api/v1/auth/login";
	private static final String FORM = "Content-Type: application/x-www-form-urlencoded";
	private static final String ORIGIN = "Origin: http://localhost:3000";

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	private AcquisitionApiTestSupport api;

	@BeforeAll
	void setUp() {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
	}

	/** The same answer as for any other body that is not JSON, and no line of the log. */
	@Test
	void form_whateverTheFieldNames_isAnsweredLikeAnyBodyThatIsNotJson(CapturedOutput output) throws Exception {
		Answer text = post(LOGIN, "Content-Type: text/plain", "field=1");

		for (String form : List.of("username=a&password=b", "field%0AFormMarker=1", "field%C2%85FormMarker=1", "")) {
			Answer answer = post(LOGIN, FORM, form);

			assertEquals(415, answer.status(), answer.body());
			assertEquals(withoutCorrelationId(text), withoutCorrelationId(answer));
			assertEquals("application/json", answer.header("Accept"));
			assertEquals("http://localhost:3000", answer.header("Access-Control-Allow-Origin"));
		}
		assertEquals(415, text.status());
		assertThat(output.toString()).doesNotContain("Unexpected error in auth").doesNotContain("FormMarker");
	}

	/** The operations without a body: what they answer to a form is what they answer to no content type. */
	@Test
	void form_operationWithoutABody_isAnsweredAsWithoutAContentType() throws Exception {
		for (String path : List.of("/api/v1/auth/session/logout", "/api/v1/auth/session/refresh",
				"/api/v1/public/listing-reports", "/api/v1/me/verification/phone/send-code", "/api/v1/me/sessions/logout-all",
				"/api/v1/staff/listings/01JNOLISTING00000000000000/revisions/1/unit-location")) {
			Answer without = postAsNewUser(path, null, null);
			Answer form = postAsNewUser(path, FORM, "field=1");

			assertThat(without.status()).as(path).isNotIn(415, 500);
			assertEquals(without.status(), form.status(), path);
		}
	}

	/** Who may call comes before what the body is. */
	@Test
	void form_withoutAToken_isAnswered401() throws Exception {
		assertEquals(401, post("/api/v1/me/password/change", FORM, "field%0AName=1").status());
	}

	private static String withoutCorrelationId(Answer answer) {
		return answer.body().replaceAll("\"correlationId\":\"[^\"]*\"", "");
	}

	private Answer postAsNewUser(String path, String contentType, String body) throws Exception {
		List<String> lines = new ArrayList<>(List.of(ORIGIN));
		if (!path.contains("/auth/") && !path.contains("/public/")) {
			TestUser user = api.logIn(api.createUser(UserStatus.ACTIVE, path.contains("/staff/") ? "ADMIN" : "CUSTOMER"));
			lines.add("Authorization: Bearer " + user.secret());
		}
		if (contentType != null) {
			lines.add(contentType);
		}
		return RawHttp.send(port, "POST", path, lines, body);
	}

	private Answer post(String path, String contentType, String body) throws Exception {
		return RawHttp.send(port, "POST", path, List.of(ORIGIN, contentType), body);
	}
}
