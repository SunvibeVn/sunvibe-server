package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.auth.core.application.shared.external.token.AccessTokenIssuerPort;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.model.user.vo.Password;
import vn.sunvibe.auth.core.domain.model.user.vo.PhoneNumber;
import vn.sunvibe.auth.core.domain.model.user.vo.ProfileImage;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;

/**
 * The anonymous report path over HTTP (listing-detail E07-S2 spec 4.1, 5.6; plan E07S2-P8; E07-S3 spec E07S3-D1, D3):
 * through the whole filter chain and the wire check of the committed contract. Every request names a code that no
 * listing has, or one not of the code's form. The route reads no request, so every request answers the same 202 with the
 * channel and {@code no-store}: an unknown and a malformed code, with or without a token, and a field that breaks its
 * rule, an unknown category, a body that is not JSON and a body over 16 KB, each with the header names of the unknown
 * code's answer and never a value it sent. The limiter is off, so the many POSTs of one address never meet the rule of
 * five an hour. No H2 API test turns the limiter off, so the annotations are those of {@code SecurityErrorBodyApiTest},
 * copied as written: its PostgreSQL context is reused (testing.md) and the run starts no context for this class alone.
 * Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingReportApiTest {

	private static final String PATH = "/api/v1/public/listing-reports";
	private static final String UNKNOWN_CODE = "TD-2222-2222";
	private static final String VERSION = "listing-report-2026-11-14";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository users;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private AccessTokenIssuerPort accessTokens;

	private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

	/** E07S2-D7, AC-4: an unknown and a malformed code answer alike, with the channel (none here) and no-store. */
	@Test
	void submit_unknownOrMalformedCode_sameAcceptedNoStore() throws Exception {
		HttpResponse<String> unknown = post(json(report(UNKNOWN_CODE, "WRONG_INFORMATION")));
		HttpResponse<String> malformed = post(json(report("td-abc", "WRONG_INFORMATION")));

		assertAll(
				() -> assertEquals(202, unknown.statusCode(), unknown.body()),
				() -> assertEquals("{\"companyChannel\":null}", unknown.body()),
				() -> assertEquals("no-store", unknown.headers().firstValue("Cache-Control").orElse(null)),
				() -> assertEquals(unknown.statusCode(), malformed.statusCode()),
				() -> assertEquals(unknown.body(), malformed.body()),
				() -> assertEquals(headerNames(unknown), headerNames(malformed)));
	}

	/** E07S3-D1: a field that breaks its rule answers as a valid report, and its value is never quoted. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidFields")
	void submit_eachInvalidField_sameAccepted(String name, Map<String, Object> body, String field, String sentText)
			throws Exception {
		HttpResponse<String> response = post(json(body));

		assertSameAccepted(response);
		assertFalse(sentText != null && response.body().contains(sentText), field + ": the value is not quoted");
	}

	/** E07S3-D1: a category outside the six answers as a valid report. */
	@Test
	void submit_unknownCategory_sameAccepted() throws Exception {
		HttpResponse<String> response = post(json(report(UNKNOWN_CODE, "SPAM")));

		assertSameAccepted(response);
	}

	/** E07S3-D1: the route reads no body, so a body that is not JSON answers as a valid report, not 415. */
	@Test
	void submit_textPlainBody_sameAccepted() throws Exception {
		HttpResponse<String> response = send(HttpRequest.newBuilder(uri())
				.header("Content-Type", "text/plain")
				.POST(HttpRequest.BodyPublishers.ofString("listingCode=" + UNKNOWN_CODE)));

		assertSameAccepted(response);
	}

	/** E07S3-D1: the edge no longer refuses a JSON body one byte over 16 KB; it answers as a valid report. */
	@Test
	void submit_bodyAboveLimit_sameAccepted() throws Exception {
		String head = "{\"listingCode\":\"" + UNKNOWN_CODE + "\",\"category\":\"OTHER\",\"description\":\"";
		String tail = "\"}";
		String body = head + "a".repeat(16_385 - head.length() - tail.length()) + tail;
		assertEquals(16_385, body.getBytes(StandardCharsets.UTF_8).length);

		HttpResponse<String> response = post(body);

		assertSameAccepted(response);
	}

	/** ADR-012 decision 4: a token changes nothing on the public path, valid, invalid or absent. */
	@Test
	void submit_validInvalidOrNoToken_sameAccepted() throws Exception {
		String body = json(report(UNKNOWN_CODE, "ALREADY_RENTED"));
		String validToken = accessTokens.issue(signedInUser());
		HttpResponse<String> me = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/me"))
				.header("Authorization", "Bearer " + validToken).GET());
		assertEquals(200, me.statusCode(), "the token signs its user in");

		HttpResponse<String> valid = send(jsonPost(body).header("Authorization", "Bearer " + validToken));
		HttpResponse<String> invalid = send(jsonPost(body).header("Authorization", "Bearer test-token-0000"));
		HttpResponse<String> none = post(body);

		assertAll(
				() -> assertEquals(List.of(202, 202, 202), List.of(valid.statusCode(), invalid.statusCode(),
						none.statusCode())),
				() -> assertEquals(none.body(), valid.body()),
				() -> assertEquals(none.body(), invalid.body()));
	}

	static Stream<Arguments> invalidFields() {
		String longCode = "TD-" + "X".repeat(30);
		String longDescription = "Mô tả dài quá giới hạn " + "a".repeat(1001);
		String nulDescription = "Mô tả có ký tự lạ \u0000 ở giữa";
		String shortOther = "Nineteen characters";
		return Stream.of(
				Arguments.of("a blank code", report("   ", "WRONG_INFORMATION"), "listingCode", null),
				Arguments.of("a code of 33", report(longCode, "WRONG_INFORMATION"), "listingCode", longCode),
				Arguments.of("no category", report(UNKNOWN_CODE, null), "category", null),
				Arguments.of("a description of 1,001", with(report(UNKNOWN_CODE, "WRONG_INFORMATION"), "description",
						longDescription.substring(0, 1001)), "description", "Mô tả dài quá giới hạn"),
				Arguments.of("a description with U+0000", with(report(UNKNOWN_CODE, "WRONG_INFORMATION"), "description",
						nulDescription), "description", "ký tự lạ"),
				Arguments.of("OTHER with 19 units", with(report(UNKNOWN_CODE, "OTHER"), "description", shortOther),
						"description", shortOther),
				Arguments.of("84 without plus", withContact("84905123456", true, VERSION), "contact", "84905123456"),
				Arguments.of("a@b", withContact("a@b", true, VERSION), "contact", "a@b"),
				Arguments.of("a phone without consent", with(report(UNKNOWN_CODE, "SUSPECTED_SCAM"), "contact",
						"0905123456"), "consent", "905123456"),
				Arguments.of("accepted false", withContact("0905123456", false, VERSION), "consent.accepted",
						"905123456"),
				Arguments.of("an old notice version", withContact("0905123456", true, "listing-report-2026-01-01"),
						"consent.noticeVersion", "listing-report-2026-01-01"));
	}

	private static Map<String, Object> report(String code, String category) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("listingCode", code);
		if (category != null) {
			body.put("category", category);
		}
		return body;
	}

	private static Map<String, Object> with(Map<String, Object> body, String field, Object value) {
		body.put(field, value);
		return body;
	}

	private static Map<String, Object> withContact(String contact, boolean accepted, String version) {
		Map<String, Object> consent = new LinkedHashMap<>();
		consent.put("accepted", accepted);
		consent.put("noticeVersion", version);
		return with(with(report(UNKNOWN_CODE, "SUSPECTED_SCAM"), "contact", contact), "consent", consent);
	}

	/**
	 * An active account, stored directly as the auth API tests store theirs. It has no role: a role changes nothing on a
	 * public path.
	 */
	private AppUser signedInUser() {
		Instant now = AppClock.currentUTC();
		String phone = "079" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
		AppUser user = AppUser.createWithPhone(UserId.create(ulidGenerator.generateId()), "Report tester",
				PhoneNumber.create(phone), Password.create(passwordEncoder.encode("test-password-0000")),
				ProfileImage.create(null), null, new HashSet<>(), now);
		user.verifyPhone(now);
		user.setUserStatus(UserStatus.ACTIVE);
		return users.create(user);
	}

	/**
	 * The answer of a valid report of an unknown code, which every request of the path gets (E07S3-D1): 202, the channel
	 * (none here), {@code no-store} and the same header names.
	 */
	private void assertSameAccepted(HttpResponse<String> response) throws Exception {
		HttpResponse<String> unknown = post(json(report(UNKNOWN_CODE, "WRONG_INFORMATION")));

		assertAll(
				() -> assertEquals(202, response.statusCode(), response.body()),
				() -> assertEquals("{\"companyChannel\":null}", response.body()),
				() -> assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(null)),
				() -> assertEquals(headerNames(unknown), headerNames(response)));
	}

	private static Set<String> headerNames(HttpResponse<String> response) {
		Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		names.addAll(response.headers().map().keySet());
		return names;
	}

	private static String json(Map<String, Object> body) {
		return JSON.writeValueAsString(body);
	}

	private HttpResponse<String> post(String body) throws Exception {
		return send(jsonPost(body));
	}

	private HttpRequest.Builder jsonPost(String body) {
		return HttpRequest.newBuilder(uri())
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body));
	}

	private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
		return client.send(request.timeout(Duration.ofSeconds(30)).build(), HttpResponse.BodyHandlers.ofString());
	}

	private URI uri() {
		return URI.create("http://localhost:" + port + PATH);
	}
}
