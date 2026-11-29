package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * The stop notes stay private (listing BR-2, listing-publish BR-17, US-10 AC-4; E06-S8 spec E06S8-D3, D9, D11; ST-15): a
 * marker in the note of a pause, a refused stale pause, an urgent unpublish, a refused too-long note and a reinstatement
 * reaches no captured output line, no error body, no history row and no outbox payload, which holds the listing id only.
 * Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingStopApiLogsPostgresTest extends ListingStopApiTestBase {

	private static final String MARKER = "MARKER-0000-STOP-NOTE";

	@Override
	String phonePrefix() {
		return "0876";
	}

	@Test
	void stopCommands_notes_neverInLogsErrorsHistoryOrEvents(CapturedOutput output) throws Exception {
		String listingId = liveListing().listingId();
		clearListingEventRows(listingId);
		List<Result> answers = new ArrayList<>();

		answers.add(ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", "Tạm dừng " + MARKER))));
		answers.add(pause(sale, listingId, pauseBody(versionOf(listingId) - 1, "OTHER", "Cũ " + MARKER)));
		answers.add(ok(takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", "Gỡ " + MARKER))));
		Result tooLong = reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), MARKER + "a".repeat(4001)));
		answers.add(tooLong);
		answers.add(ok(reinstate(reviewer, listingId, reinstatementBody(versionOf(listingId), "Đưa lại " + MARKER))));

		assertFalse(output.getAll().contains(MARKER), "a log line holds a note");
		assertValidation(tooLong, "note", null);
		for (Result answer : answers) {
			assertFalse(answer.rawBody().contains(MARKER), answer.rawBody());
		}
		List<String> history = jdbc.queryForList("select concat_ws(' ', id, listing_id, action, revision_no::text,"
				+ " actor_user_id, occurred_at::text) from listing_history where listing_id = ?", String.class, listingId);
		history.forEach(row -> assertFalse(row.contains(MARKER), row));
		List<String> payloads = jdbc.queryForList("select payload::text from outbox_events where aggregate_type ="
				+ " 'listing' and aggregate_id = ?", String.class, listingId);
		assertEquals(3, payloads.size(), payloads.toString());
		payloads.forEach(payload -> assertEquals("{\"listingId\": \"" + listingId + "\"}", payload));
	}
}
