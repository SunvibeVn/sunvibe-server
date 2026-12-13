package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The photo permission withdrawal over HTTP on PostgreSQL (brokerage-agreement US-7 AC-1, AC-2, BR-9, BR-16, BR-17;
 * E05-S9a spec 4.1, S9a-D6; PW-1): the record row, the agreement row's date and version, the history row with the actor,
 * the unit's outbox row and the detail's photo answer, each item answered on its own. Needs Docker.
 */
class AgreementPhotoConsentApiPostgresTest extends AgreementStopApiTestBase {

	@Override
	String phonePrefix() {
		return "0895";
	}

	/** PW-1: the assigned Sale records the interior on an ACTIVE agreement. */
	@Test
	void record_assignedSaleInterior_rowDateHistoryOutboxAndAnswer() throws Exception {
		Chain chain = inEffect();
		String id = chain.agreementId();
		JsonNode photoBefore = detail(sale, id).path("advertising").path("photoConsent");
		assertTrue(photoBefore.path("interior").asBoolean(), photoBefore.toString());
		long version = rowVersion(id);
		int outbox = outboxRows(chain.unitId());
		Instant from = Instant.now().truncatedTo(ChronoUnit.MICROS);

		Result answer = withdraw(sale, id, withdrawal("INTERIOR", today(), "PHONE_CALL",
				"  The owner called about the interior photos. "));

		Instant to = Instant.now();
		assertEquals(204, answer.status(), answer.rawBody());
		List<Map<String, Object>> records = recordRows(id);
		assertEquals(1, records.size(), records.toString());
		Map<String, Object> record = records.getFirst();
		assertEquals("INTERIOR", record.get("withdrawal_type"));
		assertEquals(Date.valueOf(today()), record.get("reported_on"));
		assertEquals("PHONE_CALL", record.get("channel"));
		assertEquals("The owner called about the interior photos.", record.get("source"));
		assertEquals(sale.userId(), record.get("recorded_by"));
		Instant recordedAt = ((Timestamp) record.get("recorded_at")).toInstant();
		assertFalse(recordedAt.isBefore(from), recordedAt + " before " + from);
		assertFalse(recordedAt.isAfter(to), recordedAt + " after " + to);

		Map<String, Object> row = agreementRow(id);
		assertEquals(Date.valueOf(today()), row.get("interior_photos_withdrawn_on"));
		assertNull(row.get("exterior_photos_withdrawn_on"));
		assertEquals(version + 1, ((Number) row.get("version")).longValue());
		assertEquals("ACTIVE", row.get("status"));
		assertEquals(1, eventCount(id, "PHOTO_CONSENT_WITHDRAWN"));
		assertEquals("PHOTO_CONSENT_WITHDRAWN 1 " + sale.userId(), events(id).getLast());
		assertEquals(outbox + 1, outboxRows(chain.unitId()));
		assertEquals("{\"unitId\": \"" + chain.unitId() + "\"}", jdbc.queryForObject("select payload::text from"
				+ " outbox_events where aggregate_id = ? order by id desc limit 1", String.class, chain.unitId()));

		JsonNode detail = detail(sale, id);
		JsonNode photo = detail.path("advertising").path("photoConsent");
		assertFalse(photo.path("interior").asBoolean(), photo.toString());
		assertEquals(photoBefore.path("exterior").asBoolean(), photo.path("exterior").asBoolean(), photo.toString());
		assertEquals(1, detail.path("photoConsentWithdrawals").size(), detail.toString());
		assertEquals("INTERIOR", detail.path("photoConsentWithdrawals").path(0).path("type").asString());
	}

	// ==================== the withdrawal over HTTP ====================

	Result withdraw(TestUser caller, String agreementId, Map<String, Object> body) throws Exception {
		return api.post(caller, AGREEMENTS + "/" + agreementId + "/photo-consent-withdrawals", body);
	}

	static Map<String, Object> withdrawal(String type, LocalDate reportedOn, String channel, String source) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", type);
		body.put("reportedOn", reportedOn == null ? null : reportedOn.toString());
		body.put("channel", channel);
		body.put("source", source);
		return body;
	}

	/** The agreement's record rows, oldest first. */
	List<Map<String, Object>> recordRows(String agreementId) {
		return jdbc.queryForList("select * from brokerage_agreement_photo_consent_withdrawals where agreement_id = ?"
				+ " order by recorded_at, id", agreementId);
	}
}
