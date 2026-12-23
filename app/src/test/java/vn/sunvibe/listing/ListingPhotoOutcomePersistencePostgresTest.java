package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.photo.DraftPhotos;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoRejectionReason;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.ReceivedSource;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.StoredVariant;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingPhotoJpaRepository;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * How a photo's processing ends in the database, and the lookups of the duplicate check and the sweep (listing-publish
 * E06-S12 spec 5.4), on a real PostgreSQL: the guarded outcomes with their variants, the live rule of finished photos,
 * the units that hold a content, the sources that still wait, the lock of a content and the indexes of the reads. The
 * annotations are those of {@link ListingPhotoPersistencePostgresTest}, so this class shares its context; times come from
 * the JVM clock. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoOutcomePersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Duration ONE_MICRO = Duration.of(1, ChronoUnit.MICROS);
	/** The namespace of the content's lock, "LPCT" (E06S12-P3). */
	private static final int CONTENT_LOCK_NAMESPACE = 1_280_328_532;
	private static final Pattern STATUS_LITERAL = Pattern.compile("p\\.status = '([A-Z_]+)'");

	@Autowired
	private ListingPhotoDomainRepository photos;

	@Autowired
	private ListingDomainRepository listings;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private IdGenerator<String> ids;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private final List<String> created = new ArrayList<>();

	@AfterEach
	void deleteRows() {
		for (String id : created) {
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listings WHERE id = ?", id);
		}
		created.clear();
	}

	/** Spec 3.2: the photo's row and, for a READY one, its three copies. */
	@Test
	void finish_eachOutcome_statusReasonTimeAndVariants() {
		String listing = insertListing();
		Instant receivedAt = now();
		Instant finishedAt = receivedAt.plusSeconds(90);
		ListingPhoto ready = insert(received(listing, sha(), receivedAt));
		ListingPhoto rejected = insert(received(listing, sha(), receivedAt));
		ListingPhoto failed = insert(received(listing, sha(), receivedAt));
		List<ListingPhotoVariant> variants = variants(2, sha(), finishedAt);

		assertTrue(tx(() -> photos.finishReady(ready.id(), finishedAt, variants)));
		assertTrue(tx(() -> photos.finishRejected(rejected.id(), PhotoRejectionReason.MALWARE_DETECTED, finishedAt)));
		assertTrue(tx(() -> photos.finishFailed(failed.id(), finishedAt)));

		assertOutcome(ready, PhotoStatus.READY, null, finishedAt);
		assertOutcome(rejected, PhotoStatus.REJECTED, PhotoRejectionReason.MALWARE_DETECTED, finishedAt);
		assertOutcome(failed, PhotoStatus.FAILED, null, finishedAt);
		assertEquals(variants.stream().map(ListingPhotoOutcomePersistencePostgresTest::rowOf).toList(),
				variantRows(ready.id()));
		assertEquals(List.of(), variantRows(rejected.id()));
		assertEquals(List.of(), variantRows(failed.id()));
		assertTrue(tx(() -> photos.find(ids.generateId())).isEmpty());
	}

	/** A finished photo never changes again, and one without its bytes cannot be finished (spec 3.2, 5.5). */
	@Test
	void finish_photoNotReceived_nothingChanged() {
		String listing = insertListing();
		Instant receivedAt = now();
		Instant finishedAt = receivedAt.plusSeconds(90);
		String failed = insert(finished(PhotoStatus.FAILED, listing, sha(), receivedAt, null)).id();
		String ready = insert(finished(PhotoStatus.READY, listing, sha(), receivedAt, null)).id();
		String awaiting = insert(awaiting(listing, sha(), receivedAt, null)).id();

		assertUnchanged(failed, () -> photos.finishReady(failed, finishedAt, variants(1, sha(), finishedAt)));
		assertUnchanged(ready, () -> photos.finishRejected(ready, PhotoRejectionReason.ANIMATED, finishedAt));
		assertUnchanged(ready, () -> photos.finishFailed(ready, finishedAt));
		assertUnchanged(awaiting, () -> photos.finishReady(awaiting, finishedAt, variants(1, sha(), finishedAt)));
		assertUnchanged(awaiting, () -> photos.finishRejected(awaiting, PhotoRejectionReason.ANIMATED, finishedAt));
		assertUnchanged(awaiting, () -> photos.finishFailed(awaiting, finishedAt));
	}

	/** Spec 3.2, listing-publish BR-5: a photo taken out of its Draft while it is checked is finished all the same. */
	@Test
	void finishReady_removedFromDraft_stillWritten() {
		String listing = insertListing();
		Instant receivedAt = now();
		String photo = insert(received(listing, sha(), receivedAt)).id();
		assertTrue(tx(() -> photos.markRemoved(listing, 1, photo, ids.generateId(), receivedAt, null)));

		assertTrue(tx(() -> photos.finishReady(photo, receivedAt.plusSeconds(1), variants(1, sha(), receivedAt))));

		assertEquals(PhotoStatus.READY, find(photo).status());
		assertEquals(3, variantRows(photo).size());
		assertTrue(tx(() -> photos.findMembership(listing, 1, photo)).orElseThrow().removed());
	}

	/** Spec 3.7, N-8: the SQL of the live rule after the upload's deadline, when only the bytes' arrival counts. */
	@Test
	void countLiveAndDraftPhotos_finishedStatuses_countedWithCaptions() {
		String listing = insertListing();
		Instant createdAt = now();
		Instant later = createdAt.plus(ListingPhoto.UPLOAD_WINDOW).plusSeconds(1);
		insertAt(finished(PhotoStatus.READY, listing, sha(), createdAt, "Phòng khách"), createdAt);
		insertAt(finished(PhotoStatus.REJECTED, listing, sha(), createdAt, "Bếp"), createdAt.plusSeconds(1));
		insertAt(finished(PhotoStatus.FAILED, listing, sha(), createdAt, "Ban công"), createdAt.plusSeconds(2));
		insertAt(awaiting(listing, sha(), createdAt, "Đã quá hạn"), createdAt.plusSeconds(3));

		assertEquals(3, tx(() -> photos.countLive(listing, 1, later)));
		assertEquals(new DraftPhotos(3, 2, false, List.of("Phòng khách", "Bếp", "Ban công")),
				tx(() -> listings.findDraftPhotos(listing, 1, later)));
	}

	/** Spec 3.5, S12-AC-2: a photo counts by its source and by its copies once its bytes arrived, whatever became of it. */
	@Test
	void findUnitsHoldingContent_sourceOrVariant_distinctUnitsWithoutOwn() {
		String sha = sha();
		Instant at = now();
		String own = ids.generateId();
		String bySource = ids.generateId();
		String byVariant = ids.generateId();
		String ofRemoved = ids.generateId();
		String ofRejected = ids.generateId();
		String ofFailed = ids.generateId();
		insert(received(insertListing(own), sha, at));
		insert(received(insertListing(bySource), sha, at));
		insert(finished(PhotoStatus.READY, insertListing(bySource), sha, at, null));
		String copied = insert(received(insertListing(byVariant), sha(), at)).id();
		assertTrue(tx(() -> photos.finishReady(copied, at, variants(1, sha, at))));
		String removedOf = insertListing(ofRemoved);
		String removed = insert(received(removedOf, sha, at)).id();
		assertTrue(tx(() -> photos.markRemoved(removedOf, 1, removed, ids.generateId(), at, null)));
		insert(finished(PhotoStatus.REJECTED, insertListing(ofRejected), sha, at, null));
		insert(finished(PhotoStatus.FAILED, insertListing(ofFailed), sha, at, null));
		insert(awaiting(insertListing(ids.generateId()), sha, at, null));
		insert(received(insertListing(ids.generateId()), sha(), at));

		List<String> units = tx(() -> photos.findUnitsHoldingContent(sha, own));

		assertEquals(List.of(bySource, byVariant, ofRemoved, ofRejected, ofFailed).stream().sorted().toList(),
				units.stream().sorted().toList());
		assertEquals(List.of(), tx(() -> photos.findUnitsHoldingContent(sha(), own)));
	}

	/** Spec 5.8 step 1: a photo received at the bound is given too; one that is finished is not. */
	@Test
	void findReceivedBefore_boundOrderLimit_oldestFirst() {
		String listing = insertListing();
		// long before any other photo of this database
		Instant bound = Instant.parse("2020-01-01T00:00:00Z");
		ReceivedSource atBound = sourceOf(insert(received(listing, sha(), bound)));
		ReceivedSource oldest = sourceOf(insert(received(listing, sha(), bound.minusSeconds(60))));
		ReceivedSource second = sourceOf(insert(received(listing, sha(), bound.minusSeconds(30))));
		insert(received(listing, sha(), bound.plus(ONE_MICRO)));
		insert(finished(PhotoStatus.FAILED, listing, sha(), bound.minusSeconds(90), null));

		assertEquals(List.of(oldest, second, atBound), tx(() -> photos.findReceivedBefore(bound, 500)));
		assertEquals(List.of(oldest, second), tx(() -> photos.findReceivedBefore(bound, 2)));
		assertEquals(List.of(), tx(() -> photos.findReceivedBefore(bound.minusSeconds(61), 500)));
	}

	/** Spec 5.8 step 2, 5.4: only the source of a waiting photo and the object of a running upload are still needed. */
	@Test
	void findWaitingSourceKeys_receivedOrLiveClaim_onlyThose() {
		String listing = insertListing();
		Instant now = now();
		ListingPhoto waiting = insert(received(listing, sha(), now));
		ListingPhoto done = insert(finished(PhotoStatus.READY, listing, sha(), now, null));
		String uploading = insert(awaiting(listing, sha(), now, null)).id();
		String stopped = insert(awaiting(listing, sha(), now, null)).id();
		String unclaimed = insert(awaiting(listing, sha(), now, null)).id();
		String token = ids.generateId();
		String endedToken = ids.generateId();
		assertTrue(tx(() -> photos.claim(uploading, token, now, now.plus(ONE_MICRO))));
		assertTrue(tx(() -> photos.claim(stopped, endedToken, now.minusSeconds(900), now)));
		String running = PhotoObjectKeys.source(uploading, token);

		assertEquals(Set.of(waiting.quarantineKeyOrNull(), running), tx(() -> photos.findWaitingSourceKeys(List.of(
				waiting.quarantineKeyOrNull(),
				PhotoObjectKeys.source(waiting.id(), token),
				done.quarantineKeyOrNull(),
				running,
				PhotoObjectKeys.source(uploading, endedToken),
				PhotoObjectKeys.source(stopped, endedToken),
				PhotoObjectKeys.source(stopped, token),
				PhotoObjectKeys.source(unclaimed, token),
				PhotoObjectKeys.source(ids.generateId(), token)), now)));
		assertEquals(Set.of(), tx(() -> photos.findWaitingSourceKeys(List.of(), now)));
	}

	@Test
	void findVariantKeysOf_photos_theirTriples() {
		String listing = insertListing();
		Instant at = now();
		String first = insert(received(listing, sha(), at)).id();
		String second = insert(received(listing, sha(), at)).id();
		String third = insert(received(listing, sha(), at)).id();
		assertTrue(tx(() -> photos.finishReady(first, at, variants(1, sha(), at))));
		assertTrue(tx(() -> photos.finishReady(second, at, variants(6, sha(), at))));
		assertTrue(tx(() -> photos.finishReady(third, at, variants(2, sha(), at))));

		assertEquals(Set.of(new StoredVariant(first, 1, VariantKind.FULL), new StoredVariant(first, 1, VariantKind.PREVIEW),
						new StoredVariant(first, 1, VariantKind.THUMBNAIL), new StoredVariant(second, 6, VariantKind.FULL),
						new StoredVariant(second, 6, VariantKind.PREVIEW), new StoredVariant(second, 6, VariantKind.THUMBNAIL)),
				tx(() -> photos.findVariantKeysOf(List.of(first, second, ids.generateId()))));
		assertEquals(Set.of(), tx(() -> photos.findVariantKeysOf(List.of())));
	}

	/** Spec 5.5, S12-AC-4: two commits of the same bytes take turns; other bytes pass. */
	@Test
	void lockContent_sameHash_secondWaits() throws Exception {
		String sha = sha();
		String other = sha();
		try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
			Future<?> second = tx(() -> {
				photos.lockContent(sha);
				await(executor.submit(() -> locked(other)));
				Future<?> same = executor.submit(() -> locked(sha));
				awaitWaiter(same);
				return same;
			});
			await(second);
		}

		assertEquals(0, contentLocks(true) + contentLocks(false));
		assertThrows(IllegalStateException.class, () -> photos.lockContent(sha), "no transaction holds it");
	}

	/**
	 * Spec 5.4: the hash of a source, the hash of a copy and the waiting photos are found by index in a table that grows.
	 * SV-393 item 2: the index of the waiting photos holds the very status that the sweep asks for.
	 */
	@Test
	void readsOfTheDuplicateCheckAndSweep_useTheirIndexes() {
		String ofHolders = genericPlan(ListingPhotoJpaRepository.FIND_UNITS_HOLDING_CONTENT,
				new Parameter("sha256", "varchar", "'" + "a".repeat(64) + "'"),
				new Parameter("exceptUnitId", "varchar", "'01JUNIT0000000000000000001'"));
		String ofWaiting = genericPlan(ListingPhotoJpaRepository.FIND_RECEIVED_BEFORE,
				new Parameter("before", "timestamptz", "'2026-11-01T00:00:00Z'"),
				new Parameter("limit", "integer", "500"));
		Matcher statusAsked = STATUS_LITERAL.matcher(ListingPhotoJpaRepository.FIND_RECEIVED_BEFORE);
		assertTrue(statusAsked.find(), ListingPhotoJpaRepository.FIND_RECEIVED_BEFORE);
		String conditionOfWaiting = jdbc.queryForObject("SELECT pg_get_expr(indpred, indrelid) FROM pg_index"
				+ " WHERE indexrelid = 'idx_listing_photos_received_waiting'::regclass", String.class);

		assertAll(
				() -> assertTrue(ofHolders.contains("idx_listing_photos_content_sha256"), ofHolders),
				() -> assertTrue(ofHolders.contains("idx_listing_photo_variants_sha256"), ofHolders),
				() -> assertTrue(ofWaiting.contains("idx_listing_photos_received_waiting"), ofWaiting),
				() -> assertEquals("((status)::text = '" + statusAsked.group(1) + "'::text)", conditionOfWaiting));
	}

	private void assertOutcome(ListingPhoto before, PhotoStatus status, PhotoRejectionReason reason, Instant finishedAt) {
		ListingPhoto read = find(before.id());
		assertAll(
				() -> assertEquals(status, read.status()),
				() -> assertEquals(reason, read.rejectionReasonOrNull()),
				() -> assertEquals(finishedAt, read.finishedAtOrNull()),
				() -> assertEquals(before.receivedAtOrNull(), read.receivedAtOrNull()),
				() -> assertEquals(before.quarantineKeyOrNull(), read.quarantineKeyOrNull()));
	}

	private void assertUnchanged(String photo, Supplier<Boolean> finish) {
		Map<String, Object> before = jdbc.queryForMap("SELECT * FROM listing_photos WHERE id = ?", photo);

		assertFalse(tx(finish), String.valueOf(before.get("status")));

		assertEquals(before, jdbc.queryForMap("SELECT * FROM listing_photos WHERE id = ?", photo));
		assertEquals(List.of(), variantRows(photo));
	}

	private ListingPhoto find(String photo) {
		return tx(() -> photos.find(photo)).orElseThrow();
	}

	private List<Map<String, Object>> variantRows(String photo) {
		return jdbc.queryForList("SELECT variant, attempt, sha256, size_bytes, width, height, processor_version, created_at"
				+ " FROM listing_photo_variants WHERE photo_id = ? ORDER BY variant", photo);
	}

	private static Map<String, Object> rowOf(ListingPhotoVariant variant) {
		return Map.of("variant", variant.kind().name(), "attempt", variant.attempt(), "sha256", variant.sha256(),
				"size_bytes", variant.sizeBytes(), "width", variant.width(), "height", variant.height(),
				"processor_version", variant.processorVersion(), "created_at", Timestamp.from(variant.createdAt()));
	}

	private boolean locked(String sha) {
		return tx(() -> {
			photos.lockContent(sha);
			return true;
		});
	}

	/** Until the other transaction is seen waiting for a content's lock; it must not get through. */
	private void awaitWaiter(Future<?> blocked) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (contentLocks(false) == 0) {
			assertFalse(blocked.isDone(), "the second transaction took the lock");
			assertTrue(System.nanoTime() < deadline, "nobody waits for the lock");
			pause();
		}
	}

	private int contentLocks(boolean granted) {
		return jdbc.queryForObject("SELECT count(*) FROM pg_locks l JOIN pg_database d ON d.oid = l.database"
				+ " WHERE d.datname = current_database() AND l.locktype = 'advisory' AND l.classid = ?"
				+ " AND l.objsubid = 2 AND l.granted = ?", Integer.class, CONTENT_LOCK_NAMESPACE, granted);
	}

	private static void await(Future<?> work) {
		try {
			work.get(30, TimeUnit.SECONDS);
		} catch (Exception e) {
			throw new AssertionError("the work did not end", e);
		}
	}

	private static void pause() {
		try {
			Thread.sleep(20);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AssertionError(e);
		}
	}

	/** The generic plan of the statement with the types JDBC sends, sequential scans off: an empty table hides nothing. */
	private String genericPlan(String namedSql, Parameter... parameters) {
		String sql = namedSql;
		List<String> types = new ArrayList<>();
		List<String> values = new ArrayList<>();
		for (Parameter parameter : parameters) {
			types.add(parameter.type());
			values.add(parameter.literal());
			sql = sql.replaceAll(":" + parameter.name() + "\\b", "\\$" + types.size());
		}
		String prepared = "PREPARE listing_photo_plan (" + String.join(", ", types) + ") AS " + sql;
		return tx(() -> {
			jdbc.execute("SET LOCAL enable_seqscan = off");
			jdbc.execute("SET LOCAL plan_cache_mode = force_generic_plan");
			jdbc.execute(prepared);
			List<String> plan = jdbc.queryForList("EXPLAIN EXECUTE listing_photo_plan (" + String.join(", ", values) + ")",
					String.class);
			jdbc.execute("DEALLOCATE listing_photo_plan");
			return String.join("\n", plan);
		});
	}

	private record Parameter(String name, String type, String literal) {
	}

	private static ReceivedSource sourceOf(ListingPhoto photo) {
		return new ReceivedSource(photo.id(), photo.quarantineKeyOrNull());
	}

	/** The three copies, by name of their kind; the last has the hash given. */
	private static List<ListingPhotoVariant> variants(int attempt, String sha, Instant createdAt) {
		return List.of(
				new ListingPhotoVariant(VariantKind.FULL, attempt, sha(), 4_000L, 4_000, 3_000, "dev-8.17.2", createdAt),
				new ListingPhotoVariant(VariantKind.PREVIEW, attempt, sha(), 1_600L, 1_600, 1_200, "dev-8.17.2", createdAt),
				new ListingPhotoVariant(VariantKind.THUMBNAIL, attempt, sha, 400L, 400, 300, "dev-8.17.2", createdAt));
	}

	private ListingPhoto awaiting(String listing, String sha, Instant createdAt, String captionOrNull) {
		String uploader = ids.generateId();
		return ListingPhoto.create(ids.generateId(), listing, uploader, ids.generateId(), uploader,
				LocalDate.of(2026, 12, 20), SpaceLabel.KITCHEN, captionOrNull, true, true, true, 5L, sha, createdAt);
	}

	private ListingPhoto received(String listing, String sha, Instant receivedAt) {
		return received(listing, sha, receivedAt, null);
	}

	private ListingPhoto received(String listing, String sha, Instant receivedAt, String captionOrNull) {
		ListingPhoto photo = awaiting(listing, sha, receivedAt, captionOrNull);
		String token = ids.generateId();
		photo.claim(token, receivedAt);
		photo.receive(token, receivedAt, PhotoObjectKeys.source(photo.id(), token));
		return photo;
	}

	private ListingPhoto finished(PhotoStatus status, String listing, String sha, Instant receivedAt,
			String captionOrNull) {
		ListingPhoto photo = received(listing, sha, receivedAt, captionOrNull);
		switch (status) {
			case READY -> photo.ready(receivedAt);
			case REJECTED -> photo.reject(PhotoRejectionReason.UNREADABLE, receivedAt);
			case FAILED -> photo.fail(receivedAt);
			default -> throw new IllegalArgumentException(status.name());
		}
		return photo;
	}

	private ListingPhoto insert(ListingPhoto photo) {
		return insertAt(photo, photo.createdAt());
	}

	private ListingPhoto insertAt(ListingPhoto photo, Instant addedAt) {
		return tx(() -> {
			photos.insert(photo, RevisionPhotoEntry.added(photo.listingId(), 1, photo.id(), addedAt));
			return photo;
		});
	}

	private String insertListing() {
		return insertListing(ids.generateId());
	}

	/** A listing of the unit with its revision 1, a Draft. */
	private String insertListing(String unitId) {
		String id = ids.generateId();
		created.add(id);
		Timestamp at = Timestamp.from(now());
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)",
				id, ListingCode.draw(RANDOM).value(), unitId, ids.generateId(), ids.generateId(), at, at);
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at)"
				+ " VALUES (?, ?, 1, 'DRAFT', ?, ?, ?)", ids.generateId(), id, ids.generateId(), at, at);
		return id;
	}

	/** A hash no other photo of this database holds. */
	private static String sha() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
