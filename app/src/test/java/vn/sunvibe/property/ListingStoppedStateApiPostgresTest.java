package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * The readers of the stored state for listings the new commands stopped (listing-publish E06-S8 spec section 3.4, ST-31;
 * listing BR-1, BR-5, listing-publish BR-10, BR-12): a Paused listing and, in other listings, one urgently unpublished
 * from Published and one from Unpublished, each reached through the commands, never by SQL: the listing read and the
 * agreement's listing section answer the stored state, a create beside them answers LISTING_EXISTS, the review queue
 * keeps their Pending review revision, the reconfirmation list lists them with their state, and the publication read
 * answers the live revision with reasons.LISTING_STATE. The counterpart before the change is the pin
 * {@link ListingPublishedStateApiPostgresTest}, whose fixtures come through the shared bases. Needs Docker.
 */
class ListingStoppedStateApiPostgresTest extends ListingStopApiTestBase {

	@Override
	String phonePrefix() {
		return "0880";
	}

	@Test
	void getListing_pausedOrTakenDown_answersStoredState() throws Exception {
		String paused = paused().listingId();
		Result pausedRead = ok(getListing(sale, paused));
		assertEquals("PAUSED", pausedRead.body().path("state").asString(), pausedRead.rawBody());
		assertTrue(pausedRead.body().path("viewerIsAssignedSale").asBoolean(), pausedRead.rawBody());

		for (String from : List.of("PUBLISHED", "UNPUBLISHED")) {
			String listingId = takenDownFrom(from).listingId();
			Result read = ok(getListing(sale, listingId));
			assertEquals("URGENTLY_UNPUBLISHED", read.body().path("state").asString(), from);
			assertTrue(read.body().path("viewerIsAssignedSale").asBoolean(), from);
		}
	}

	@Test
	void agreementListings_stopped_openLineNoCreate() throws Exception {
		Drafting paused = paused();
		Drafting takenDown = takenDownFrom("UNPUBLISHED");

		for (Drafting drafting : List.of(paused, takenDown)) {
			JsonNode read = ok(getAgreementListings(sale, drafting.chain().agreementId())).body();
			JsonNode listings = read.path("listings");
			assertEquals(1, listings.size(), listings.toString());
			assertEquals(drafting.listingId(), listings.path(0).path("listingId").asString());
			assertEquals(drafting == paused ? "PAUSED" : "URGENTLY_UNPUBLISHED", listings.path(0).path("state")
					.asString());
			assertFalse(read.path("creation").path("viewerMayCreate").asBoolean(), read.toString());
		}
	}

	@Test
	void create_besideStopped_listingExists() throws Exception {
		for (Drafting drafting : List.of(paused(), takenDownFrom("PUBLISHED"))) {
			assertCode(409, "LISTING_EXISTS", createListing(sale, drafting.chain().agreementId()));
		}
	}

	/** A Pending review revision submitted before the stop stays in the review queue. */
	@Test
	void reviewQueue_stoppedListing_pendingRevisionListed() throws Exception {
		String paused = liveListing().listingId();
		assertEquals(201, startRevision(sale, paused, versionOf(paused)).status());
		ok(saveContent(sale, paused, "2", completeContentBody(versionOf(paused))));
		ok(captureTerms(sale, paused, "2", versionOf(paused), "IN_EFFECT"));
		ok(submit(sale, paused, "2", versionOf(paused)));
		ok(pause(sale, paused, pauseBody(versionOf(paused), "CONTENT_EDIT", STOP_NOTE)));
		String takenDown = pending();
		ok(takeDown(manager, takenDown, takedownBody(versionOf(takenDown), "COMPLAINT", TAKEDOWN_NOTE)));

		Result read = ok(queue(reviewer));

		List<String> rows = new ArrayList<>();
		read.body().path("items").forEach(item -> {
			String listingId = item.path("listingId").asString();
			if (paused.equals(listingId) || takenDown.equals(listingId)) {
				rows.add((paused.equals(listingId) ? "paused " : "taken down ") + item.path("revisionNo").asInt());
			}
		});
		assertEquals(List.of("paused 2", "taken down 1"), rows.stream().sorted().toList());
	}

	/** The reconfirmation list keeps a stopped listing whose valid confirmation is 12 days back, with its state. */
	@Test
	void reconfirmations_stoppedListing_listedWithItsState() throws Exception {
		String paused = paused().listingId();
		String takenDown = takenDownFrom("PUBLISHED").listingId();
		LocalDate confirmedOn = today().minusDays(12);
		for (String listingId : List.of(paused, takenDown)) {
			jdbc.update("update listings set freshness_confirmed_on = ?, freshness_latest_valid = true where id = ?",
					Date.valueOf(confirmedOn), listingId);
		}

		Result read = ok(api.get(sale, LISTINGS + "/reconfirmations"));

		List<String> rows = new ArrayList<>();
		read.body().path("items").forEach(item -> {
			String listingId = item.path("listingId").asString();
			if (paused.equals(listingId) || takenDown.equals(listingId)) {
				rows.add(item.path("state").asString() + " " + item.path("confirmedOn").asString());
			}
		});
		assertEquals(List.of("PAUSED " + confirmedOn, "URGENTLY_UNPUBLISHED " + confirmedOn), rows.stream().sorted()
				.toList());
	}

	/** The publication read: the live revision does not hold, reasons [LISTING_STATE], no put live. */
	@Test
	void publication_stoppedListing_liveRevisionListingState() throws Exception {
		for (String listingId : List.of(paused().listingId(), takenDownFrom("PUBLISHED").listingId())) {
			JsonNode read = ok(publication(sale, listingId)).body();
			JsonNode display = read.path("live").path("display");
			List<String> reasons = new ArrayList<>();
			display.path("reasons").forEach(reason -> reasons.add(reason.asString()));
			assertFalse(display.path("holds").asBoolean(), read.toString());
			assertEquals(List.of("LISTING_STATE"), reasons, read.toString());
			assertFalse(read.path("viewerMayPutLive").asBoolean(), read.toString());
		}
	}
}
