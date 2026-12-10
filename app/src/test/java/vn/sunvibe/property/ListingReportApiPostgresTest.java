package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.application.command.ListingReportCommand;
import vn.sunvibe.listing.core.application.usecase.ListingReportCommandUseCase;
import vn.sunvibe.listing.core.domain.model.report.ListingReportCategory;
import vn.sunvibe.listing.core.infrastructure.security.HmacListingReportHasher;

/**
 * The stored report paths over HTTP on PostgreSQL (listing-detail US-8 AC-4 to AC-6, BR-11, listing BR-13; E07-S2 spec
 * 3.4, 4.2, E07S2-D6, D7, D9; RP-5, RP-6, RP-8, RP-9, RP-12): a report of a published, paused or unpublished listing is
 * stored with every column of 4.2 and its live revision or none, an unknown code stores nothing, a stored report changes
 * nothing of the listing or of its public answer, and the same address, listing and reason within 24 hours is absorbed.
 * Every POST goes to the IPv4 loopback, so the address the server hashes is {@code 127.0.0.1}; rows written back in time
 * take the JVM's clock (testing.md). The limiter is off in this context ({@link ListingPublicReadApiTestBase}), and the
 * reports go with their listings by the cascade. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingReportApiPostgresTest extends ListingStopApiTestBase {

	private static final String REPORTS = "/api/v1/public/listing-reports";
	private static final String VERSION = "listing-report-2026-11-14";
	private static final String PHONE = "0905 123 456";
	private static final String USER_AGENT = "SunvibeTest/1";
	private static final String CLIENT_ADDRESS = "127.0.0.1";
	private static final String DESCRIPTION = "Người đăng đòi chuyển cọc trước khi xem phòng REPORT-0000-MARKER";
	private static final String HEX_64 = "^[0-9a-f]{64}$";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@Autowired
	ListingReportCommandUseCase reportCommands;

	@Autowired
	HmacListingReportHasher hasher;

	@Override
	String phonePrefix() {
		return "0864";
	}

	/** RP-9, E07S2-D9: a phone with its consent fills every column of 4.2; the consent's time is the report's. */
	@Test
	void submit_liveListingWithPhoneAndConsent_oneRowEveryColumn() throws Exception {
		String listingId = liveListing().listingId();

		Result answer = submit(body(publicCodeOf(listingId), "SUSPECTED_SCAM", null, PHONE), USER_AGENT);

		assertEquals(202, answer.status(), answer.rawBody());
		List<Map<String, Object>> rows = reportRows(listingId);
		assertEquals(1, rows.size(), rows.toString());
		Map<String, Object> row = rows.getFirst();
		assertAll(
				() -> assertEquals(1, row.get("live_revision_no")),
				() -> assertEquals("SUSPECTED_SCAM", row.get("category")),
				() -> assertNull(row.get("description")),
				() -> assertEquals("PHONE", row.get("contact_type")),
				() -> assertEquals("+84905123456", row.get("contact_value")),
				() -> assertEquals(VERSION, row.get("consent_notice_version")),
				() -> assertEquals("LISTING_REPORT_CONTACT", row.get("consent_purpose")),
				() -> assertEquals(row.get("created_at"), row.get("consent_accepted_at")),
				() -> assertTrue(String.valueOf(row.get("ip_hash")).matches(HEX_64), row.toString()),
				() -> assertTrue(String.valueOf(row.get("user_agent_hash")).matches(HEX_64), row.toString()),
				() -> assertEquals(hasher.hashAddress(CLIENT_ADDRESS), row.get("ip_hash")),
				() -> assertEquals(hasher.hashUserAgent(USER_AGENT), row.get("user_agent_hash")),
				() -> assertEquals("PAGE", row.get("source")));
	}

	/** E07S2-D9: without a contact there is no consent, and the browser is not kept even when it is sent. */
	@Test
	void submit_withoutContact_noConsentNoUserAgentHash() throws Exception {
		String listingId = liveListing().listingId();

		Result answer = submit(body(publicCodeOf(listingId), "WRONG_INFORMATION", null, null), USER_AGENT);

		assertEquals(202, answer.status(), answer.rawBody());
		List<Map<String, Object>> rows = reportRows(listingId);
		assertEquals(1, rows.size(), rows.toString());
		Map<String, Object> row = rows.getFirst();
		assertAll(
				() -> assertNull(row.get("contact_type")),
				() -> assertNull(row.get("contact_value")),
				() -> assertNull(row.get("consent_notice_version")),
				() -> assertNull(row.get("consent_purpose")),
				() -> assertNull(row.get("consent_accepted_at")),
				() -> assertNull(row.get("user_agent_hash")));
	}

	/** RP-5, E07S2-D7: a listing with no Live revision is still reported, with no revision number. */
	@Test
	void submit_unpublishedListing_storedWithoutRevision() throws Exception {
		String listingId = waitingApproval().listingId();
		assertEquals("UNPUBLISHED", state(listingId));

		Result answer = submit(body(publicCodeOf(listingId), "ALREADY_RENTED", null, null), null);

		assertEquals(202, answer.status(), answer.rawBody());
		List<Map<String, Object>> rows = reportRows(listingId);
		assertEquals(1, rows.size(), rows.toString());
		assertNull(rows.getFirst().get("live_revision_no"));
	}

	/** RP-5 (E-4, example 12): a paused listing is reported like a shown one. */
	@Test
	void submit_pausedListing_stored() throws Exception {
		String listingId = paused().listingId();
		assertEquals("PAUSED", state(listingId));

		Result answer = submit(body(publicCodeOf(listingId), "ALREADY_RENTED", null, null), null);

		assertEquals(202, answer.status(), answer.rawBody());
		assertEquals(1, reportRows(listingId).size());
	}

	/** RP-5, E07S2-D7: a well-formed code no listing has answers the same 202 and stores nothing. */
	@Test
	void submit_unknownCode_noRow() throws Exception {
		int before = reportCount();

		Result answer = submit(body(UNKNOWN_CODE, "SUSPECTED_SCAM", DESCRIPTION, PHONE), USER_AGENT);

		assertEquals(202, answer.status(), answer.rawBody());
		assertEquals("no-store", answer.header("Cache-Control"));
		assertEquals(before, reportCount());
	}

	/** RP-6 (US-8 AC-5): a stored report changes nothing of the listing, its publication or its public answer. */
	@Test
	void submit_stored_listingAndPublicAnswerUnchanged() throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);
		String listingBefore = stateAndRowVersion(listingId);
		List<Map<String, Object>> publicationBefore = publication(listingId);
		Result readBefore = publicRead(code);
		assertEquals(200, readBefore.status(), readBefore.rawBody());

		Result answer = submit(body(code, "MONEY_REQUESTED", DESCRIPTION, null), null);

		assertEquals(202, answer.status(), answer.rawBody());
		assertEquals(1, reportRows(listingId).size());
		Result readAfter = publicRead(code);
		assertAll(
				() -> assertEquals(listingBefore, stateAndRowVersion(listingId)),
				() -> assertEquals(publicationBefore, publication(listingId)),
				() -> assertEquals(200, readAfter.status(), readAfter.rawBody()),
				() -> assertEquals(readBefore.rawBody(), readAfter.rawBody()));
	}

	/** RP-8, E07S2-D6: the same address, listing and reason again within the day answers alike and adds nothing. */
	@Test
	void submit_sameKeyWithinDay_absorbedOneRow() throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);

		Result first = submit(body(code, "ALREADY_RENTED", null, null), null);
		Result second = submit(body(code, "ALREADY_RENTED", null, null), null);

		assertAll(
				() -> assertEquals(List.of(202, 202), List.of(first.status(), second.status())),
				() -> assertEquals(first.rawBody(), second.rawBody()),
				() -> assertEquals(1, reportRows(listingId).size()));
	}

	/** RP-8, E07S2-D6: another reason of the same address and listing is another report. */
	@Test
	void submit_otherCategory_twoRows() throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);

		Result first = submit(body(code, "ALREADY_RENTED", null, null), null);
		Result second = submit(body(code, "WRONG_INFORMATION", null, null), null);

		assertEquals(List.of(202, 202), List.of(first.status(), second.status()));
		assertEquals(2, reportRows(listingId).size());
	}

	/** RP-8, E07S2-D6: a same-key report 24 hours and a second back is outside the window; the new one is stored. */
	@Test
	void submit_sameKeyRowDayAndSecondBack_stored() throws Exception {
		String listingId = liveListing().listingId();
		insertReportRow(listingId, "ALREADY_RENTED", Instant.now().minus(Duration.ofHours(24)).minusSeconds(1));

		Result answer = submit(body(publicCodeOf(listingId), "ALREADY_RENTED", null, null), null);

		assertEquals(202, answer.status(), answer.rawBody());
		assertEquals(2, reportRows(listingId).size());
	}

	/** RP-8, E07S2-D6: a same-key report 23 hours 59 minutes back is inside the window; the new one is absorbed. */
	@Test
	void submit_sameKeyRowUnderDayBack_absorbed() throws Exception {
		String listingId = liveListing().listingId();
		insertReportRow(listingId, "ALREADY_RENTED", Instant.now().minus(Duration.ofHours(23)).minusSeconds(59 * 60));

		Result answer = submit(body(publicCodeOf(listingId), "ALREADY_RENTED", null, null), null);

		assertEquals(202, answer.status(), answer.rawBody());
		assertEquals(1, reportRows(listingId).size());
	}

	/**
	 * RP-8, E07S2-D6 (the accepted bound of R-1a): the key holds the address {@code getRemoteAddr()} gives, so two
	 * addresses of one IPv6 /64 are two callers. The HTTP client's address is fixed, so this calls the use case bean.
	 */
	@Test
	void submit_twoAddressesOfOneIpv6Prefix_eachStored() throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);

		reportCommands.submit(command(code, "2001:db8:1:2::1"));
		reportCommands.submit(command(code, "2001:db8:1:2::2"));
		assertEquals(2, reportRows(listingId).size());

		reportCommands.submit(command(code, "2001:db8:1:2::1"));

		assertEquals(2, reportRows(listingId).size());
	}

	/** RP-9, E07S2-D4: neither the raw address nor the sent browser is kept in any text column. */
	@Test
	void submit_stored_noRawAddressOrUserAgent() throws Exception {
		String listingId = liveListing().listingId();

		Result answer = submit(body(publicCodeOf(listingId), "SUSPECTED_SCAM", DESCRIPTION, PHONE), USER_AGENT);

		assertEquals(202, answer.status(), answer.rawBody());
		List<Map<String, Object>> rows = reportRows(listingId);
		assertEquals(1, rows.size(), rows.toString());
		for (Map.Entry<String, Object> column : rows.getFirst().entrySet()) {
			if (column.getValue() instanceof String text) {
				assertFalse(text.contains(CLIENT_ADDRESS), column.getKey() + " holds the raw address");
				assertFalse(text.contains(USER_AGENT), column.getKey() + " holds the sent user agent");
			}
		}
	}

	/** RP-12 (listing BR-13): one INFO line names the stored report's id and reason; no line holds its private content. */
	@Test
	void submit_stored_oneInfoLineNoCodeContactDescription(CapturedOutput output) throws Exception {
		String listingId = liveListing().listingId();
		String code = publicCodeOf(listingId);

		Result answer = submit(body(code, "SUSPECTED_SCAM", DESCRIPTION, PHONE), USER_AGENT);

		assertEquals(202, answer.status(), answer.rawBody());
		List<Map<String, Object>> rows = reportRows(listingId);
		assertEquals(1, rows.size(), rows.toString());
		String reportId = (String) rows.getFirst().get("id");
		List<String> lines = output.getAll().lines().toList();
		List<String> stored = lines.stream()
				.filter(line -> line.contains("Listing report stored: id=") && line.contains("category=SUSPECTED_SCAM"))
				.filter(line -> line.contains(reportId))
				.toList();
		assertEquals(1, stored.size(), stored.toString());
		assertTrue(stored.getFirst().contains("INFO"), stored.getFirst());
		for (String line : lines) {
			assertFalse(line.contains(code), "a log line holds the listing code");
			assertFalse(line.contains("905123456"), "a log line holds the contact");
			assertFalse(line.contains("REPORT-0000-MARKER"), "a log line holds the description");
		}
	}

	// ==================== helpers ====================

	/** The anonymous POST to the IPv4 loopback, with the browser given or the client's own. */
	private Result submit(Map<String, Object> body, String userAgentOrNull) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(api.ipv4Uri(REPORTS))
				.timeout(Duration.ofSeconds(30))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body), StandardCharsets.UTF_8));
		if (userAgentOrNull != null) {
			request.header("User-Agent", userAgentOrNull);
		}
		return api.send(request.build());
	}

	/** A report body; a contact comes with the current consent. */
	private static Map<String, Object> body(String code, String category, String descriptionOrNull,
			String contactOrNull) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("listingCode", code);
		body.put("category", category);
		if (descriptionOrNull != null) {
			body.put("description", descriptionOrNull);
		}
		if (contactOrNull != null) {
			body.put("contact", contactOrNull);
			Map<String, Object> consent = new LinkedHashMap<>();
			consent.put("accepted", true);
			consent.put("noticeVersion", VERSION);
			body.put("consent", consent);
		}
		return body;
	}

	private static ListingReportCommand command(String code, String clientAddress) {
		return new ListingReportCommand(code, ListingReportCategory.MONEY_REQUESTED, null, null, null, null,
				clientAddress, null);
	}

	/** A report of the listing, the reason and this test's address, written by SQL at the time given. */
	private void insertReportRow(String listingId, String category, Instant createdAt) {
		jdbc.update("insert into listing_reports (id, listing_id, category, ip_hash, source, created_at)"
				+ " values (?, ?, ?, ?, 'PAGE', ?)", ids.generateId(), listingId, category,
				hasher.hashAddress(CLIENT_ADDRESS), Timestamp.from(createdAt));
	}

	private List<Map<String, Object>> reportRows(String listingId) {
		return jdbc.queryForList("select * from listing_reports where listing_id = ? order by created_at, id",
				listingId);
	}

	private int reportCount() {
		return count("select count(*) from listing_reports");
	}

	private String stateAndRowVersion(String listingId) {
		return jdbc.queryForObject("select state || ' ' || row_version from listings where id = ?", String.class,
				listingId);
	}

	private List<Map<String, Object>> publication(String listingId) {
		return jdbc.queryForList("select * from listing_publications where listing_id = ?", listingId);
	}
}
