package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.ConfigurableTransactionManager;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.integration.ListingPhotoRemovalAdapter;
import vn.sunvibe.listing.core.application.query.ListingPublicView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitDisplayFacts;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoPutPort;
import vn.sunvibe.listing.core.application.shared.external.media.PublicPhotoSweepPort;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCopySignalUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCopyUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPublicPhotoSweepUseCase;
import vn.sunvibe.listing.core.application.usecase.ListingPublicQueryUseCase;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.outbox.OutboxWorker;
import vn.sunvibe.survey.MediaTestStoreReset;

/**
 * What the tests of the public photo copies over the real commands share (listing-publish E06-S14 spec 7.1):
 * {@link ListingPhotoApiTestBase} (unchanged) with photo publication on and a local public store, its folder apart from
 * the private one and its image domain on a free port of this machine; the commands that show, hide and change a listing;
 * and {@link #settle}, which does what the outbox and the loops do, on the test's thread, because both are off in the test
 * profile. The store's two views that write and list, and E05's answer, stand behind doubles that a test may hold at a
 * call and that are open otherwise. Every class on this base shares one Spring context unless it changes a property.
 * Needs Docker.
 */
@Import(ListingPhotoCopyApiTestBase.PublicPhotoDoubles.class)
@TestPropertySource(properties = {"app.security.rate-limit.enabled=false",
		"app.listing.public-media.publication-enabled=true"})
abstract class ListingPhotoCopyApiTestBase extends ListingPhotoApiTestBase {

	/** The widths of a copy's two files, as its addresses name them. */
	static final int PREVIEW = 1600;
	static final int THUMBNAIL = 400;

	/** The longest a test waits for another thread to arrive somewhere. */
	static final int WAIT_SECONDS = 30;

	private static final String PUBLIC_LISTINGS = "/api/v1/public/listings/";

	@Autowired
	GatedPublicPuts publicPuts;
	@Autowired
	GatedPublicLists publicLists;
	@Autowired
	GatedAdvertisingRight advertisingRight;
	@Autowired
	ListingPhotoCopySignalUseCase copySignals;
	@Autowired
	ListingPhotoCopyUseCase photoCopies;
	@Autowired
	ListingPublicPhotoSweepUseCase photoSweep;
	@Autowired
	ListingPublicQueryUseCase publicReads;
	@Autowired
	OutboxWorker outboxWorker;
	@Autowired
	Environment environment;

	/**
	 * Runs once for each Spring context, and the suppliers only return its two local values: a context keeps one port and
	 * one folder however often a property is read, and two contexts of this JVM never share them.
	 */
	@DynamicPropertySource
	static void publicMedia(DynamicPropertyRegistry registry) {
		String baseUrl = "http://localhost:" + freePort();
		String folder = newPublicFolder().toString();
		registry.add("app.listing.public-media.store", () -> "local");
		registry.add("app.listing.public-media.local.root", () -> folder);
		registry.add("app.listing.public-media.base-url", () -> baseUrl);
	}

	/**
	 * A photo with a copy on record cannot be deleted (E06-S14 spec 5.2), and the clean-ups this class inherits delete the
	 * listings with their photos. JUnit runs this one before them.
	 */
	@AfterEach
	void removePublicPhotos() throws IOException {
		publicPuts.open();
		publicLists.open();
		advertisingRight.open();
		jdbc.update("delete from listing_publication_photos");
		jdbc.update("delete from listing_photo_copies");
		try (Stream<Path> paths = Files.walk(publicFolder())) {
			for (Path path : paths.filter(path -> !path.equals(publicFolder())).sorted(Comparator.reverseOrder())
					.toList()) {
				Files.delete(path);
			}
		}
	}

	// ==================== the listings a test works on ====================

	/** A listing with the photos of its revision 1, in their order, and the agreement that permits them. */
	record PhotoListing(Chain chain, String listingId, List<String> photoIds) {

		String photo(int index) {
			return photoIds.get(index);
		}
	}

	/** A complete Draft with one READY photo for each space label, the first one its cover; both items are permitted. */
	PhotoListing draftWithPhotos(String... labels) throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String listingId = draft.listingId();
		setPhotoConsent(draft.chain(), true, true);
		List<String> photoIds = new ArrayList<>();
		for (String label : labels) {
			String photoId = readyPhoto(listingId);
			setLabel(photoId, label);
			photoIds.add(photoId);
		}
		arranged(listingId, photoIds, photoIds.getFirst());
		completeDraft(listingId);
		return new PhotoListing(draft.chain(), listingId, List.copyOf(photoIds));
	}

	/** Revision 1 approved while the unit was let, which is free again: only the Sale's command puts it live now. */
	void approvedWaiting(PhotoListing listing) throws Exception {
		assertOk(submit(listing.listingId()));
		confirmFreshness(listing.listingId());
		setAvailability(listing, "OCCUPIED");
		approved(listing.listingId(), 1);
		assertEquals("APPROVED", revisionStatus(listing.listingId(), 1));
		setAvailability(listing, "AVAILABLE");
	}

	/** {@link #draftWithPhotos} approved and put live by the assigned Sale; no event is handled, so no photo is public. */
	PhotoListing liveWithPhotos(String... labels) throws Exception {
		PhotoListing listing = draftWithPhotos(labels);
		approvedWaiting(listing);
		putLive(listing.listingId(), 1);
		return listing;
	}

	/** {@link #liveWithPhotos} with its event handled: the public sees each photo. */
	PhotoListing publicPhotos(String... labels) throws Exception {
		PhotoListing listing = liveWithPhotos(labels);
		settle(listing.listingId());
		assertEquals(listing.photoIds().size(), shownImages(listing.listingId()).size(), "a photo is not public");
		return listing;
	}

	void setLabel(String photoId, String label) {
		assertEquals(1, jdbc.update("update listing_photos set space_label = ? where id = ?", label, photoId));
	}

	void setAvailability(PhotoListing listing, String code) {
		assertEquals(1, jdbc.update("update units set availability_state = ? where id = ?", code,
				listing.chain().unitId()));
	}

	/** Both items permitted and none withdrawn, as a new version of the agreement would leave it. */
	void permitPhotosAgain(Chain chain) {
		setPhotoConsent(chain, true, true);
		assertEquals(1, jdbc.update("update brokerage_agreements set interior_photos_withdrawn_on = null,"
				+ " exterior_photos_withdrawn_on = null where id = ?", chain.agreementId()));
	}

	// ==================== the commands over HTTP; each must be accepted ====================

	void confirmFreshness(String listingId) throws Exception {
		Result answer = api.post(sale, LISTINGS + "/" + listingId + "/freshness-records",
				ListingPublicationApiTestBase.validRecord(dataVersion(listingId)));
		assertEquals(201, answer.status(), answer.rawBody());
	}

	void submitRevision(String listingId, int revisionNo) throws Exception {
		assertOk(api.post(sale, LISTINGS + "/" + listingId + "/revisions/" + revisionNo + "/submission",
				Map.of("dataVersion", dataVersion(listingId))));
	}

	/** The approval by the reviewer; it also puts the revision live when the listing may be shown now. */
	void approved(String listingId, int revisionNo) throws Exception {
		assertOk(decide(reviewer, listingId, Integer.toString(revisionNo),
				ListingReviewApiTestBase.approval(dataVersion(listingId))));
	}

	void putLive(String listingId, int revisionNo) throws Exception {
		Result answer = assertOk(api.post(sale, LISTINGS + "/" + listingId + "/revisions/" + revisionNo + "/publication",
				Map.of("dataVersion", dataVersion(listingId))));
		assertEquals("LIVE", answer.body().path("status").asString(), answer.rawBody());
	}

	/** Draft 2 sent and approved while the listing is shown, so it is live now in the place of revision 1. */
	void replacedByDraft(String listingId) throws Exception {
		submitRevision(listingId, 2);
		approved(listingId, 2);
		assertEquals("LIVE", revisionStatus(listingId, 2));
	}

	void pause(String listingId) throws Exception {
		assertOk(api.post(sale, LISTINGS + "/" + listingId + "/pause", ListingStopApiTestBase.pauseBody(
				dataVersion(listingId), "OWNER_DEFERRAL", ListingStopApiTestBase.STOP_NOTE)));
	}

	void resume(String listingId) throws Exception {
		assertOk(api.post(sale, LISTINGS + "/" + listingId + "/resumption",
				ListingStopApiTestBase.resumptionBody(dataVersion(listingId))));
	}

	void takeDown(String listingId) throws Exception {
		assertOk(api.post(manager, LISTINGS + "/" + listingId + "/takedown", ListingStopApiTestBase.takedownBody(
				dataVersion(listingId), "COMPLAINT", ListingStopApiTestBase.TAKEDOWN_NOTE)));
	}

	void reinstate(String listingId) throws Exception {
		assertOk(api.post(reviewer, LISTINGS + "/" + listingId + "/reinstatement",
				ListingStopApiTestBase.reinstatementBody(dataVersion(listingId),
						ListingStopApiTestBase.REINSTATEMENT_NOTE)));
	}

	void archive(String listingId) throws Exception {
		archiveListing(listingId);
	}

	/** The owner's withdrawal of the photo permission, told today: {@code INTERIOR}, {@code EXTERIOR} or {@code BOTH}. */
	void withdraw(Chain chain, String type) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", type);
		body.put("reportedOn", today().toString());
		body.put("channel", "PHONE_CALL");
		body.put("source", "The owner called the office.");
		Result answer = api.post(sale, AGREEMENTS + "/" + chain.agreementId() + "/photo-consent-withdrawals", body);
		assertEquals(204, answer.status(), answer.rawBody());
	}

	/** The Sale takes the photo out of Draft 2 because it broke the photo rules: it may not be used again. */
	void removedAsRuleBreaking(String listingId, String photoId) throws Exception {
		Result answer = api.delete(sale, photosPath(listingId, "2") + "/" + photoId + "?breaksRules=true");
		assertEquals(204, answer.status(), answer.rawBody());
	}

	Result preview(TestUser caller, String listingId, int revisionNo) throws Exception {
		return api.get(caller, LISTINGS + "/" + listingId + "/revisions/" + revisionNo + "/public-preview");
	}

	/** The anonymous read of the listing's page data. */
	Result publicRead(String listingId) throws Exception {
		return api.get(null, PUBLIC_LISTINGS + codeOf(listingId));
	}

	static Result assertOk(Result answer) {
		assertEquals(200, answer.status(), answer.rawBody());
		return answer;
	}

	// ==================== what the outbox and the loops do ====================

	/**
	 * The listing's event handled, each attempt that is due made, and the removals delivered. The subscription list of
	 * these tests hands the listing's event to no photo consumer, so the use case behind that consumer is called.
	 */
	void settle(String listingId) {
		copySignals.converge(listingId);
		while (photoCopies.copyNext()) {
			assertTrue(!Thread.currentThread().isInterrupted(), "interrupted");
		}
		deliverRemovals();
	}

	void deliverRemovals() {
		outboxWorker.deliverConsumer(ListingPhotoRemovalAdapter.NAME);
	}

	// ==================== forced interleavings (E06-S14 spec 5.12) ====================

	/**
	 * Work on a thread of its own that stands right before its nth commit until it is closed: what it wrote is not to be
	 * seen yet, and it holds its locks. {@link HeldCommand} does this for a command, which commits once; the use case that
	 * makes a copy commits twice, the claim and the step to live.
	 */
	final class HeldCommit implements AutoCloseable {

		private final Gate commit = new Gate();
		private final Future<?> owner;

		HeldCommit(int nth, Runnable work) throws Exception {
			owner = executor.submit(() -> stoppedAtCommit(nth, work));
			while (!commit.held.await(100, TimeUnit.MILLISECONDS)) {
				assertTrue(!owner.isDone() || commit.held.getCount() == 0, () -> "it ended before that commit: " + end());
			}
		}

		private void stoppedAtCommit(int nth, Runnable work) {
			ConfigurableTransactionManager manager = (ConfigurableTransactionManager) transactionManager;
			Thread thread = Thread.currentThread();
			AtomicInteger commits = new AtomicInteger();
			TransactionExecutionListener listener = new TransactionExecutionListener() {
				@Override
				public void beforeCommit(TransactionExecution transaction) {
					if (Thread.currentThread() == thread && commits.incrementAndGet() == nth) {
						commit.hold();
					}
				}
			};
			changeListeners(manager, listeners -> listeners.add(listener));
			try {
				work.run();
			} finally {
				changeListeners(manager, listeners -> listeners.remove(listener));
			}
		}

		private String end() {
			try {
				owner.get();
				return "without an error";
			} catch (Exception e) {
				return String.valueOf(e.getCause());
			}
		}

		/** Lets it commit and waits for its end. */
		@Override
		public void close() throws Exception {
			commit.release();
			owner.get(WAIT_SECONDS, TimeUnit.SECONDS);
		}
	}

	/** On a copy, as {@link ListingApiTestBase} does it: other threads read the list while they commit. */
	private static void changeListeners(ConfigurableTransactionManager manager,
			Consumer<List<TransactionExecutionListener>> change) {
		synchronized (manager) {
			List<TransactionExecutionListener> listeners = new ArrayList<>(manager.getTransactionExecutionListeners());
			change.accept(listeners);
			manager.setTransactionExecutionListeners(listeners);
		}
	}

	/** What a thread the test let go comes to. */
	static <T> T resultOf(Future<T> work) throws Exception {
		return work.get(WAIT_SECONDS, TimeUnit.SECONDS);
	}

	// ==================== what the public sees, and what is on record ====================

	/** What the public answer about the listing is made of. */
	ListingPublicView readModel(String code) {
		return publicReads.publicListing(code);
	}

	/** The images of the listing's page in their order: "id", or "id cover". */
	List<String> shownImages(String listingId) {
		return readModel(codeOf(listingId)).photos().stream()
				.map(photo -> photo.imageId() + (photo.cover() ? " cover" : "")).toList();
	}

	String codeOf(String listingId) {
		return jdbc.queryForObject("select code from listings where id = ?", String.class, listingId);
	}

	String revisionStatus(String listingId, int revisionNo) {
		return jdbc.queryForObject("select status from listing_revisions where listing_id = ? and revision_no = ?",
				String.class, listingId, revisionNo);
	}

	/** The state of each copy the photo ever had, oldest first. */
	List<String> copyStates(String photoId) {
		return jdbc.queryForList("select state from listing_photo_copies where photo_id = ? order by created_at, image_id",
				String.class, photoId);
	}

	/** The name of the one copy of the photo that is public. */
	String liveImage(String photoId) {
		return jdbc.queryForObject("select image_id from listing_photo_copies where photo_id = ? and state = 'LIVE'",
				String.class, photoId);
	}

	/** Every copy of the listing and every photo of its publication, whole. */
	List<Map<String, Object>> copyRows(String listingId) {
		List<Map<String, Object>> rows = new ArrayList<>(jdbc.queryForList(
				"select * from listing_photo_copies where listing_id = ? order by image_id", listingId));
		rows.addAll(jdbc.queryForList("select * from listing_publication_photos where listing_id = ? order by position",
				listingId));
		return rows;
	}

	/** The public address of one of the two files of a copy. */
	String address(String imageId, int width) {
		return environment.getRequiredProperty("app.listing.public-media.base-url") + "/" + imageId + "/" + width
				+ ".jpg";
	}

	HttpResponse<byte[]> get(String address) throws Exception {
		return api.http().send(HttpRequest.newBuilder(URI.create(address))
				.timeout(AcquisitionApiTestSupport.REQUEST_TIMEOUT).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	/** What the two addresses of the copy answer, the larger file first. */
	List<Integer> statuses(String imageId) throws Exception {
		return List.of(get(address(imageId, PREVIEW)).statusCode(), get(address(imageId, THUMBNAIL)).statusCode());
	}

	/** The root of the public store of this context. */
	Path publicFolder() {
		return Path.of(environment.getRequiredProperty("app.listing.public-media.local.root"));
	}

	private static int freePort() {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			return socket.getLocalPort();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static Path newPublicFolder() {
		try {
			return Files.createTempDirectory(Files.createDirectories(MediaTestStoreReset.root()), "listing-public-");
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	// ==================== the doubles ====================

	@TestConfiguration(proxyBeanMethods = false)
	static class PublicPhotoDoubles {

		@Bean
		@Primary
		GatedPublicPuts gatedPublicPuts(@Qualifier("publicPhotoStoreAdapter") PublicPhotoPutPort real) {
			return new GatedPublicPuts(real);
		}

		@Bean
		@Primary
		GatedPublicLists gatedPublicLists(@Qualifier("publicPhotoStoreAdapter") PublicPhotoSweepPort real) {
			return new GatedPublicLists(real);
		}

		@Bean
		@Primary
		GatedAdvertisingRight gatedAdvertisingRight(
				@Qualifier("brokerageAdvertisingRightAdapter") AdvertisingRightPort real) {
			return new GatedAdvertisingRight(real);
		}
	}

	/** Holds the one call that reaches it until the test lets it go. */
	static final class Gate {

		private final CountDownLatch held = new CountDownLatch(1);
		private final CountDownLatch released = new CountDownLatch(1);

		private void hold() {
			held.countDown();
			try {
				released.await(120, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}

		void awaitHeld() throws InterruptedException {
			assertTrue(held.await(WAIT_SECONDS, TimeUnit.SECONDS), "no call reached the gate");
		}

		void release() {
			released.countDown();
		}
	}

	/** A place every call of a double passes, where a test may hold one of them. */
	static final class Passage {

		private final AtomicInteger calls = new AtomicInteger();
		private final Map<Integer, Gate> gates = new ConcurrentHashMap<>();

		/** Holds the nth call from now on, the next one being the first. */
		Gate hold(int nth) {
			Gate gate = new Gate();
			gates.put(calls.get() + nth, gate);
			return gate;
		}

		private void pass() {
			Gate gate = gates.get(calls.incrementAndGet());
			if (gate != null) {
				gate.hold();
			}
		}

		private void open() {
			gates.values().forEach(Gate::release);
			gates.clear();
		}
	}

	/** The real public store as the copy worker sees it, with a gate before and after each write. */
	static final class GatedPublicPuts implements PublicPhotoPutPort {

		final Passage before = new Passage();
		final Passage after = new Passage();
		private final AtomicBoolean loseNextAnswer = new AtomicBoolean();
		private final PublicPhotoPutPort real;

		private GatedPublicPuts(PublicPhotoPutPort real) {
			this.real = real;
		}

		/** The next file is written, and its writer is told that the store did not answer. */
		void loseNextAnswer() {
			loseNextAnswer.set(true);
		}

		private void open() {
			before.open();
			after.open();
			loseNextAnswer.set(false);
		}

		@Override
		public Outcome put(String imageId, VariantKind kind, byte[] content, Duration atMost) {
			before.pass();
			Outcome outcome = real.put(imageId, kind, content, atMost);
			after.pass();
			if (loseNextAnswer.getAndSet(false)) {
				throw new PhotoStoreUnavailableException(null);
			}
			return outcome;
		}
	}

	/** The real public store as the sweep sees it, with a gate before and after each list. */
	static final class GatedPublicLists implements PublicPhotoSweepPort {

		final Passage before = new Passage();
		final Passage after = new Passage();
		private final PublicPhotoSweepPort real;

		private GatedPublicLists(PublicPhotoSweepPort real) {
			this.real = real;
		}

		private void open() {
			before.open();
			after.open();
		}

		@Override
		public KeyPage list(String startAfterOrNull, Duration atMost) {
			before.pass();
			KeyPage page = real.list(startAfterOrNull, atMost);
			after.pass();
			return page;
		}

		@Override
		public void delete(Collection<String> keys, Duration atMost) {
			real.delete(keys, atMost);
		}
	}

	/** E05's real answers, with a gate after the one that tells whether a photo may be shown. */
	static final class GatedAdvertisingRight implements AdvertisingRightPort {

		final Passage afterReview = new Passage();
		private final AdvertisingRightPort real;

		private GatedAdvertisingRight(AdvertisingRightPort real) {
			this.real = real;
		}

		private void open() {
			afterReview.open();
		}

		@Override
		public Optional<AdvertisingReviewFacts> review(String unitId, String agreementId, Instant now) {
			Optional<AdvertisingReviewFacts> review = real.review(unitId, agreementId, now);
			afterReview.pass();
			return review;
		}

		@Override
		public List<AgreementStandingFacts> standings(Collection<String> agreementIds, Instant now) {
			return real.standings(agreementIds, now);
		}

		@Override
		public Optional<AdvertisingAnswerFacts> answer(String unitId, String agreementId, Instant now) {
			return real.answer(unitId, agreementId, now);
		}

		@Override
		public Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId, Instant now) {
			return real.answerUnderShareLock(unitId, agreementId, now);
		}

		@Override
		public Optional<AgreementTermsFacts> terms(String unitId, String agreementId, Instant now) {
			return real.terms(unitId, agreementId, now);
		}

		@Override
		public List<AdvertisingReviewFacts> reviews(Collection<UnitAgreementPair> pairs, Instant now) {
			return real.reviews(pairs, now);
		}

		@Override
		public UnitDisplayFacts displayFacts(Collection<UnitAgreementPair> pairs, Instant now) {
			return real.displayFacts(pairs, now);
		}
	}
}
