package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.listing.core.application.usecase.ListingEvaluationUseCase;

/**
 * The listing job after a stop (listing-publish US-7 AC-4, ADR-012 decision 6; E06-S8 spec E06S8-D9, ST-26): a paused
 * listing leaves the job's selection with its row, so a run appends nothing; the resume appends its one event, the next
 * run one more (the row version moved since the stored fingerprint), the run after none. Each run is the use case's
 * {@code runOnce()} (the job is off in the test profile). Needs Docker.
 */
class ListingStopSignalApiPostgresTest extends ListingStopApiTestBase {

	@Autowired
	ListingEvaluationUseCase evaluation;

	@Override
	String phonePrefix() {
		return "0879";
	}

	/** Every run leaves its released lease row; the classes of this context share one database. */
	@AfterEach
	void deleteLease() {
		jdbc.update("DELETE FROM listing_evaluation_leases");
	}

	@Test
	void job_afterPauseThenResume_oneMoreSignalThenNone() throws Exception {
		String listingId = liveListing().listingId();
		evaluation.runOnce();
		clearListingEventRows(listingId);
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE)));
		clearListingEventRows(listingId);

		evaluation.runOnce();

		assertEquals(List.of(), listingEventRows(listingId), "a paused listing: the run appends nothing");
		ok(resume(sale, listingId, resumptionBody(versionOf(listingId))));
		assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId), "the resume's one event");
		clearListingEventRows(listingId);
		evaluation.runOnce();
		assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId), "one more from the next run");
		clearListingEventRows(listingId);
		evaluation.runOnce();
		assertEquals(List.of(), listingEventRows(listingId), "none from the run after");
	}
}
