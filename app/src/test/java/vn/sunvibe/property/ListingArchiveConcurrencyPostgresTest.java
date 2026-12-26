package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.application.usecase.ListingPublicationCommandUseCase;

/**
 * The archives racing the put live, the pause and each other on PostgreSQL (listing-publish US-5 AC-6, E-9; E06-S9 spec
 * section 3.4, E06S9-D7, D8; ST-12). The first side runs inside {@link AgreementStopApiTestBase.Hold}, or waits on a table
 * a {@code Hold} keeps, until the hold closes; the second is sent on the same data version from another thread, shown
 * waiting in {@code pg_locks} of this database, and answers once the hold is closed. A sleep proves no order
 * (testing.md); a Linux run is required before the issue closes (SV-068). Needs Docker.
 */
class ListingArchiveConcurrencyPostgresTest extends ListingArchiveApiTestBase {

	@Autowired
	ListingPublicationCommandUseCase publications;

	@Override
	String phonePrefix() {
		return "0889";
	}

	/**
	 * E06S9-D7: a put live of the waiting revision held, then a person's archive on the same version: 409 CONCURRENT_
	 * MODIFICATION, the listing shown from the put live's commit; the archive sent again on the new version archives it.
	 */
	@Test
	void putLiveHeld_archiveStaleThenArchived() throws Exception {
		String listingId = liveWithWaiting().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> archiving;
		try (HeldCommand hold = new HeldCommand(
				() -> publications.putLive(putLiveCommand(listingId, 2, version), saleViewer()))) {
			archiving = executor.submit(() -> archive(sale, listingId, archiveBody(version, "OTHER", null)));
			awaitWaiters(1);
			assertFalse(archiving.isDone(), "the archive finished while the put live held the listing row");
		}

		Result answer = archiving.get(60, TimeUnit.SECONDS);

		Result shown = publicRead(publicCodeOf(listingId));
		assertAll(
				() -> assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer)),
				() -> assertNull(archiveRow(listingId)),
				() -> assertEquals(List.of("PUBLISHED", "REPLACED", "LIVE"), List.of(state(listingId),
						revisionStatus(listingId, 1), revisionStatus(listingId, 2))),
				() -> assertEquals(200, shown.status(), shown.rawBody()),
				() -> assertEquals(TITLE, shown.body().path("title").asString()));

		Result again = archive(sale, listingId, archiveBody(versionOf(listingId), "OTHER", null));

		assertEquals(200, again.status(), again.rawBody());
		assertEquals("ARCHIVED", again.body().path("state").asString());
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());
	}

	/** US-5 AC-6: an archive committed first; the Sale's put live on the same version: 409 LISTING_ARCHIVED. */
	@Test
	void archiveCommittedFirst_putLiveListingArchived() throws Exception {
		String listingId = waitingApproval().listingId();
		long version = versionOf(listingId);

		ok(archive(sale, listingId, archiveBody(version, "OTHER", null)));
		Result putLive = putLive(sale, listingId, "1", version);

		assertAll(
				() -> assertEquals("409 LISTING_ARCHIVED", codeOf(putLive)),
				() -> assertEquals("CANCELLED", revisionStatus(listingId, 1)),
				() -> assertEquals(0, publicationRows(listingId)),
				() -> assertEquals(404, publicRead(publicCodeOf(listingId)).status()));
	}

	/**
	 * E06S9-D8: a pause read the standing before the agreement ended and waits at its working set; the job's system archive
	 * locks the row and waits too; after the release the pause's guarded update waits for the job's commit: the pause
	 * 409 CONCURRENT_MODIFICATION, the listing stored archived by the system from Published, no pause row.
	 */
	@Test
	void pauseReadBeforeEnd_systemArchiveHoldsRow_pauseConcurrent() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		long version = versionOf(listingId);
		evaluation.runOnce();
		Future<Result> pausing;
		Future<?> running;
		try (Hold revisions = holdListingRevisions()) {
			pausing = executor.submit(() -> pause(sale, listingId, pauseBody(version, "OTHER", STOP_NOTE)));
			awaitWaiters(1);
			expiredYesterday(drafting);
			running = executor.submit(() -> evaluation.runOnce());
			awaitWaiters(2);
			assertFalse(pausing.isDone(), "the pause finished while the revisions table was held");
			assertFalse(running.isDone(), "the job finished while the revisions table was held");
		}

		running.get(60, TimeUnit.SECONDS);
		Result paused = pausing.get(60, TimeUnit.SECONDS);

		Map<String, Object> row = archiveRow(listingId);
		assertNotNull(row, "the system archive");
		assertAll(
				() -> assertEquals("409 CONCURRENT_MODIFICATION", codeOf(paused)),
				() -> assertEquals("ARCHIVED", state(listingId)),
				() -> assertEquals(List.of("AGREEMENT_ENDED", "PUBLISHED"), List.of(row.get("reason_group"),
						row.get("state_before"))),
				() -> assertNull(row.get("archived_by")),
				() -> assertEquals(List.of(), pauseRows(listingId)),
				() -> assertEquals(0, publicationRows(listingId)),
				() -> assertEquals(404, publicRead(publicCodeOf(listingId)).status()));
	}

	/** E06S9-D5, D8: a pause committed first; the agreement ends; the job archives over it, the pause kept open. */
	@Test
	void pauseCommittedFirst_systemArchiveArchivesOver() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE)));
		expiredYesterday(drafting);

		evaluation.runOnce();

		Map<String, Object> row = archiveRow(listingId);
		assertNotNull(row, "the system archive");
		assertAll(
				() -> assertEquals("ARCHIVED", state(listingId)),
				() -> assertEquals(List.of("AGREEMENT_ENDED", "PAUSED"), List.of(row.get("reason_group"),
						row.get("state_before"))),
				() -> assertNotNull(openPause(listingId), "the pause stays open"),
				() -> assertEquals(0, publicationRows(listingId)),
				() -> assertEquals(404, publicRead(publicCodeOf(listingId)).status()));
	}

	/**
	 * E06S9-D8 step (4): the job's system archive held at its history insert, then E05's consumer for the unit waits at
	 * the row lock; after the release it finds the listing stored archived and stores nothing: one archive row, one
	 * LISTING_ARCHIVED row, one event.
	 */
	@Test
	void jobHeldConsumerSecond_oneArchiveRecord() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		evaluation.runOnce();
		expiredYesterday(drafting);
		clearListingEventRows(listingId);
		Future<?> running;
		Future<?> consuming;
		try (Hold history = holdListingHistory()) {
			running = executor.submit(() -> evaluation.runOnce());
			awaitWaiters(1);
			consuming = executor.submit(() -> signals.signalUnit(drafting.chain().unitId()));
			awaitWaiters(2);
			assertFalse(consuming.isDone(), "the consumer finished while the job held the listing row");
		}

		running.get(60, TimeUnit.SECONDS);
		assertDoesNotThrow(() -> consuming.get(60, TimeUnit.SECONDS));

		assertAll(
				() -> assertEquals(1, count("select count(*) from listing_archives where listing_id = ?", listingId)),
				() -> assertEquals(1, history(listingId).stream().filter(entry -> entry.startsWith("LISTING_ARCHIVED"))
						.count()),
				() -> assertEquals(List.of(eventRow(listingId)), listingEventRows(listingId)));
	}
}
