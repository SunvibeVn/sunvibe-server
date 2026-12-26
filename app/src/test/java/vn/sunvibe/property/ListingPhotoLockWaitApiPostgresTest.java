package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.property.ListingLockWaits.AGREEMENT;
import static vn.sunvibe.property.ListingLockWaits.LISTING;

import java.net.http.HttpRequest;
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
 * How long a command of a listing's photos waits for a lock that another transaction holds (SV-472), as
 * {@link ListingCommandLockWaitApiPostgresTest} shows it for the other commands of a listing. Needs Docker.
 */
@TestPropertySource(properties = { "app.command.lock-wait=3s", "app.command.bound=7s" })
@ExtendWith(OutputCaptureExtension.class)
class ListingPhotoLockWaitApiPostgresTest extends ListingPhotoApiTestBase {

	/** The locks of the photos' own (E06-S11 spec 5.5): of an uploader, and of the content of a file. */
	private static final String OWN_LOCK = "select pg_advisory_xact_lock(?, hashtext(?))";
	private static final int UPLOADER_NAMESPACE = 0x4C505550;
	private static final int CONTENT_NAMESPACE = 0x4C504354;

	/** The commands, each with what the log calls it and its answer when nothing is in the way. */
	private enum Sent {
		RECORD("listing photo record", 201),
		RECORD_BEHIND_THE_AGREEMENT("listing photo record", 201),
		RECORD_BEHIND_THE_UPLOADER("listing photo record", 201),
		REMOVAL("listing photo removal", 204),
		ARRANGEMENT("listing photo arrangement", 204),
		UPLOAD("listing photo upload start", 202),
		UPLOAD_BEHIND_THE_AGREEMENT("listing photo upload start", 202),
		UPLOAD_BEHIND_THE_UPLOADER("listing photo upload start", 202),
		UPLOAD_BEHIND_THE_CONTENT("listing photo receipt", 202);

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
		return "0829";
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

	/** No wait reaches its own limit, so the bound ends the command. */
	@Test
	void record_locksHeldInTurn_endsWithinItsBound_andStoresNothing(CapturedOutput output) throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		Map<String, Object> body = photoBody(sale.userId(), PHOTO);
		String before = waits.storedRows();
		int logged = output.getAll().length();

		try (Hold listing = new Hold(LISTING, draft.listingId());
				Hold agreement = new Hold(AGREEMENT, draft.chain().agreementId());
				Hold uploader = new Hold(OWN_LOCK, UPLOADER_NAMESPACE, sale.userId())) {
			waits.releaseAfter(listing, 2_500);
			waits.releaseAfter(agreement, 5_000);
			Timed refused = waits.whileHeld(uploader, () -> createPhoto(sale, draft.listingId(), "1", body));

			ListingLockWaits.assertChangeInProgress(refused);
			// Half a second under the earliest end, which is the bound without its rounded last second; under three seconds
			// after the agreement was let go, which is where the limit of the last wait would end it
			assertTrue(refused.millis() >= 5_500 && refused.millis() < 7_800, "ended after " + refused.millis() + " ms");
			assertEquals(before, waits.storedRows());
		}
		assertTrue(output.getAll().substring(logged).contains(
				"A listing photo record was refused: it did not end in time"),
				"the bound ended it, not the wait for the uploader's lock");

		assertEquals(201, createPhoto(sale, draft.listingId(), "1", body).status());
	}

	/** The same for the start of an upload, whose last lock is the uploader's too. */
	@Test
	void uploadStart_locksHeldInTurn_endsWithinItsBound(CapturedOutput output) throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String photoId = recorded(draft.listingId());
		int logged = output.getAll().length();

		try (Hold listing = new Hold(LISTING, draft.listingId());
				Hold agreement = new Hold(AGREEMENT, draft.chain().agreementId());
				Hold uploader = new Hold(OWN_LOCK, UPLOADER_NAMESPACE, sale.userId())) {
			waits.releaseAfter(listing, 2_500);
			waits.releaseAfter(agreement, 5_000);
			Timed refused = waits.whileHeld(uploader, () -> upload(draft.listingId(), photoId));

			assertEndedByTheBound(refused, output.getAll().substring(logged), "listing photo upload start");
		}
		assertEquals(202, upload(draft.listingId(), photoId).status());
	}

	/** And for the receipt, whose last lock is that of the file's content. */
	@Test
	void receipt_locksHeldInTurn_endsWithinItsBound(CapturedOutput output) throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String photoId = recorded(draft.listingId());
		PutGate gate = photoStore.holdNextPut();
		Future<Result> upload = executor.submit(() -> upload(draft.listingId(), photoId));
		gate.awaitHeld();
		int logged = output.getAll().length();

		try (Hold listing = new Hold(LISTING, draft.listingId());
				Hold agreement = new Hold(AGREEMENT, draft.chain().agreementId());
				Hold content = new Hold(OWN_LOCK, CONTENT_NAMESPACE, sha256(PHOTO))) {
			waits.releaseAfter(listing, 2_500);
			waits.releaseAfter(agreement, 5_000);
			Timed refused = waits.whileHeld(content, () -> {
				gate.release();
				return upload.get(60, TimeUnit.SECONDS);
			});

			assertEndedByTheBound(refused, output.getAll().substring(logged), "listing photo receipt");
		}
		assertEquals(202, upload(draft.listingId(), photoId).status());
	}

	private static void assertEndedByTheBound(Timed refused, String output, String logged) {
		ListingLockWaits.assertChangeInProgress(refused);
		assertTrue(refused.millis() >= 5_500 && refused.millis() < 7_800, "ended after " + refused.millis() + " ms");
		assertTrue(output.contains("A " + logged + " was refused: it did not end in time"), "not the bound ended it");
	}

	/**
	 * The bytes are stored when the receipt finds the listing held, and so does the look at what the receipt left: the photo
	 * is given back all the same, so the request can be sent again; the object stays for the sweep (E06-S12 spec 5.5).
	 */
	@Test
	void receipt_listingHeldFromTheBytesOn_photoGivenBack_andSentAgainIsReceived() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		PutGate gate = photoStore.holdNextPut();
		Future<Timed> upload = executor.submit(() -> ListingLockWaits.timed(() -> upload(listingId, photoId)));
		gate.awaitHeld();

		try (Hold held = new Hold(LISTING, listingId)) {
			ScheduledFuture<?> letGo = waits.releaseAfter(held, 12_000);
			gate.release();
			Timed refused = upload.get(60, TimeUnit.SECONDS);
			letGo.cancel(false);

			ListingLockWaits.assertChangeInProgress(refused);
			assertAwaitingUnclaimed(photoId);
			assertEquals(List.of(), photoHistory(listingId));
			assertEquals(1, storedKeys(photoId).size());
		}

		Result again = upload(listingId, photoId);
		assertEquals(202, again.status(), again.rawBody());
		assertEquals("RECEIVED", photoRow(photoId).get("status"));
	}

	// ==================== the requests ====================

	private Command command(Sent sent) throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String listingId = draft.listingId();
		String agreementId = draft.chain().agreementId();
		return switch (sent) {
			case RECORD, RECORD_BEHIND_THE_AGREEMENT, RECORD_BEHIND_THE_UPLOADER -> {
				Map<String, Object> body = photoBody(sale.userId(), PHOTO);
				yield new Command(() -> createPhoto(sale, listingId, "1", body), switch (sent) {
					case RECORD -> listing(listingId);
					case RECORD_BEHIND_THE_AGREEMENT -> () -> new Hold(AGREEMENT, agreementId);
					default -> () -> new Hold(OWN_LOCK, UPLOADER_NAMESPACE, sale.userId());
				}, List.of(listingId, agreementId, sale.userId()));
			}
			case REMOVAL -> {
				String photoId = recorded(listingId);
				yield new Command(() -> removePhoto(sale, listingId, "1", photoId), listing(listingId),
						List.of(listingId, photoId));
			}
			case ARRANGEMENT -> {
				List<String> photoIds = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 2);
				Map<String, Object> body = arrangementBody(photoIds.reversed(), null);
				yield new Command(() -> arrangePhotos(sale, listingId, "1", body), listing(listingId), List.of(listingId));
			}
			case UPLOAD, UPLOAD_BEHIND_THE_AGREEMENT, UPLOAD_BEHIND_THE_UPLOADER, UPLOAD_BEHIND_THE_CONTENT -> {
				String photoId = recorded(listingId);
				yield new Command(() -> upload(listingId, photoId), switch (sent) {
					case UPLOAD -> listing(listingId);
					case UPLOAD_BEHIND_THE_AGREEMENT -> () -> new Hold(AGREEMENT, agreementId);
					case UPLOAD_BEHIND_THE_UPLOADER -> () -> new Hold(OWN_LOCK, UPLOADER_NAMESPACE, sale.userId());
					default -> () -> new Hold(OWN_LOCK, CONTENT_NAMESPACE, sha256(PHOTO));
				}, List.of(listingId, agreementId, photoId, sha256(PHOTO)));
			}
		};
	}

	private Callable<Hold> listing(String listingId) {
		return () -> new Hold(LISTING, listingId);
	}

	private Result upload(String listingId, String photoId) throws Exception {
		return api.send(api.request(sale, contentPath(listingId, photoId))
				.header("Content-Type", "application/octet-stream").header("Content-Digest", digest(PHOTO))
				.PUT(HttpRequest.BodyPublishers.ofByteArray(PHOTO)).build());
	}
}
