package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.application.command.FreshnessRecordCommand;
import vn.sunvibe.listing.core.application.command.ListingPauseCommand;
import vn.sunvibe.listing.core.application.command.ListingReinstateCommand;
import vn.sunvibe.listing.core.application.command.ListingResumeCommand;
import vn.sunvibe.listing.core.application.command.ListingTakedownCommand;
import vn.sunvibe.listing.core.application.command.RevisionDecisionCommand;
import vn.sunvibe.listing.core.application.usecase.ListingPublicationCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingReviewCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingStopCommandUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingViewer;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessChannel;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessOutcome;
import vn.sunvibe.listing.core.domain.model.listing.ReviewCheck;
import vn.sunvibe.listing.core.domain.model.listing.ReviewOutcome;

/**
 * The stop commands racing the put live, E05's stops and each other on PostgreSQL (listing-publish US-8 AC-5, BR-12;
 * listing BR-3; E06-S8 spec section 7.1, E06S8-D6, D8; ST-12, ST-13, ST-20). The first command runs through its use case
 * inside {@link AgreementStopApiTestBase.Hold}, which keeps its transaction and its locks until closed; the second is sent
 * over HTTP on the same data version from another thread, shown waiting in {@code pg_locks} of this database, and answers
 * once the hold is closed. "Again" is the same command sent on the version after the first committed. A sleep proves no
 * order (testing.md); a Linux run is required before the issue closes (SV-068). Needs Docker.
 */
class ListingStopConcurrencyPostgresTest extends ListingStopApiTestBase {

	@Autowired
	ListingStopCommandUseCase stops;

	@Autowired
	ListingPublicationCommandUseCase publications;

	@Autowired
	ListingReviewCommandUseCase reviewCommands;

	@Override
	String phonePrefix() {
		return "0881";
	}

	// ==================== leave first (A1 to A6) ====================

	/** A1: a pause held, then the Sale's put live of the waiting revision: 409; again: PUT_LIVE_REFUSED LISTING_STATE. */
	@Test
	void leaveFirst_pauseHeld_salePutLiveStaleThenRefused() throws Exception {
		String listingId = liveWithWaiting().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> putLive;
		try (HeldCommand hold = new HeldCommand(() -> stops.pause(pauseCommand(listingId, version), saleViewer()))) {
			putLive = executor.submit(() -> putLive(sale, listingId, "2", version));
			awaitWaiters(1);
			assertFalse(putLive.isDone(), "the put live finished while the pause held the listing row");
		}

		Result answer = putLive.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of("LIVE", "APPROVED", "PAUSED"), List.of(revisionStatus(listingId, 1),
				revisionStatus(listingId, 2), state(listingId)));
		assertEquals(0, publicationRows(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());

		Result again = putLive(sale, listingId, "2", versionOf(listingId));

		assertEquals("409 PUT_LIVE_REFUSED [reasons.LISTING_STATE]", codeAndFields(again));
		assertEquals("APPROVED", revisionStatus(listingId, 2));
	}

	/** A2: a pause held, then an approval of the listing's Pending review revision: 409; again: APPROVED, nothing live. */
	@Test
	void leaveFirst_pauseHeld_approvalStaleThenApprovedNothingLive() throws Exception {
		String listingId = liveWithPending();
		long version = versionOf(listingId);
		int decisions = decisionRows(listingId);
		clearListingEventRows(listingId);
		Future<Result> approval;
		try (HeldCommand hold = new HeldCommand(() -> stops.pause(pauseCommand(listingId, version), saleViewer()))) {
			approval = executor.submit(() -> decide(reviewer, listingId, "2", approval(version)));
			awaitWaiters(1);
			assertFalse(approval.isDone(), "the approval finished while the pause held the listing row");
		}

		Result answer = approval.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of("LIVE", "PENDING_REVIEW", "PAUSED"), List.of(revisionStatus(listingId, 1),
				revisionStatus(listingId, 2), state(listingId)));
		// revision 1's approval of the set-up is the listing's one decision row; the refused approval adds none
		assertEquals(decisions, decisionRows(listingId));
		assertEquals(0, publicationRows(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());

		Result again = decide(reviewer, listingId, "2", approval(versionOf(listingId)));

		assertEquals(200, again.status(), again.rawBody());
		assertEquals("APPROVED", again.body().path("status").asString(), again.rawBody());
		assertEquals(List.of("LIVE", "APPROVED", "PAUSED"), List.of(revisionStatus(listingId, 1),
				revisionStatus(listingId, 2), state(listingId)));
	}

	/** A3: a pause held, then a valid freshness record: 409, no record; again: 201 valid, nothing live. */
	@Test
	void leaveFirst_pauseHeld_validRecordStaleThenNothingLive() throws Exception {
		String listingId = liveWithWaiting().listingId();
		long version = versionOf(listingId);
		List<String> records = freshnessRecords(listingId);
		clearListingEventRows(listingId);
		Future<Result> record;
		try (HeldCommand hold = new HeldCommand(() -> stops.pause(pauseCommand(listingId, version), saleViewer()))) {
			record = executor.submit(() -> recordFreshness(sale, listingId, validRecord(version)));
			awaitWaiters(1);
			assertFalse(record.isDone(), "the record finished while the pause held the listing row");
		}

		Result answer = record.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(records, freshnessRecords(listingId));
		assertEquals(List.of("APPROVED", "PAUSED"), List.of(revisionStatus(listingId, 2), state(listingId)));
		assertEquals(0, publicationRows(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());

		Result again = recordFreshness(sale, listingId, validRecord(versionOf(listingId)));

		assertEquals(201, again.status(), again.rawBody());
		assertTrue(again.body().path("valid").asBoolean(), again.rawBody());
		assertEquals(List.of("APPROVED", "PAUSED"), List.of(revisionStatus(listingId, 2), state(listingId)));
	}

	/** A4: an urgent unpublish of a Published listing held, then the Sale's put live: 409; again: LISTING_STATE. */
	@Test
	void leaveFirst_takedownHeld_salePutLiveStaleThenRefused() throws Exception {
		String listingId = liveWithWaiting().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> putLive;
		try (HeldCommand hold = new HeldCommand(
				() -> stops.takeDown(takedownCommand(listingId, version), managerViewer()))) {
			putLive = executor.submit(() -> putLive(sale, listingId, "2", version));
			awaitWaiters(1);
			assertFalse(putLive.isDone(), "the put live finished while the urgent unpublish held the listing row");
		}

		Result answer = putLive.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of("LIVE", "APPROVED", "URGENTLY_UNPUBLISHED"), List.of(revisionStatus(listingId, 1),
				revisionStatus(listingId, 2), state(listingId)));
		assertEquals(0, publicationRows(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());

		Result again = putLive(sale, listingId, "2", versionOf(listingId));

		assertEquals("409 PUT_LIVE_REFUSED [reasons.LISTING_STATE]", codeAndFields(again));
		assertEquals("APPROVED", revisionStatus(listingId, 2));
	}

	/**
	 * A5: an urgent unpublish of an Unpublished listing held, whose Pending review revision an approval would otherwise
	 * have put live: the approval 409; again: APPROVED, nothing live.
	 */
	@Test
	void leaveFirst_takedownHeld_approvalStaleThenApprovedNothingLive() throws Exception {
		String listingId = pendingWithConfirmation();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> approval;
		try (HeldCommand hold = new HeldCommand(
				() -> stops.takeDown(takedownCommand(listingId, version), managerViewer()))) {
			approval = executor.submit(() -> decide(reviewer, listingId, "1", approval(version)));
			awaitWaiters(1);
			assertFalse(approval.isDone(), "the approval finished while the urgent unpublish held the listing row");
		}

		Result answer = approval.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of("PENDING_REVIEW", "URGENTLY_UNPUBLISHED"), List.of(revisionStatus(listingId, 1),
				state(listingId)));
		assertEquals(0, decisionRows(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());

		Result again = decide(reviewer, listingId, "1", approval(versionOf(listingId)));

		assertEquals(200, again.status(), again.rawBody());
		assertEquals("APPROVED", again.body().path("status").asString(), again.rawBody());
		assertEquals(List.of("APPROVED", "URGENTLY_UNPUBLISHED"), List.of(revisionStatus(listingId, 1),
				state(listingId)));
	}

	/**
	 * A6: an urgent unpublish of an Unpublished listing held, whose waiting Approved revision a valid record would
	 * otherwise have put live: the record 409; again: 201 valid, nothing live.
	 */
	@Test
	void leaveFirst_takedownHeld_validRecordStaleThenNothingLive() throws Exception {
		String listingId = waitingApproval().listingId();
		long version = versionOf(listingId);
		List<String> records = freshnessRecords(listingId);
		clearListingEventRows(listingId);
		Future<Result> record;
		try (HeldCommand hold = new HeldCommand(
				() -> stops.takeDown(takedownCommand(listingId, version), managerViewer()))) {
			record = executor.submit(() -> recordFreshness(sale, listingId, validRecord(version)));
			awaitWaiters(1);
			assertFalse(record.isDone(), "the record finished while the urgent unpublish held the listing row");
		}

		Result answer = record.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(records, freshnessRecords(listingId));
		assertEquals(List.of("APPROVED", "URGENTLY_UNPUBLISHED"), List.of(revisionStatus(listingId, 1),
				state(listingId)));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());

		Result again = recordFreshness(sale, listingId, validRecord(versionOf(listingId)));

		assertEquals(201, again.status(), again.rawBody());
		assertTrue(again.body().path("valid").asBoolean(), again.rawBody());
		assertEquals(List.of("APPROVED", "URGENTLY_UNPUBLISHED"), List.of(revisionStatus(listingId, 1),
				state(listingId)));
	}

	// ==================== put live first (B1 to B5) ====================

	/**
	 * B1: the Sale's put live of the waiting revision held, then a pause on the same version: 409, nothing of it written;
	 * the new revision shown until the pause is sent again; again: PAUSED, hidden.
	 */
	@Test
	void putLiveFirst_salePutLiveHeld_pauseStaleThenPaused() throws Exception {
		String listingId = liveWithWaiting().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> pausing;
		try (HeldCommand hold = new HeldCommand(
				() -> publications.putLive(putLiveCommand(listingId, 2, version), saleViewer()))) {
			pausing = executor.submit(() -> pause(sale, listingId, pauseBody(version, "OTHER", STOP_NOTE)));
			awaitWaiters(1);
			assertFalse(pausing.isDone(), "the pause finished while the put live held the listing row");
		}

		Result answer = pausing.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of(), pauseRows(listingId));
		assertEquals(List.of("REPLACED", "LIVE", "PUBLISHED"), List.of(revisionStatus(listingId, 1),
				revisionStatus(listingId, 2), state(listingId)));
		Result shown = publicRead(publicCodeOf(listingId));
		assertEquals(200, shown.status(), shown.rawBody());
		assertEquals(revisionTitle(listingId, 2), shown.body().path("title").asString());

		Result again = pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE));

		assertEquals(200, again.status(), again.rawBody());
		assertEquals("PAUSED", again.body().path("state").asString());
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());
	}

	/** B2: the Sale's put live of an Unpublished listing held, then an urgent unpublish: 409; again: from PUBLISHED. */
	@Test
	void putLiveFirst_unpublishedPutLiveHeld_takedownStaleThenFromPublished() throws Exception {
		String listingId = waitingApproval().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> takingDown;
		try (HeldCommand hold = new HeldCommand(
				() -> publications.putLive(putLiveCommand(listingId, 1, version), saleViewer()))) {
			takingDown = executor.submit(() -> takeDown(manager, listingId, takedownBody(version, "COMPLAINT",
					TAKEDOWN_NOTE)));
			awaitWaiters(1);
			assertFalse(takingDown.isDone(), "the urgent unpublish finished while the put live held the listing row");
		}

		Result answer = takingDown.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of(), takedownRows(listingId));
		assertEquals(List.of("LIVE", "PUBLISHED"), List.of(revisionStatus(listingId, 1), state(listingId)));
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());

		Result again = takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE));

		assertEquals(200, again.status(), again.rawBody());
		assertEquals("PUBLISHED", openTakedown(listingId).get("state_before"));
	}

	/** B3: an approval held whose try puts the revision live, then an urgent unpublish: 409; again: 200. */
	@Test
	void putLiveFirst_approvalHeld_takedownStaleThenDone() throws Exception {
		String listingId = pendingWithConfirmation();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> takingDown;
		try (HeldCommand hold = new HeldCommand(() -> reviewCommands.decide(approvalCommand(listingId, 1, version),
				reviewerViewer()))) {
			takingDown = executor.submit(() -> takeDown(manager, listingId, takedownBody(version, "COMPLAINT",
					TAKEDOWN_NOTE)));
			awaitWaiters(1);
			assertFalse(takingDown.isDone(), "the urgent unpublish finished while the approval held the listing row");
		}

		Result answer = takingDown.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of(), takedownRows(listingId));
		assertEquals(List.of("LIVE", "PUBLISHED"), List.of(revisionStatus(listingId, 1), state(listingId)));
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());

		Result again = takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE));

		assertEquals(200, again.status(), again.rawBody());
		assertEquals("URGENTLY_UNPUBLISHED", again.body().path("state").asString());
	}

	/** B4: a valid record held whose try puts the waiting revision live, then a pause: 409; again: 200. */
	@Test
	void putLiveFirst_validRecordHeld_pauseStaleThenDone() throws Exception {
		String listingId = liveWithWaiting().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> pausing;
		try (HeldCommand hold = new HeldCommand(
				() -> listingCommands.recordFreshness(new FreshnessRecordCommand(listingId, version,
				FreshnessChannel.CALL, FreshnessOutcome.AVAILABLE, true, true, null), saleViewer()))) {
			pausing = executor.submit(() -> pause(sale, listingId, pauseBody(version, "OTHER", STOP_NOTE)));
			awaitWaiters(1);
			assertFalse(pausing.isDone(), "the pause finished while the record held the listing row");
		}

		Result answer = pausing.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		// the valid record's two rows: its signal now and the one due at its deadline (E06S7-D12)
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId), dueEventRow(listingId)));
		assertEquals(List.of(), pauseRows(listingId));
		assertEquals(List.of("LIVE", "PUBLISHED"), List.of(revisionStatus(listingId, 2), state(listingId)));
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());

		Result again = pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE));

		assertEquals(200, again.status(), again.rawBody());
		assertEquals("PAUSED", again.body().path("state").asString());
	}

	/** B5: a resume held, then an urgent unpublish on the Paused version: 409; again: from PUBLISHED. */
	@Test
	void putLiveFirst_resumeHeld_takedownStaleThenFromPublished() throws Exception {
		String listingId = paused().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> takingDown;
		try (HeldCommand hold = new HeldCommand(
				() -> stops.resume(new ListingResumeCommand(listingId, version), saleViewer()))) {
			takingDown = executor.submit(() -> takeDown(manager, listingId, takedownBody(version, "COMPLAINT",
					TAKEDOWN_NOTE)));
			awaitWaiters(1);
			assertFalse(takingDown.isDone(), "the urgent unpublish finished while the resume held the listing row");
		}

		Result answer = takingDown.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of(), takedownRows(listingId));
		assertEquals("PUBLISHED", state(listingId));
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());

		Result again = takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE));

		assertEquals(200, again.status(), again.rawBody());
		assertEquals("PUBLISHED", openTakedown(listingId).get("state_before"));
	}

	// ==================== E05 (E1 to E5) ====================

	/** E1: a suspension committed first, then a resume: PUBLISHED, nothing goes live, ADVERTISING_RIGHT, hidden. */
	@Test
	void e05_suspensionFirst_resumeCommitsHidden() throws Exception {
		Drafting drafting = liveWithWaiting();
		String listingId = drafting.listingId();
		ok(pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE)));
		suspended(manager, drafting.chain().agreementId());

		Result answer = resume(sale, listingId, resumptionBody(versionOf(listingId)));

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.body().path("wentLiveRevisionNo").isNull(), answer.rawBody());
		assertEquals("PUBLISHED", answer.body().path("state").asString());
		assertEquals(List.of("ADVERTISING_RIGHT"), approvedReasons(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());
	}

	/** E2: a resume held with its share lock, then a suspension: it waits, then commits; hidden from its commit. */
	@Test
	void e05_resumeHeld_suspensionWaitsThenHides() throws Exception {
		Drafting drafting = paused();
		String listingId = drafting.listingId();
		String agreementId = drafting.chain().agreementId();
		long version = versionOf(listingId);
		Future<Result> suspension;
		try (HeldCommand hold = new HeldCommand(
				() -> stops.resume(new ListingResumeCommand(listingId, version), saleViewer()))) {
			suspension = executor.submit(() -> suspendAgreement(manager, agreementId, "COMPLAINT",
					"Tenant reported a different price."));
			awaitWaiters(1);
			assertFalse(suspension.isDone(), "the suspension finished while the resume held E05's share lock");
		}

		Result suspended = suspension.get(60, TimeUnit.SECONDS);

		assertEquals(204, suspended.status(), suspended.rawBody());
		assertEquals(List.of("PUBLISHED", "1"), List.of(state(listingId), String.valueOf(openSuspensions(agreementId))));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());
	}

	/** E3: E1 and E2 with a reinstatement to Published. */
	@Test
	void e05_reinstatementToPublished_bothOrders() throws Exception {
		Drafting first = liveWithWaiting();
		String suspendedFirst = first.listingId();
		ok(takeDown(manager, suspendedFirst, takedownBody(versionOf(suspendedFirst), "COMPLAINT", TAKEDOWN_NOTE)));
		suspended(manager, first.chain().agreementId());

		Result answer = reinstate(reviewer, suspendedFirst, reinstatementBody(versionOf(suspendedFirst),
				REINSTATEMENT_NOTE));

		assertEquals(200, answer.status(), answer.rawBody());
		assertTrue(answer.body().path("wentLiveRevisionNo").isNull(), answer.rawBody());
		assertEquals("PUBLISHED", answer.body().path("state").asString());
		assertEquals(List.of("ADVERTISING_RIGHT"), approvedReasons(suspendedFirst));
		assertEquals(404, publicRead(publicCodeOf(suspendedFirst)).status());

		Drafting second = takenDownFrom("PUBLISHED");
		String heldFirst = second.listingId();
		String agreementId = second.chain().agreementId();
		long version = versionOf(heldFirst);
		Future<Result> suspension;
		try (HeldCommand hold = new HeldCommand(() -> stops.reinstate(new ListingReinstateCommand(heldFirst, version,
				REINSTATEMENT_NOTE), reviewerViewer()))) {
			suspension = executor.submit(() -> suspendAgreement(manager, agreementId, "COMPLAINT",
					"Tenant reported a different price."));
			awaitWaiters(1);
			assertFalse(suspension.isDone(), "the suspension finished while the reinstatement held E05's share lock");
		}

		Result suspended = suspension.get(60, TimeUnit.SECONDS);

		assertEquals(204, suspended.status(), suspended.rawBody());
		assertEquals(List.of("PUBLISHED", "1"), List.of(state(heldFirst), String.valueOf(openSuspensions(agreementId))));
		assertEquals(404, publicRead(publicCodeOf(heldFirst)).status());
	}

	/**
	 * E4: the agreement row held as an E05 writer holds it: a pause, an urgent unpublish and a reinstatement to Paused
	 * commit while it is held (they take no share lock); a resume waits until it is released, then commits.
	 */
	@Test
	void e05_agreementRowHeld_leavesCommitResumeWaits() throws Exception {
		Drafting drafting = liveListing();
		String listingId = drafting.listingId();
		Future<Result> resumption;
		try (Hold hold = holdAgreementRow(drafting.chain().agreementId())) {
			long pauseVersion = versionOf(listingId);
			Future<Result> pausing = executor.submit(() -> pause(sale, listingId, pauseBody(pauseVersion, "OTHER",
					STOP_NOTE)));
			assertEquals(200, assertDoesNotThrow(() -> pausing.get(30, TimeUnit.SECONDS)).status(),
					"the pause commits while the agreement row is held");
			long takedownVersion = versionOf(listingId);
			Future<Result> takingDown = executor.submit(() -> takeDown(manager, listingId,
					takedownBody(takedownVersion, "COMPLAINT", TAKEDOWN_NOTE)));
			assertEquals(200, assertDoesNotThrow(() -> takingDown.get(30, TimeUnit.SECONDS)).status(),
					"the urgent unpublish commits while the agreement row is held");
			long reinstatementVersion = versionOf(listingId);
			Future<Result> reinstating = executor.submit(() -> reinstate(reviewer, listingId,
					reinstatementBody(reinstatementVersion, REINSTATEMENT_NOTE)));
			assertEquals(200, assertDoesNotThrow(() -> reinstating.get(30, TimeUnit.SECONDS)).status(),
					"the reinstatement to Paused commits while the agreement row is held");
			assertEquals("PAUSED", state(listingId));
			long resumeVersion = versionOf(listingId);
			resumption = executor.submit(() -> resume(sale, listingId, resumptionBody(resumeVersion)));
			awaitWaiters(1);
			assertFalse(resumption.isDone(), "the resume finished while the agreement row was held");
		}

		Result resumed = resumption.get(60, TimeUnit.SECONDS);

		assertEquals(200, resumed.status(), resumed.rawBody());
		assertEquals("PUBLISHED", state(listingId));
	}

	/** E5: a termination committed first: each of the four commands 409 LISTING_ARCHIVED, the manager's pause first. */
	@Test
	void e05_terminationFirst_eachCommandArchived() throws Exception {
		Drafting published = liveListing();
		Drafting pausedOne = paused();
		Drafting takenDown = takenDownFrom("PUBLISHED");
		terminated(published);
		terminated(pausedOne);
		terminated(takenDown);
		String publishedId = published.listingId();

		assertEquals("409 LISTING_ARCHIVED", codeOf(pause(manager, publishedId, pauseBody(versionOf(publishedId),
				"OTHER", STOP_NOTE))));
		assertEquals("409 LISTING_ARCHIVED", codeOf(takeDown(manager, publishedId, takedownBody(versionOf(publishedId),
				"COMPLAINT", TAKEDOWN_NOTE))));
		assertEquals("409 LISTING_ARCHIVED", codeOf(resume(manager, pausedOne.listingId(),
				resumptionBody(versionOf(pausedOne.listingId())))));
		assertEquals("409 LISTING_ARCHIVED", codeOf(reinstate(reviewer, takenDown.listingId(),
				reinstatementBody(versionOf(takenDown.listingId()), REINSTATEMENT_NOTE))));
		assertEquals(List.of("PUBLISHED", "PAUSED", "URGENTLY_UNPUBLISHED"), List.of(state(publishedId),
				state(pausedOne.listingId()), state(takenDown.listingId())));
	}

	// ==================== two stop commands (C1 to C5) ====================

	/** C1: an urgent unpublish held (Published), then a pause on the same version: 409; again: LISTING_STATE_CONFLICT. */
	@Test
	void twoStops_takedownHeld_pauseStaleThenStateConflict() throws Exception {
		String listingId = liveListing().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> pausing;
		try (HeldCommand hold = new HeldCommand(
				() -> stops.takeDown(takedownCommand(listingId, version), managerViewer()))) {
			pausing = executor.submit(() -> pause(sale, listingId, pauseBody(version, "OTHER", STOP_NOTE)));
			awaitWaiters(1);
			assertFalse(pausing.isDone(), "the pause finished while the urgent unpublish held the listing row");
		}

		Result answer = pausing.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of(), pauseRows(listingId));
		assertEquals("URGENTLY_UNPUBLISHED", state(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());

		Result again = pause(sale, listingId, pauseBody(versionOf(listingId), "OTHER", STOP_NOTE));

		assertEquals("409 LISTING_STATE_CONFLICT", codeOf(again));
	}

	/** C2: a pause held, then an urgent unpublish on the Published version: 409; again: from Paused, the pause open. */
	@Test
	void twoStops_pauseHeld_takedownStaleThenFromPaused() throws Exception {
		String listingId = liveListing().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> takingDown;
		try (HeldCommand hold = new HeldCommand(() -> stops.pause(pauseCommand(listingId, version), saleViewer()))) {
			takingDown = executor.submit(() -> takeDown(manager, listingId, takedownBody(version, "COMPLAINT",
					TAKEDOWN_NOTE)));
			awaitWaiters(1);
			assertFalse(takingDown.isDone(), "the urgent unpublish finished while the pause held the listing row");
		}

		Result answer = takingDown.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(List.of(), takedownRows(listingId));
		assertEquals("PAUSED", state(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());

		Result again = takeDown(manager, listingId, takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE));

		assertEquals(200, again.status(), again.rawBody());
		assertEquals("PAUSED", openTakedown(listingId).get("state_before"));
		assertNotNull(openPause(listingId), "the pause stays open under the urgent unpublish");
	}

	/** C3: a resume held, then an urgent unpublish on the Paused version: 409; no open pause, no takedown. */
	@Test
	void twoStops_resumeHeld_takedownStaleRecordsMatch() throws Exception {
		String listingId = paused().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> takingDown;
		try (HeldCommand hold = new HeldCommand(
				() -> stops.resume(new ListingResumeCommand(listingId, version), saleViewer()))) {
			takingDown = executor.submit(() -> takeDown(manager, listingId, takedownBody(version, "COMPLAINT",
					TAKEDOWN_NOTE)));
			awaitWaiters(1);
			assertFalse(takingDown.isDone(), "the urgent unpublish finished while the resume held the listing row");
		}

		Result answer = takingDown.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertNull(openPause(listingId), "the resume closed the pause");
		assertEquals(List.of(), takedownRows(listingId));
		assertEquals("PUBLISHED", state(listingId));
		assertEquals(200, publicRead(publicCodeOf(listingId)).status());
	}

	/**
	 * C4: a reinstatement to Paused held, then a second reinstatement by the ADMIN: 409; again: LISTING_STATE_CONFLICT.
	 * Both return to Paused, so neither takes the listing row's lock before its write.
	 */
	@Test
	void twoStops_reinstatementHeld_secondStaleThenStateConflict() throws Exception {
		String listingId = takenDownFrom("PAUSED").listingId();
		long version = versionOf(listingId);
		Future<Result> second;
		try (HeldCommand hold = new HeldCommand(() -> stops.reinstate(new ListingReinstateCommand(listingId, version,
				REINSTATEMENT_NOTE), reviewerViewer()))) {
			second = executor.submit(() -> reinstate(admin, listingId, reinstatementBody(version, REINSTATEMENT_NOTE)));
			awaitWaiters(1);
			assertFalse(second.isDone(), "the second reinstatement finished while the first held the listing row");
		}

		Result answer = second.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertNull(openTakedown(listingId), "the first reinstatement closed the takedown");
		assertEquals(reviewer.userId(), takedownRows(listingId).getFirst().get("reinstated_by"));
		assertEquals("PAUSED", state(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());

		Result again = reinstate(admin, listingId, reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE));

		assertEquals("409 LISTING_STATE_CONFLICT", codeOf(again));
	}

	/** C5: two pauses on the same version, the first held: the second 409; one pause row. */
	@Test
	void twoStops_twoPauses_secondStaleOnePauseRow() throws Exception {
		String listingId = liveListing().listingId();
		long version = versionOf(listingId);
		clearListingEventRows(listingId);
		Future<Result> second;
		try (HeldCommand hold = new HeldCommand(() -> stops.pause(pauseCommand(listingId, version), saleViewer()))) {
			second = executor.submit(() -> pause(manager, listingId, pauseBody(version, "OWNER_DEFERRAL", STOP_NOTE)));
			awaitWaiters(1);
			assertFalse(second.isDone(), "the second pause finished while the first held the listing row");
		}

		Result answer = second.get(60, TimeUnit.SECONDS);

		assertEquals("409 CONCURRENT_MODIFICATION", codeOf(answer));
		assertOnlyTheFirstWrote(listingId, version, List.of(eventRow(listingId)));
		assertEquals(1, pauseRows(listingId).size());
		assertEquals(sale.userId(), openPause(listingId).get("paused_by"));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());
	}

	// ==================== helpers ====================

	/**
	 * What a refused second command leaves: the held command's one row version step and its event rows only. The rows of
	 * one transaction may share a millisecond, where their ids are not ordered, so both sides are compared sorted.
	 */
	private void assertOnlyTheFirstWrote(String listingId, long version, List<String> firstEvents) {
		assertEquals(version + 1, versionOf(listingId), "only the held command wrote the listing row");
		assertEquals(firstEvents.stream().sorted().toList(), listingEventRows(listingId).stream().sorted().toList(),
				"only the held command's event rows");
	}

	/** A live listing whose revision 2 the Sale completed and submitted: Pending review. */
	private String liveWithPending() throws Exception {
		String listingId = liveListing().listingId();
		Result started = startRevision(sale, listingId, versionOf(listingId));
		assertEquals(201, started.status(), started.rawBody());
		ok(saveContent(sale, listingId, "2", completeContentBody(versionOf(listingId))));
		ok(captureTerms(sale, listingId, "2", versionOf(listingId), "IN_EFFECT"));
		ok(submit(sale, listingId, "2", versionOf(listingId)));
		assertEquals("PENDING_REVIEW", revisionStatus(listingId, 2));
		return listingId;
	}

	/**
	 * An Unpublished listing whose revision 1 is Pending review while every condition holds (a valid confirmation
	 * recorded): its approval would put it live.
	 */
	private String pendingWithConfirmation() throws Exception {
		String listingId = pending();
		Result recorded = recordFreshness(sale, listingId, validRecord(versionOf(listingId)));
		assertEquals(201, recorded.status(), recorded.rawBody());
		return listingId;
	}

	/** The display reasons of the listing's Approved revision in the publication read of the Sale. */
	private List<String> approvedReasons(String listingId) throws Exception {
		Result publication = ok(publication(sale, listingId));
		List<String> reasons = new ArrayList<>();
		publication.body().path("approved").path("display").path("reasons").forEach(reason -> reasons.add(
				reason.asString()));
		return reasons;
	}

	private String revisionTitle(String listingId, int revisionNo) {
		return jdbc.queryForObject("select title from listing_revisions where listing_id = ? and revision_no = ?",
				String.class, listingId, revisionNo);
	}

	private static ListingPauseCommand pauseCommand(String listingId, long version) {
		return new ListingPauseCommand(listingId, version, "OTHER", STOP_NOTE);
	}

	private static ListingTakedownCommand takedownCommand(String listingId, long version) {
		return new ListingTakedownCommand(listingId, version, "COMPLAINT", TAKEDOWN_NOTE);
	}

	private static RevisionDecisionCommand approvalCommand(String listingId, int revisionNo, long version) {
		return new RevisionDecisionCommand(listingId, revisionNo, version, ReviewOutcome.APPROVED, ReviewCheck.VERSION_2,
				List.of(), null, null);
	}

	private ListingViewer reviewerViewer() {
		return new ListingViewer(reviewer.userId(), Set.of("ROLE_LISTING_REVIEWER"));
	}

	/** The SALES_MANAGER {@code manager}, who urgently unpublishes in place of the Sale (listing BR-16). */
	private ListingViewer managerViewer() {
		return new ListingViewer(manager.userId(), Set.of("ROLE_SALES_MANAGER"));
	}
}
