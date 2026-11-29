package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The listing job's archive pass over PostgreSQL (listing-publish US-9 AC-1; E06-S9 spec E06S9-D5, D8, D9; ST-6 and ST-7
 * stored halves): a listing whose agreement ended with no event of E05 left to deliver is stored as archived by the
 * system within one run of the job (the use case's {@code runOnce()}: the job is off in the test profile), once; a taken
 * down listing keeps its takedown open; the public read of an ended agreement's listing stays 404 before the run and after
 * it, even with a new agreement of the same terms on the unit. Each test builds its own listing. Needs Docker.
 */
class ListingArchiveJobApiPostgresTest extends ListingArchiveApiTestBase {

	@Override
	String phonePrefix() {
		return "0885";
	}

	/**
	 * ST-6 stored half: a listing urgently unpublished from Published, its agreement ended yesterday and E05's pending rows
	 * of the unit deleted: one run stores it archived by the system, the state it left kept, its takedown still open.
	 */
	@Test
	void runOnce_takenDownWithoutAgreementEvents_storedArchivedTakedownOpen() throws Exception {
		Drafting drafting = takenDownFrom("PUBLISHED");
		String listingId = drafting.listingId();
		withoutPendingAdvertisingRows(drafting.chain().unitId());
		expiredYesterday(drafting);
		Map<String, Object> takedown = openTakedown(listingId);
		assertNotNull(takedown, "the takedown open before the run");

		evaluation.runOnce();

		Map<String, Object> row = archiveRow(listingId);
		assertNotNull(row, "the archive row");
		assertAll(
				() -> assertEquals("ARCHIVED", state(listingId)),
				() -> assertEquals("AGREEMENT_ENDED", row.get("reason_group")),
				() -> assertNull(row.get("archived_by")),
				() -> assertNull(row.get("note")),
				() -> assertEquals("URGENTLY_UNPUBLISHED", row.get("state_before")),
				() -> assertEquals(takedown, openTakedown(listingId), "the takedown still open, unchanged"),
				() -> assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId)));
	}

	/** E06S9-D8 step (4): a second run archives nothing more: one row, one history entry, one event, the same version. */
	@Test
	void runOnce_secondRun_archivesNothingMore() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		clearListingEventRows(listingId);
		withoutPendingAdvertisingRows(drafting.chain().unitId());
		expiredYesterday(drafting);

		evaluation.runOnce();
		String afterFirst = stateAndVersion(listingId);
		evaluation.runOnce();

		assertAll(
				() -> assertEquals("ARCHIVED", state(listingId)),
				() -> assertEquals(afterFirst, stateAndVersion(listingId)),
				() -> assertEquals(1, count("select count(*) from listing_archives where listing_id = ?", listingId)),
				() -> assertEquals(1, history(listingId).stream().filter(entry -> entry.startsWith("LISTING_ARCHIVED"))
						.count()),
				() -> assertEquals(0, publicationRows(listingId)),
				() -> assertNull(fingerprintOf(listingId)),
				() -> assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId)));
	}

	/**
	 * ST-7 (ADR-012 decision 2): a live listing whose agreement was terminated over E05's API, the unit's pending rows
	 * deleted, no consumer call and no run, then a new agreement of the fixture's terms on the unit: the public read
	 * answers 404; after one run the listing is stored archived and still answers 404.
	 */
	@Test
	void publicRead_endedArchiveMissing_newAgreementSameTerms_stays404() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		String code = publicCodeOf(listingId);
		terminated(drafting);
		withoutPendingAdvertisingRows(drafting.chain().unitId());
		newAgreementOnUnit(drafting);

		int beforeRun = publicRead(code).status();
		String stateBeforeRun = state(listingId);
		evaluation.runOnce();
		int afterRun = publicRead(code).status();

		assertAll(
				() -> assertEquals("PUBLISHED", stateBeforeRun, "nothing archived it before the run"),
				() -> assertEquals(404, beforeRun, "the ended agreement's listing before the run"),
				() -> assertEquals("ARCHIVED", state(listingId)),
				() -> assertEquals(404, afterRun, "after the run"));
	}
}
