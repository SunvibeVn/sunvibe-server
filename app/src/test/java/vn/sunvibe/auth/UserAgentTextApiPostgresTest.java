package vn.sunvibe.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.auth.AuthV1ApiTestSupport.ORIGIN;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.RawHttp;
import vn.sunvibe.RawHttp.Answer;
import vn.sunvibe.auth.AuthV1ApiTestSupport.Created;
import vn.sunvibe.auth.AuthV1ApiTestSupport.Session;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.auth.core.infrastructure.audit.AuthAuditWriter;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * Every place that reads {@code User-Agent} for the auth records works when it names a device in Vietnamese: the audit of
 * a password reset, the audit of a role change and the session of a login and a refresh. The annotations of
 * {@link AuthV1PasswordResetApiPostgresTest}, so its context is reused.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false" })
@ActiveProfiles("test")
@Import({ PostgresContainerConfig.class, CapturingMessagesConfig.class })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UserAgentTextApiPostgresTest {

	private static final String NEW_PASSWORD = "Sunvibe@2027";
	private static final String DEVICE = "Sunvibe (M\u00e1y c\u1ee7a Th\u1edd)";
	private static final String USER_AGENT = "User-Agent: " + RawHttp.utf8Bytes(DEVICE);
	/** One character per byte, and the one control character among them (the last byte of the last letter) replaced. */
	private static final String STORED = RawHttp.utf8Bytes(DEVICE).replace('\u009d', '\uFFFD');

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private CapturingMessagesConfig messages;

	@Autowired
	private AuthAuditWriter auditWriter;

	@Autowired
	private JdbcTemplate jdbc;

	private AuthV1ApiTestSupport api;

	@BeforeAll
	void setUp() {
		api = new AuthV1ApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
	}

	@AfterAll
	void tearDown() {
		api.close();
	}

	@Test
	void resetComplete_leavesOneAuditEvent() throws Exception {
		Created user = api.createUser(UserStatus.ACTIVE, "TENANT", "CUSTOMER");
		String token = api.body(api.post("/api/v1/auth/password-reset/sms", null, null, null,
				json(Map.of("phoneNumber", user.username())))).path("resetToken").asString();

		Answer answer = send("POST", "/api/v1/auth/password-reset/complete", json(Map.of("resetToken", token, "otpCode",
				messages.lastCode(user.username()), "newPassword", NEW_PASSWORD, "confirmPassword", NEW_PASSWORD)));

		assertEquals(204, answer.status(), answer.body());
		assertTrue(auditWriter.awaitIdle(Duration.ofSeconds(10)));
		assertEquals(List.of(STORED), userAgents("PASSWORD_RESET_COMPLETED", user));
	}

	@Test
	void roleGrant_leavesOneAuditEvent() throws Exception {
		Session admin = api.logIn(api.createUser(UserStatus.ACTIVE, "ADMIN"));
		Created target = api.createUser(UserStatus.ACTIVE, "CUSTOMER");

		Answer answer = send("PUT", "/api/v1/staff/users/" + target.userId() + "/roles/SALE", null,
				"Authorization: Bearer " + admin.accessToken());

		assertEquals(204, answer.status(), answer.body());
		assertEquals(List.of(STORED), userAgents("ROLE_GRANTED", target));
	}

	@Test
	void loginAndRefresh_keepTheSession() throws Exception {
		Created user = api.createUser(UserStatus.ACTIVE, "TENANT", "CUSTOMER");

		Answer login = send("POST", "/api/v1/auth/login", api.loginBody(user.username(), user.password()));

		assertEquals(200, login.status());
		String cookie = login.header("Set-Cookie");
		Answer refresh = send("POST", "/api/v1/auth/session/refresh", null, "Origin: " + ORIGIN,
				"Cookie: " + cookie.substring(0, cookie.indexOf(';')));
		assertEquals(200, refresh.status());
		assertEquals(List.of(STORED, STORED), jdbc.queryForList(
				"SELECT user_agent FROM refresh_tokens WHERE user_id = ?", String.class, user.userId()));
	}

	private List<String> userAgents(String eventType, Created user) {
		return jdbc.queryForList("SELECT user_agent FROM auth_audit_events WHERE event_type = ? AND user_id = ?", String.class,
				eventType, user.userId());
	}

	private Answer send(String method, String path, String body, String... headerLines) throws Exception {
		List<String> lines = new ArrayList<>(List.of(headerLines));
		lines.add(USER_AGENT);
		if (body != null) {
			lines.add("Content-Type: application/json");
		}
		return RawHttp.send(port, method, path, lines, body);
	}

	private String json(Map<String, ?> body) throws Exception {
		return api.json().writeValueAsString(body);
	}
}
