package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.listing.core.application.service.ListingPhotoOrphanGuard;
import vn.sunvibe.listing.core.application.service.ListingPhotoSweepService;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ProcessorKind;
import vn.sunvibe.listing.core.application.shared.ListingPhotoProcessingSettings.ScannerKind;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.PhotoProcessingReadiness;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoPauseReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoJobDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoReadCountDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PhotoIntakeHealthDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.store.LocalMediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.MediaTestStoreReset;

/**
 * What the sweep of the listing photos ends and deletes, and what it leaves, decided by the real queries on a real
 * PostgreSQL (listing-publish E06-S12 spec 5.8, S12-AC-11, SV-387 item 3): each case that goes stands beside the cases
 * that stay. The buckets are a local store in a new folder, whose files get the ages the test needs. The annotations are
 * those of {@link ListingPhotoPersistencePostgresTest}, so this class shares its context; times come from the JVM clock.
 * Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoSweepPostgresTest {

	private static final byte[] BYTES = {1, 2, 3, 4, 5};
	private static final Map<Bucket, String> FOLDERS = Map.of(Bucket.QUARANTINE, "quarantine-bucket", Bucket.MEDIA,
			"media-bucket");

	@Autowired
	private ListingPhotoDomainRepository photos;

	@Autowired
	private ListingPhotoJobDomainRepository jobs;

	@Autowired
	private PhotoIntakeHealthDomainRepository health;

	@Autowired
	private ListingPhotoReadCountDomainRepository readCounts;

	@Autowired
	private TransactionTemplate transactions;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private IdGenerator<String> ids;

	private Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private Path root;
	private LocalMediaObjectStore store;
	private String listing;

	@BeforeEach
	void prepare() throws IOException {
		root = Files.createTempDirectory(Files.createDirectories(MediaTestStoreReset.root()), "listing-sweep-");
		store = new LocalMediaObjectStore(root);
		listing = insertListing();
	}

	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", listing);
		jdbc.update("DELETE FROM listings WHERE id = ?", listing);
	}

	/** The objects are young, so what goes here goes with its photo. */
	@Test
	void stepOne_ages_onlyFiftyMinutesFails() {
		ListingPhoto expired = receivedWithSource(now.minus(Duration.ofMinutes(50)));
		ListingPhoto inTime = receivedWithSource(now.minus(Duration.ofMinutes(49)));
		ListingPhoto awaiting = insert(awaiting(now.minus(Duration.ofHours(2))));
		ListingPhoto finished = receivedWithSource(now.minus(Duration.ofHours(2)));
		Instant finishedAt = now.minus(Duration.ofMinutes(90));
		transactions.executeWithoutResult(status -> {
			assertTrue(jobs.close(finished.id(), null, finishedAt));
			assertTrue(photos.finishReady(finished.id(), finishedAt, copies(1, VariantKind.values())));
		});

		sweep();

		assertAll(
				() -> assertEquals(state("FAILED", now), photoRow(expired)),
				() -> assertEquals(Map.of("state", "DONE", "last_code", "SOURCE_EXPIRED"), jobRow(expired)),
				() -> assertEquals(state("RECEIVED", null), photoRow(inTime)),
				() -> assertEquals(Map.of("state", "PENDING", "last_code", "-"), jobRow(inTime)),
				() -> assertEquals(state("AWAITING_CONTENT", null), photoRow(awaiting)),
				() -> assertEquals(state("READY", finishedAt), photoRow(finished)),
				() -> assertEquals(Map.of("state", "DONE", "last_code", "-"), jobRow(finished)),
				() -> assertEquals(Set.of(inTime.quarantineKeyOrNull(), finished.quarantineKeyOrNull()),
						keys(Bucket.QUARANTINE)));
	}

	@Test
	void stepTwo_eachNaming_staysOrGoes() {
		ListingPhoto waiting = insert(received(now.minus(Duration.ofMinutes(49))));
		String uploading = insert(awaiting(now)).id();
		String stopped = insert(awaiting(now)).id();
		ListingPhoto finished = insert(received(now.minus(Duration.ofMinutes(49))));
		String token = ids.generateId();
		String endedToken = ids.generateId();
		transactions.executeWithoutResult(status -> {
			assertTrue(photos.claim(uploading, token, now, now.plusSeconds(60)));
			assertTrue(photos.claim(stopped, endedToken, now.minusSeconds(900), now));
			assertTrue(photos.finishFailed(finished.id(), now));
		});
		Set<String> stays = Set.of(waiting.quarantineKeyOrNull(), PhotoObjectKeys.source(uploading, token));
		List<String> goes = List.of(finished.quarantineKeyOrNull(), PhotoObjectKeys.source(stopped, endedToken),
				PhotoObjectKeys.source(waiting.id(), token), PhotoObjectKeys.source(uploading, endedToken),
				PhotoObjectKeys.source(ids.generateId(), token));
		Stream.concat(stays.stream(), goes.stream())
				.forEach(key -> stored(Bucket.QUARANTINE, key, now.minus(Duration.ofMinutes(55))));

		sweep();

		assertEquals(stays, keys(Bucket.QUARANTINE));
	}

	/** SV-396: a copy that no row names goes only when the photo's own row proves it a left-over. */
	@Test
	void stepThree_eachStateOfThePhoto_onlyProvenLeftOversGo() {
		String ready = ready(2, VariantKind.FULL, VariantKind.THUMBNAIL);
		String withoutCopies = ready(1, VariantKind.values());
		assertEquals(3, jdbc.update("DELETE FROM listing_photo_variants WHERE photo_id = ?", withoutCopies));
		String waiting = insert(received(now.minus(Duration.ofMinutes(2)))).id();
		String awaiting = insert(awaiting(now)).id();
		String failed = failed();
		String rejected = insert(received(now.minus(Duration.ofHours(13)))).id();
		transactions.executeWithoutResult(status -> assertTrue(photos.finishRejected(rejected,
				PhotoRejectionReason.UNREADABLE, now.minus(Duration.ofHours(12)))));
		Set<String> stays = Set.of(PhotoObjectKeys.variant(ready, 2, VariantKind.FULL),
				PhotoObjectKeys.variant(ready, 2, VariantKind.THUMBNAIL),
				PhotoObjectKeys.variant(withoutCopies, 1, VariantKind.FULL),
				PhotoObjectKeys.variant(waiting, 1, VariantKind.FULL),
				PhotoObjectKeys.variant(awaiting, 1, VariantKind.FULL),
				PhotoObjectKeys.variant(ids.generateId(), 1, VariantKind.FULL));
		List<String> goes = List.of(PhotoObjectKeys.variant(ready, 1, VariantKind.FULL),
				PhotoObjectKeys.variant(ready, 2, VariantKind.PREVIEW),
				PhotoObjectKeys.variant(failed, 1, VariantKind.FULL),
				PhotoObjectKeys.variant(rejected, 1, VariantKind.FULL));
		Stream.concat(stays.stream(), goes.stream())
				.forEach(key -> stored(Bucket.MEDIA, key, now.minus(Duration.ofMinutes(60))));

		ListingPhotoSweepService sweeps = service(photos);
		sweeps.sweep();

		assertEquals(Stream.concat(stays.stream(), goes.stream()).collect(Collectors.toSet()), keys(Bucket.MEDIA));
		assertEquals(PhotoPauseReason.DELETION_OVERDUE, health.read().pauseReasonOrNull());

		Set<String> named = Set.of(PhotoObjectKeys.variant(ready, 2, VariantKind.FULL),
				PhotoObjectKeys.variant(ready, 2, VariantKind.THUMBNAIL));
		stays.stream().filter(key -> !named.contains(key)).forEach(key -> store.delete(Bucket.MEDIA, key));
		sweeps.sweep();
		assertEquals(PhotoPauseReason.DELETION_OVERDUE, health.read().pauseReasonOrNull());
		sweeps.sweep();

		assertEquals(named, keys(Bucket.MEDIA));
	}

	/** An older backup knows a photo as received whose copies are good: it fails in the first sweep, its copies wait. */
	@Test
	void stepThree_photoFailedByTheSameSweep_copiesStayHalfADay() {
		String photoId = insert(received(now.minus(Duration.ofHours(3)))).id();
		Set<String> copies = storedCopies(photoId);

		sweep();

		assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM listing_photos WHERE id = ?", String.class, photoId));
		assertEquals(copies, keys(Bucket.MEDIA));

		now = now.plus(Duration.ofHours(12));
		sweep();
		assertEquals(Set.of(), keys(Bucket.MEDIA));
	}

	/** SV-396: a full store behind a database without its rows, as after a start on an empty or wrong one. */
	@Test
	void stepThree_noRowInTheDatabase_everyCopyStays_intakePaused() {
		Set<String> copies = new HashSet<>();
		for (int number = 0; number < 7; number++) {
			copies.addAll(storedCopies(ids.generateId()));
		}

		sweep();

		assertEquals(copies, keys(Bucket.MEDIA));
		assertEquals(PhotoPauseReason.DELETION_OVERDUE, health.read().pauseReasonOrNull());
	}

	/** An answer that does not come is not the answer "no row": the copies stay, and a later sweep decides. */
	@Test
	void stepThree_databaseGivesNoAnswer_everyCopyStays() {
		Set<String> named = storedCopies(ready(1, VariantKind.values()));
		String failed = failed();
		Set<String> all = new HashSet<>(named);
		all.addAll(storedCopies(failed));
		for (String unanswered : List.of("findSettledPhotoIds", "findVariantKeysOf", "findFailedAfter")) {
			AtomicInteger asked = new AtomicInteger();
			sweep(notAnswering(unanswered, asked));
			assertEquals(1, asked.get(), unanswered);
			assertEquals(all, keys(Bucket.MEDIA), unanswered);
		}

		sweep();

		assertEquals(named, keys(Bucket.MEDIA));
	}

	/** The real repository, but for one read that gives no answer. */
	private ListingPhotoDomainRepository notAnswering(String read, AtomicInteger asked) {
		return (ListingPhotoDomainRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] {ListingPhotoDomainRepository.class}, (proxy, method, arguments) -> {
					if (method.getName().equals(read)) {
						asked.incrementAndGet();
						throw new QueryTimeoutException("no answer");
					}
					try {
						return method.invoke(photos, arguments);
					} catch (InvocationTargetException e) {
						throw e.getCause();
					}
				});
	}

	/** A photo whose check ended well, with these copies recorded. */
	private String ready(int attempt, VariantKind... kinds) {
		String photoId = insert(received(now.minus(Duration.ofMinutes(2)))).id();
		transactions.executeWithoutResult(status -> assertTrue(photos.finishReady(photoId, now, copies(attempt, kinds))));
		return photoId;
	}

	/** A photo whose check failed 12 hours ago. */
	private String failed() {
		String photoId = insert(received(now.minus(Duration.ofHours(13)))).id();
		transactions.executeWithoutResult(
				status -> assertTrue(photos.finishFailed(photoId, now.minus(Duration.ofHours(12)))));
		return photoId;
	}

	/** The three copies of the photo's first attempt, 60 minutes old. */
	private Set<String> storedCopies(String photoId) {
		Set<String> stored = new HashSet<>();
		for (VariantKind kind : VariantKind.values()) {
			String key = PhotoObjectKeys.variant(photoId, 1, kind);
			stored(Bucket.MEDIA, key, now.minus(Duration.ofMinutes(60)));
			stored.add(key);
		}
		return stored;
	}

	private void sweep() {
		sweep(photos);
	}

	private void sweep(ListingPhotoDomainRepository photos) {
		service(photos).sweep();
	}

	private ListingPhotoSweepService service(ListingPhotoDomainRepository photos) {
		ListingPhotoProcessingSettings settings = new ListingPhotoProcessingSettings(false, ScannerKind.NONE, null, 3310,
				Duration.ofSeconds(30), ProcessorKind.NONE, null, 7300, null, Duration.ofSeconds(5), Duration.ofMinutes(2),
				Duration.ofMinutes(5));
		ListingPhotoClients clients = new ListingPhotoClients(store, null, null);
		return new ListingPhotoSweepService(photos, jobs, clients, settings, probesOver(clients), transactions,
				new ListingPhotoOrphanGuard(photos, ""), () -> now);
	}

	/** Over the real health row, which {@link ListingPhotoHealthPostgresTest} sets for itself in this shared context. */
	private PhotoHealthProbes probesOver(ListingPhotoClients clients) {
		return new PhotoHealthProbes(clients, new PhotoProcessingReadiness(clients), health, readCounts, jobs,
				transactions);
	}

	private static Map<String, Object> state(String status, Instant finishedAt) {
		return Map.of("status", status, "finished_at", finishedAt == null ? "-" : Timestamp.from(finishedAt));
	}

	private Map<String, Object> photoRow(ListingPhoto photo) {
		return row("SELECT status, finished_at FROM listing_photos WHERE id = ?", photo);
	}

	private Map<String, Object> jobRow(ListingPhoto photo) {
		return row("SELECT state, last_code FROM listing_photo_jobs WHERE photo_id = ?", photo);
	}

	/** The row with "-" for each NULL. */
	private Map<String, Object> row(String sql, ListingPhoto photo) {
		return jdbc.queryForMap(sql, photo.id()).entrySet().stream()
				.collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue() == null ? "-" : entry.getValue()));
	}

	/** A photo received then, with its waiting job and its source, which was written a moment ago. */
	private ListingPhoto receivedWithSource(Instant receivedAt) {
		ListingPhoto photo = insert(received(receivedAt));
		transactions.executeWithoutResult(status -> jobs.enqueue(photo.id(), photo.uploadedBy(), receivedAt));
		stored(Bucket.QUARANTINE, photo.quarantineKeyOrNull(), now);
		return photo;
	}

	private ListingPhoto received(Instant receivedAt) {
		ListingPhoto photo = awaiting(receivedAt);
		String token = ids.generateId();
		photo.claim(token, receivedAt);
		photo.receive(token, receivedAt, PhotoObjectKeys.source(photo.id(), token));
		return photo;
	}

	private ListingPhoto awaiting(Instant createdAt) {
		String uploader = ids.generateId();
		return ListingPhoto.create(ids.generateId(), listing, uploader, ids.generateId(), uploader,
				LocalDate.of(2026, 12, 20), SpaceLabel.KITCHEN, null, true, true, true, BYTES.length, "a".repeat(64),
				createdAt);
	}

	private ListingPhoto insert(ListingPhoto photo) {
		transactions.executeWithoutResult(status -> photos.insert(photo,
				RevisionPhotoEntry.added(listing, 1, photo.id(), photo.createdAt())));
		return photo;
	}

	private List<ListingPhotoVariant> copies(int attempt, VariantKind... kinds) {
		return Stream.of(kinds).map(kind -> new ListingPhotoVariant(kind, attempt, "b".repeat(64), BYTES.length, 400, 300,
				"test-12", now)).toList();
	}

	private void stored(Bucket bucket, String key, Instant writtenAt) {
		store.putCreateOnly(bucket, key, new ByteArrayInputStream(BYTES), BYTES.length);
		try {
			Files.setLastModifiedTime(root.resolve(FOLDERS.get(bucket)).resolve(key), FileTime.from(writtenAt));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private Set<String> keys(Bucket bucket) {
		return store.list(bucket, "", null, 1_000).objects().stream().map(object -> object.key())
				.collect(Collectors.toSet());
	}

	/** A listing with its revision 1, a Draft. */
	private String insertListing() {
		String id = ids.generateId();
		Timestamp at = Timestamp.from(now);
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)",
				id, ListingCode.draw(new SecureRandom()).value(), ids.generateId(), ids.generateId(), ids.generateId(), at,
				at);
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at)"
				+ " VALUES (?, ?, 1, 'DRAFT', ?, ?, ?)", ids.generateId(), id, ids.generateId(), at, at);
		return id;
	}
}
