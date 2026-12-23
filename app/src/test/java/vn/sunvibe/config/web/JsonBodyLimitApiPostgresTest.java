package vn.sunvibe.config.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The common limit of request bodies through the whole filter chain of a real server (auth-email-access hardening spec
 * 4.4, HS-10): after the sign-in check, before the body is parsed and before the role of a controller, with the headers a
 * browser needs. The stricter limits of the intake form and of the photo requests answer as before. The annotations are
 * those of {@code SecurityErrorBodyApiTest}, copied as written, so its context is reused. Needs Docker.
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
class JsonBodyLimitApiPostgresTest {

	private static final int KIB_16 = 16 * 1024;
	private static final int MIB_1 = 1024 * 1024;
	private static final long MIB_95 = 95L * 1024 * 1024;
	private static final String LOGIN = "/api/v1/auth/login";
	private static final String ASSIGNMENTS = "/api/v1/staff/owner-leads/assignments";
	private static final String INTAKE = "/api/v1/public/owner-intake-requests";
	private static final String MEDIA = "/api/v1/staff/survey-checklists/01JBODYL1M1TAAAAAAAAAAAAAA/media";
	private static final String REPORTS = "/api/v1/public/listing-reports";
	private static final String ORIGIN = "http://localhost:3000";

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	private AcquisitionApiTestSupport api;
	private TestUser customer;
	private TestUser sale;

	@BeforeAll
	void users() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		customer = api.logIn(api.createUser(UserStatus.ACTIVE, "CUSTOMER"));
		sale = api.logIn(api.createUser(UserStatus.ACTIVE, "SALE"));
	}

	@Test
	void login_exactly16KiB_isJudged_oneByteOver_413() throws Exception {
		Result small = post(null, LOGIN, login(100), true);
		assertThat(small.status()).as(small.rawBody()).isEqualTo(401);

		for (boolean announced : List.of(true, false)) {
			Result judged = post(null, LOGIN, login(KIB_16), announced);
			assertThat(judged.status()).as(judged.rawBody()).isEqualTo(401);
			assertThat(judged.body().path("code")).isEqualTo(small.body().path("code"));
			assertTooLarge(post(null, LOGIN, login(KIB_16 + 1), announced));
		}
	}

	/** The endpoint's own validation shows that the whole body was read. */
	@Test
	void staffPath_exactly1MiB_isJudged_oneByteOver_413() throws Exception {
		for (boolean announced : List.of(true, false)) {
			Result judged = post(customer, ASSIGNMENTS, assignments(MIB_1), announced);
			assertThat(judged.status()).isEqualTo(400);
			assertThat(judged.body().path("code").asString()).isEqualTo("VALIDATION_FAILED");
			assertTooLarge(post(customer, ASSIGNMENTS, assignments(MIB_1 + 1), announced));
		}
	}

	/** The answer comes while no byte of the body has been sent. */
	@Test
	void announced95MiB_413BeforeAByteIsSent() throws Exception {
		assertThat(head("POST", ASSIGNMENTS, customer, "Content-Length: " + MIB_95, "").get(0)).contains(" 413");
	}

	@Test
	void noToken_401BeforeTheBody() throws Exception {
		assertThat(head("POST", ASSIGNMENTS, null, "Content-Length: " + MIB_95, "").get(0)).contains(" 401");
	}

	@Test
	void allowedOrigin_413HasTheCorsHeaders() throws Exception {
		Result result = api.send(HttpRequest.newBuilder(api.uri(LOGIN)).header("Content-Type", "application/json")
				.header("Origin", ORIGIN).POST(body(login(KIB_16 + 1), true)).build());

		assertTooLarge(result);
		assertThat(result.header("Access-Control-Allow-Origin")).isEqualTo(ORIGIN);
	}

	/** Tomcat raises this error while the filter reads, so the answer is that of the error page. */
	@Test
	void brokenChunk_400WithTheErrorBody() throws Exception {
		List<String> answer = exchange("POST", LOGIN, null, "Transfer-Encoding: chunked\r\nConnection: close",
				"zz\r\n{}\r\n0\r\n\r\n");

		assertThat(answer.get(0)).contains(" 400");
		String correlation = answer.stream().filter(line -> line.startsWith("X-Correlation-Id: ")).findFirst()
				.orElseThrow().substring("X-Correlation-Id: ".length());
		assertThat(String.join("\n", answer)).contains("\"code\":\"MALFORMED_REQUEST\"")
				.contains("\"correlationId\":\"" + correlation + "\"");
	}

	/** property-create intake A-11: direct create is closed here, and a closed route answers before the body counts. */
	@Test
	void closedRoute_over1MiB_404() throws Exception {
		assertThat(head("POST", "/api/v1/properties", sale, "Content-Length: " + MIB_95, "").get(0)).contains(" 404");
	}

	@Test
	void logout_withoutLengthAndType_204() throws Exception {
		List<String> head = head("POST", "/api/v1/auth/session/logout", null, "Origin: " + ORIGIN, "");

		assertThat(head.get(0)).contains(" 204");
	}

	/** Their own limit answers, by an announced length and while a body without one is read. */
	@Test
	void stricterLimits_keepTheirAnswers() throws Exception {
		for (byte[] tooLarge : List.of(login(KIB_16 + 1), login(MIB_1 + 1))) {
			for (boolean announced : List.of(true, false)) {
				Result intake = post(null, INTAKE, tooLarge, announced);
				assertThat(intake.status()).as(intake.rawBody()).isEqualTo(413);
				assertThat(intake.body().path("message").asString()).isEqualTo("Request body is larger than 16 KB.");
				Result media = post(sale, MEDIA, tooLarge, announced);
				assertThat(media.status()).as(media.rawBody()).isEqualTo(413);
				assertThat(media.body().path("message").asString()).isEqualTo("Request body is larger than 16 KiB.");
			}
		}
	}

	/** Those routes read JSON only: another type is refused as such, whatever the size of a body without a length. */
	@Test
	void stricterRoutes_otherType_keepThe415() throws Exception {
		for (String path : List.of(INTAKE, MEDIA)) {
			Result result = api.send(api.request(path.equals(MEDIA) ? sale : null, path)
					.header("Content-Type", "text/plain").POST(body(login(MIB_1 + 1), false)).build());

			assertThat(result.status()).as(result.rawBody()).isEqualTo(415);
			assertThat(result.body().path("code").asString()).isEqualTo("MALFORMED_REQUEST");
		}
	}

	/** listing-detail E07-S3 spec E07S3-D1: the route reads no request, so the size of one changes nothing. */
	@Test
	void listingReport_over1MiB_sameAccepted() throws Exception {
		for (boolean announced : List.of(true, false)) {
			assertThat(post(null, REPORTS, login(MIB_1 + 1), announced).status()).isEqualTo(202);
		}
	}

	private static void assertTooLarge(Result result) {
		assertThat(result.status()).as(result.rawBody()).isEqualTo(413);
		assertThat(result.body().path("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");
		assertThat(result.body().path("message").asString()).isEqualTo("The request is too large.");
		assertThat(result.body().path("correlationId").asString()).isEqualTo(result.header("X-Correlation-Id"));
	}

	private Result post(TestUser caller, String path, byte[] json, boolean announced) throws Exception {
		return api.send(api.request(caller, path).header("Content-Type", "application/json")
				.POST(body(json, announced)).build());
	}

	private static BodyPublisher body(byte[] json, boolean announced) {
		return announced ? BodyPublishers.ofByteArray(json)
				: BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(json));
	}

	private static byte[] login(int length) {
		return padded("{\"username\":\"0960000000\",\"password\":\"not-the-password\"}", length);
	}

	private static byte[] assignments(int length) {
		return padded("{\"leads\":[]}", length);
	}

	/** Exactly this many bytes: spaces, then the object, so a parser reads them all before it is done. */
	private static byte[] padded(String json, int length) {
		return (" ".repeat(length - json.length()) + json).getBytes(StandardCharsets.UTF_8);
	}

	/** The status line and the headers of the answer to a request written by hand. */
	private List<String> head(String method, String path, TestUser caller, String header, String body) throws Exception {
		return exchange(method, path, caller, header, body).stream().takeWhile(line -> !line.isEmpty()).toList();
	}

	/** The lines of the answer: all of them when the request asks to close the connection, its head otherwise. */
	private List<String> exchange(String method, String path, TestUser caller, String header, String body)
			throws Exception {
		try (Socket socket = new Socket("localhost", port)) {
			socket.setSoTimeout(15_000);
			OutputStream out = socket.getOutputStream();
			out.write((method + " " + path + " HTTP/1.1\r\nHost: localhost:" + port + "\r\n" + header + "\r\n"
					+ (body.isEmpty() && !header.startsWith("Content-Length") ? "" : "Content-Type: application/json\r\n")
					+ (caller == null ? "" : "Authorization: Bearer " + caller.secret() + "\r\n") + "\r\n" + body)
					.getBytes(StandardCharsets.US_ASCII));
			out.flush();
			BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(),
					StandardCharsets.US_ASCII));
			return header.contains("Connection: close") ? in.lines().toList()
					: in.lines().takeWhile(line -> !line.isEmpty()).toList();
		}
	}
}
