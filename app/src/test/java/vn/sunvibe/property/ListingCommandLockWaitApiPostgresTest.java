package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.property.ListingLockWaits.AGREEMENT;
import static vn.sunvibe.property.ListingLockWaits.LISTING;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.property.ListingLockWaits.Command;
import vn.sunvibe.property.ListingLockWaits.Timed;

/**
 * How long a command of a listing, of its revisions, its review, its publication and its stops waits for a lock that another
 * transaction holds (SV-472), with three seconds for each wait and seven for the whole here: over HTTP, the lock held on
 * another connection. The photos are in {@link ListingPhotoLockWaitApiPostgresTest}. Needs Docker.
 */
@TestPropertySource(properties = { "app.command.lock-wait=3s", "app.command.bound=7s" })
@ExtendWith(OutputCaptureExtension.class)
class ListingCommandLockWaitApiPostgresTest extends ListingArchiveApiTestBase {

	/** The commands, each with what the log calls it and its answer when nothing is in the way. */
	private enum Sent {
		CREATE_BEHIND_THE_AGREEMENT("listing creation", 201),
		CREATE_BESIDE_ANOTHER("listing creation", 409),
		REVISION("listing revision start", 201),
		CONTENT("listing content save", 200),
		TERMS("listing terms capture", 200),
		SUBMISSION("listing submission", 200),
		WITHDRAWAL("listing withdrawal", 200),
		COPY("listing revision copy", 201),
		FRESHNESS("listing freshness record", 201),
		FRESHNESS_PUT_LIVE_BEHIND_THE_AGREEMENT("listing freshness record", 201),
		APPROVAL("listing review decision", 200),
		APPROVAL_BEHIND_THE_AGREEMENT("listing review decision", 200),
		RETURN("listing review decision", 200),
		PUT_LIVE("listing put live", 200),
		PUT_LIVE_BEHIND_THE_AGREEMENT("listing put live", 200),
		PAUSE("listing pause", 200),
		RESUMPTION("listing resumption", 200),
		RESUMPTION_BEHIND_THE_AGREEMENT("listing resumption", 200),
		REINSTATEMENT("listing reinstatement", 200),
		REINSTATEMENT_TO_PAUSED("listing reinstatement", 200),
		ARCHIVE("listing archive", 200);

		private final String logged;
		private final int done;

		Sent(String logged, int done) {
			this.logged = logged;
			this.done = done;
		}
	}

	private ListingLockWaits waits;

	@Override
	String phonePrefix() {
		return "0828";
	}

	@BeforeAll
	void startClock() {
		waits = new ListingLockWaits(jdbc);
	}

	@AfterAll
	void stopClock() {
		waits.close();
	}

	@ParameterizedTest
	@EnumSource
	void command_lockHeldByAnotherTransaction_isToldSo_storesNothing_andIsDoneLater(Sent sent, CapturedOutput output)
			throws Exception {
		Command command = command(sent);
		String before = waits.storedRows();
		int logged = output.getAll().length();

		try (AutoCloseable held = command.hold().call()) {
			Timed refused = waits.whileHeld(held, command.call());

			ListingLockWaits.assertRefusedInTime(refused);
			assertEquals(before, waits.storedRows());
		}

		ListingLockWaits.assertOneWarning(output.getAll().substring(logged), sent.logged, command.values());
		Result again = command.call().call();
		assertEquals(sent.done, again.status(), again.rawBody());
	}

	/** E05's writer of the agreement does not hold an urgent unpublish up: it needs the listing's row only. */
	@Test
	void takedown_agreementHeld_isDoneAtOnce() throws Exception {
		Drafting drafting = liveListing();
		Callable<Result> takedown = takedown(drafting.listingId());

		try (Hold held = new Hold(AGREEMENT, drafting.chain().agreementId())) {
			Timed done = waits.whileHeld(held, takedown);

			assertEquals(200, done.answer().status(), done.answer().rawBody());
			assertTrue(done.millis() < 2_500, "ended after " + done.millis() + " ms");
		}
	}

	/** Held for the whole time of a command, it answers clearly, and the next press does it. */
	@Test
	void takedown_listingHeldLongerThanItsBound_isToldSo_andIsDoneLater(CapturedOutput output) throws Exception {
		String listingId = live();
		Callable<Result> takedown = takedown(listingId);
		String before = waits.storedRows();
		int logged = output.getAll().length();

		try (Hold held = new Hold(LISTING, listingId)) {
			Timed refused = waits.whileHeld(held, takedown);

			ListingLockWaits.assertChangeInProgress(refused);
			assertTrue(refused.millis() >= 5_500 && refused.millis() < 7_800, "ended after " + refused.millis() + " ms");
			assertEquals(before, waits.storedRows());
		}

		assertTrue(output.getAll().substring(logged).contains(
				"A listing takedown was refused: it did not end in time"));
		assertEquals(200, takedown.call().status());
	}

	/** An urgent unpublish waits longer than the other commands, and is done when the other transactions end. */
	@Test
	void takedown_listingLetGoWithinTheWait_isDone() throws Exception {
		String listingId = live();
		Callable<Result> takedown = takedown(listingId);

		try (Hold held = new Hold(LISTING, listingId)) {
			waits.releaseAfter(held, 4_500);
			Timed done = ListingLockWaits.timed(takedown);

			assertEquals(200, done.answer().status(), done.answer().rawBody());
			assertTrue(done.millis() >= 1_000, "ended after " + done.millis() + " ms");
		}
		assertEquals("URGENTLY_UNPUBLISHED", state(listingId));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());
	}

	/**
	 * A put live that waits for the agreement holds the listing meanwhile. It gives up before an urgent unpublish sent
	 * after it does, so the listing is unpublished while the agreement is still held.
	 */
	@Test
	void takedown_behindAPutLiveThatWaitsForTheAgreement_wins() throws Exception {
		Drafting drafting = liveWithWaiting();
		String listingId = drafting.listingId();
		long version = versionOf(listingId);
		Callable<Result> takedown = takedown(listingId);

		try (Hold held = new Hold(AGREEMENT, drafting.chain().agreementId())) {
			ScheduledFuture<?> letGo = waits.releaseAfter(held, ListingLockWaits.LET_GO_MILLIS);
			Future<Timed> putLive = executor.submit(() -> ListingLockWaits.timed(() -> putLive(sale, listingId, "2",
					version)));
			awaitWaiters(1);
			// The put live's three seconds end that much before those of the unpublish
			Thread.sleep(1_000);
			Timed done = ListingLockWaits.timed(takedown);
			letGo.cancel(false);

			assertEquals(200, done.answer().status(), done.answer().rawBody());
			ListingLockWaits.assertRefusedInTime(putLive.get(60, TimeUnit.SECONDS));
		}
		assertEquals("URGENTLY_UNPUBLISHED", state(listingId));
		assertEquals("APPROVED", revisionStatus(listingId, 2));
		assertEquals(404, publicRead(publicCodeOf(listingId)).status());
	}

	// ==================== the requests ====================

	private Command command(Sent sent) throws Exception {
		return switch (sent) {
			case CREATE_BEHIND_THE_AGREEMENT -> {
				String agreementId = inEffect().agreementId();
				yield new Command(() -> createListing(sale, agreementId), () -> new Hold(AGREEMENT, agreementId),
						List.of(agreementId));
			}
			case CREATE_BESIDE_ANOTHER -> {
				Chain chain = inEffect();
				yield new Command(() -> createListing(sale, chain.agreementId()),
						() -> new Hold(() -> insertListing(chain)), List.of(chain.agreementId()));
			}
			case REVISION -> {
				String listingId = live();
				long version = versionOf(listingId);
				yield ofListing(listingId, () -> startRevision(sale, listingId, version));
			}
			case CONTENT -> {
				String listingId = listingInEffect().listingId();
				Map<String, Object> body = completeContentBody(versionOf(listingId));
				yield ofListing(listingId, () -> saveContent(sale, listingId, "1", body));
			}
			case TERMS -> {
				String listingId = listingInEffect().listingId();
				long version = versionOf(listingId);
				yield ofListing(listingId, () -> captureTerms(sale, listingId, "1", version, "IN_EFFECT"));
			}
			case SUBMISSION -> {
				Drafting drafting = listingInEffect();
				completeDraft(drafting);
				long version = versionOf(drafting.listingId());
				yield ofListing(drafting.listingId(), () -> submit(sale, drafting.listingId(), "1", version));
			}
			case WITHDRAWAL -> {
				String listingId = pending();
				long version = versionOf(listingId);
				yield ofListing(listingId, () -> withdraw(sale, listingId, "1", version));
			}
			case COPY -> {
				String listingId = pending();
				decided(reviewer, listingId, "1", returned(listingId));
				long version = versionOf(listingId);
				yield ofListing(listingId, () -> copy(sale, listingId, "1", version));
			}
			case FRESHNESS -> {
				String listingId = live();
				Map<String, Object> body = validRecord(versionOf(listingId));
				yield ofListing(listingId, () -> recordFreshness(sale, listingId, body));
			}
			case FRESHNESS_PUT_LIVE_BEHIND_THE_AGREEMENT -> {
				Drafting drafting = waitingApproval();
				Map<String, Object> body = validRecord(versionOf(drafting.listingId()));
				yield behindAgreement(drafting, () -> recordFreshness(sale, drafting.listingId(), body));
			}
			case APPROVAL -> {
				String listingId = pending();
				Map<String, Object> body = approval(versionOf(listingId));
				yield ofListing(listingId, () -> decide(reviewer, listingId, "1", body));
			}
			case APPROVAL_BEHIND_THE_AGREEMENT -> {
				Drafting drafting = pendingDrafting();
				Map<String, Object> body = approval(versionOf(drafting.listingId()));
				yield behindAgreement(drafting, () -> decide(reviewer, drafting.listingId(), "1", body));
			}
			case RETURN -> {
				String listingId = pending();
				Map<String, Object> body = returned(listingId);
				yield ofListing(listingId, () -> decide(reviewer, listingId, "1", body));
			}
			case PUT_LIVE, PUT_LIVE_BEHIND_THE_AGREEMENT -> {
				Drafting drafting = waitingApproval();
				long version = versionOf(drafting.listingId());
				Callable<Result> call = () -> putLive(sale, drafting.listingId(), "1", version);
				yield sent == Sent.PUT_LIVE ? ofListing(drafting.listingId(), call) : behindAgreement(drafting, call);
			}
			case PAUSE -> {
				String listingId = live();
				Map<String, Object> body = pauseBody(versionOf(listingId), "OTHER", STOP_NOTE);
				yield ofListing(listingId, () -> pause(sale, listingId, body));
			}
			case RESUMPTION, RESUMPTION_BEHIND_THE_AGREEMENT -> {
				Drafting drafting = paused();
				Map<String, Object> body = resumptionBody(versionOf(drafting.listingId()));
				Callable<Result> call = () -> resume(sale, drafting.listingId(), body);
				yield sent == Sent.RESUMPTION ? ofListing(drafting.listingId(), call) : behindAgreement(drafting, call);
			}
			case REINSTATEMENT, REINSTATEMENT_TO_PAUSED -> {
				String listingId = takenDownFrom(sent == Sent.REINSTATEMENT ? "PUBLISHED" : "PAUSED").listingId();
				Map<String, Object> body = reinstatementBody(versionOf(listingId), REINSTATEMENT_NOTE);
				yield ofListing(listingId, () -> reinstate(reviewer, listingId, body));
			}
			case ARCHIVE -> {
				String listingId = live();
				Map<String, Object> body = archiveBody(versionOf(listingId), "OTHER", null);
				yield ofListing(listingId, () -> archive(sale, listingId, body));
			}
		};
	}

	private String live() throws Exception {
		String listingId = liveListing().listingId();
		clearListingEventRows(listingId);
		return listingId;
	}

	/** The urgent unpublish on the version stored now, sent again as often as it is called. */
	private Callable<Result> takedown(String listingId) {
		Map<String, Object> body = takedownBody(versionOf(listingId), "COMPLAINT", TAKEDOWN_NOTE);
		return () -> takeDown(manager, listingId, body);
	}

	private Map<String, Object> returned(String listingId) {
		return returnBody(versionOf(listingId), List.of("CONTENT_MISMATCH"), NOTE);
	}

	private Command ofListing(String listingId, Callable<Result> call) {
		return new Command(call, () -> new Hold(LISTING, listingId), List.of(listingId));
	}

	private Command behindAgreement(Drafting drafting, Callable<Result> call) {
		return new Command(call, () -> new Hold(AGREEMENT, drafting.chain().agreementId()),
				List.of(drafting.listingId(), drafting.chain().agreementId()));
	}

	/** Another listing of the agreement, not committed yet. */
	private void insertListing(Chain chain) {
		Timestamp at = Timestamp.from(Instant.now());
		jdbc.update("insert into listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at, row_version) values (?, 'TD-2222-2222', ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED',"
				+ " ?, ?, ?, 0)", ids.generateId(), chain.unitId(), chain.agreementId(), sale.userId(), at, at);
	}
}
