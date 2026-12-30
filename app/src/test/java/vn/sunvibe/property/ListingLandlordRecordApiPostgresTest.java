package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * The public answers of a listing whose unit belongs to a landlord record, over HTTP on PostgreSQL (brokerage-agreement
 * BR-12, BR-13, BR-15, BR-17; E05-S12 spec AN-1 and, for the public answers, RE-8): the detail, the list and the sitemap
 * feed show it, lose it at the first read after the landlord stopped everything, and show it again only once the home's
 * result rests on new accepted evidence; none of the answers and no log line says whose home it is. Needs Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class ListingLandlordRecordApiPostgresTest extends ListingPublicReadApiTestBase {

	private static final String LIST = "/api/v1/public/listings";
	private static final String FEED = LIST + "/sitemap-entries";

	@Override
	String phonePrefix() {
		return "0378";
	}

	/** The three public answers to an anonymous reader, each by its name. */
	private Map<String, Result> publicReads(String code) throws Exception {
		Map<String, Result> answers = new LinkedHashMap<>();
		answers.put("detail", publicRead(code));
		answers.put("list", api.get(null, LIST));
		answers.put("feed", api.get(null, FEED));
		return answers;
	}

	/** Which of the three show the listing; the list and the feed answer 200 either way. */
	private static String shownIn(Map<String, Result> answers, String code) {
		assertEquals(List.of(200, 200), List.of(answers.get("list").status(), answers.get("feed").status()));
		return "detail " + answers.get("detail").status() + ", list " + bodyOf(answers.get("list")).contains(code) + ", feed "
				+ bodyOf(answers.get("feed")).contains(code);
	}

	/** The body as sent, without the status and the headers. */
	private static String bodyOf(Result answer) {
		return answer.response().body();
	}

	/**
	 * AN-1, RE-8: a stop of everything takes the listing off the three answers; the record in use again and the new accepted
	 * evidence do not bring it back, the restored result does. The three bodies that show it, the body of the 404 and the log
	 * of the whole case hold neither the record's id, name or phone nor the type of the landlord.
	 */
	@Test
	void publicReads_recordsListing_goneWithTheStopBackWithTheResult(CapturedOutput output) throws Exception {
		RecordHome home = recordHomeActivated();
		String partyId = home.partyId();
		String leadId = home.chain().leadId();
		String intakeId = jdbc.queryForObject("select id from inventory_intakes where lead_id = ? and status = 'COMPLETED'",
				String.class, leadId);
		String phone = jdbc.queryForObject("select phone from landlord_parties where id = ?", String.class, partyId);
		String code = publicCodeOf(liveListing(home.chain()).listingId());

		List<String> states = new ArrayList<>();
		Map<String, Result> shown = publicReads(code);
		states.add("in effect: " + shownIn(shown, code));
		paperOwners().stopAll(partyId);
		Map<String, Result> stopped = publicReads(code);
		states.add("stopped: " + shownIn(stopped, code));
		paperOwners().active(partyId);
		states.add("in use again: " + shownIn(publicReads(code), code));
		paperOwners().accepted(intakeId, partyId, Instant.now());
		states.add("evidence accepted: " + shownIn(publicReads(code), code));
		paperOwners().paperResult(leadId, partyId, Instant.now());
		states.add("result restored: " + shownIn(publicReads(code), code));

		assertEquals(List.of("in effect: detail 200, list true, feed true", "stopped: detail 404, list false, feed false",
				"in use again: detail 404, list false, feed false", "evidence accepted: detail 404, list false, feed false",
				"result restored: detail 200, list true, feed true"), states);
		Map<String, Result> bodies = new LinkedHashMap<>(shown);
		bodies.put("404", stopped.get("detail"));
		// the phone without its country code, as either way to write it holds these digits
		for (String secret : List.of(partyId, "Record Holder", phone.substring(3), "PARTY")) {
			bodies.forEach((name, answer) -> assertFalse(bodyOf(answer).contains(secret), name + ": " + secret));
			assertFalse(output.getAll().contains(secret), "the log: " + secret);
		}
	}
}
