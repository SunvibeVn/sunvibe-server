package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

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
import vn.sunvibe.listing.core.domain.exception.PhotoUploadKeyTakenException;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.photo.DraftPhotos;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoStatus;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The photos' persistence on a real PostgreSQL (listing-publish E06-S11 spec 5.4, 3.5): the guarded updates and their row
 * counts, the members' order, the live rule at its edges in both counts, the Draft's photos, the upload key's conflict,
 * the uploader's lock and the history rows. The annotations are those of {@link ListingReviewPersistencePostgresTest},
 * so this class shares its context; times come from the JVM clock. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoPersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Duration ONE_MICRO = Duration.of(1, ChronoUnit.MICROS);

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
			jdbc.update("DELETE FROM listing_history WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listings WHERE id = ?", id);
		}
		created.clear();
	}

	@Test
	void insert_newPhoto_readBackEveryField() {
		String listing = insertListing(1);
		String uploader = ids.generateId();
		Instant now = now();
		ListingPhoto photo = ListingPhoto.create(ids.generateId(), listing, uploader, ids.generateId(), ids.generateId(),
				LocalDate.of(2026, 12, 20), SpaceLabel.EXTERIOR, "Mặt tiền nhà, nhìn từ đường 🌿", true, true, true, 20_971_520L,
				"ab".repeat(32), now);

		insert(photo, 1, now);

		ListingPhoto read = tx(() -> photos.findInListing(listing, photo.id())).orElseThrow();
		assertAll(
				() -> assertEquals(photo.id(), read.id()),
				() -> assertEquals(listing, read.listingId()),
				() -> assertEquals(uploader, read.uploadedBy()),
				() -> assertEquals(photo.uploadKey(), read.uploadKey()),
				() -> assertTrue(read.sameRequest(listing, photo.photographerId(), photo.capturedOn(), SpaceLabel.EXTERIOR,
						photo.captionOrNull(), true, true, true, 20_971_520L, "ab".repeat(32))),
				() -> assertEquals(PhotoStatus.AWAITING_CONTENT, read.status()),
				() -> assertEquals(now, read.createdAt()),
				() -> assertEquals(now.plus(ListingPhoto.UPLOAD_WINDOW), read.uploadDeadline()),
				() -> assertNull(read.claimTokenOrNull()),
				() -> assertNull(read.claimedUntilOrNull()),
				() -> assertNull(read.receivedAtOrNull()),
				() -> assertNull(read.quarantineKeyOrNull()));
		RevisionPhotoEntry entry = new RevisionPhotoEntry(listing, 1, photo.id(), now, null, null);
		assertEquals(Optional.of(entry), tx(() -> photos.findMembership(listing, 1, photo.id())));
		assertEquals(Optional.of(entry), tx(() -> photos.findFirstMembership(listing, photo.id())));
		assertEquals(photo.id(), tx(() -> photos.findByUploadKey(uploader, photo.uploadKey())).orElseThrow().id());

		String other = insertListing(1);
		assertAll(
				() -> assertTrue(tx(() -> photos.findInListing(other, photo.id())).isEmpty()),
				() -> assertTrue(tx(() -> photos.findMembership(other, 1, photo.id())).isEmpty()),
				() -> assertTrue(tx(() -> photos.findMembership(listing, 2, photo.id())).isEmpty()),
				() -> assertTrue(tx(() -> photos.findFirstMembership(other, photo.id())).isEmpty()),
				() -> assertTrue(tx(() -> photos.findByUploadKey(ids.generateId(), photo.uploadKey())).isEmpty()));
	}

	/** Spec 5.4: every guarded update answers whether its row changed, and a refused one changes nothing. */
	@Test
	void guardedUpdates_rowCounts() {
		String listing = insertListing(1);
		String uploader = ids.generateId();
		Instant now = now();
		String photo = insert(awaiting(listing, uploader, now, null), 1, now).id();
		String first = ids.generateId();
		String second = ids.generateId();
		Instant end = now.plus(ListingPhoto.CLAIM_TIME);

		assertTrue(tx(() -> photos.claim(photo, first, now, end)));
		assertEquals(end, tx(() -> photos.findInListing(listing, photo)).orElseThrow().claimedUntilOrNull());
		assertFalse(tx(() -> photos.claim(photo, second, end.minus(ONE_MICRO), end.plusSeconds(900))), "a live claim");
		assertEquals(first, claimTokenOf(photo));
		assertTrue(tx(() -> photos.claim(photo, second, end, end.plusSeconds(900))), "the claim has ended");
		assertEquals(second, claimTokenOf(photo));

		assertFalse(tx(() -> photos.release(photo, first)), "another token");
		assertEquals(second, claimTokenOf(photo));
		assertTrue(tx(() -> photos.release(photo, second)));
		assertNull(claimTokenOf(photo));
		assertNull(tx(() -> photos.findInListing(listing, photo)).orElseThrow().claimedUntilOrNull());

		assertTrue(tx(() -> photos.claim(photo, first, now, end)));
		assertFalse(tx(() -> photos.markReceived(listing, photo, second, now, "k/2", added(uploader, 1, now))),
				"another token");
		assertEquals("AWAITING_CONTENT", statusOf(photo));
		assertEquals(0, historyRows(listing).size(), "a refused receipt writes no history");
		assertTrue(tx(() -> photos.markReceived(listing, photo, first, now, "k/1", added(uploader, 1, now))));
		ListingPhoto received = tx(() -> photos.findInListing(listing, photo)).orElseThrow();
		assertAll(
				() -> assertEquals(PhotoStatus.RECEIVED, received.status()),
				() -> assertEquals(now, received.receivedAtOrNull()),
				() -> assertEquals("k/1", received.quarantineKeyOrNull()),
				() -> assertNull(received.claimTokenOrNull()),
				() -> assertNull(received.claimedUntilOrNull()));
		assertFalse(tx(() -> photos.claim(photo, second, now, end)), "a received photo");
		assertFalse(tx(() -> photos.markReceived(listing, photo, first, now, "k/3", added(uploader, 1, now))));

		String remover = ids.generateId();
		assertTrue(tx(() -> photos.markRemoved(listing, 1, photo, remover, now, null)));
		assertFalse(tx(() -> photos.markRemoved(listing, 1, photo, uploader, now.plusSeconds(1),
				removed(uploader, 1, now))), "already removed");
		assertEquals(Optional.of(new RevisionPhotoEntry(listing, 1, photo, now, now, remover)),
				tx(() -> photos.findMembership(listing, 1, photo)));
		assertEquals(1, historyRows(listing).size());
	}

	@Test
	void findMembers_addedAtThenPhotoIdOrder() {
		String listing = insertListing(1, 2);
		String uploader = ids.generateId();
		Instant now = now();
		List<String> tied = List.of(ids.generateId(), ids.generateId()).stream().sorted().toList();
		insert(awaiting(tied.get(1), listing, uploader, now, null), 1, now.plusSeconds(5));
		insert(awaiting(tied.get(0), listing, uploader, now, null), 1, now.plusSeconds(5));
		String earliest = insert(received(listing, uploader, now, "Phòng khách"), 1, now).id();
		String gone = insert(received(listing, uploader, now, "Bếp"), 1, now.plusSeconds(1)).id();
		assertTrue(tx(() -> photos.markRemoved(listing, 1, gone, uploader, now, null)));
		insert(received(listing, uploader, now, "Ban công"), 2, now);

		List<ListingPhotoDomainRepository.Member> members = tx(() -> photos.findMembers(listing, 1));

		assertEquals(List.of(earliest, tied.get(0), tied.get(1)),
				members.stream().map(member -> member.photo().id()).toList());
		assertEquals(List.of(new RevisionPhotoEntry(listing, 1, earliest, now, null, null),
						new RevisionPhotoEntry(listing, 1, tied.get(0), now.plusSeconds(5), null, null),
						new RevisionPhotoEntry(listing, 1, tied.get(1), now.plusSeconds(5), null, null)),
				members.stream().map(ListingPhotoDomainRepository.Member::entry).toList());
		assertEquals("Phòng khách", members.getFirst().photo().captionOrNull());
		assertEquals(List.of(), tx(() -> photos.findMembers(ids.generateId(), 1)));
	}

	/** Spec 3.5: the two SQL counts and {@link ListingPhoto#isLive} hold one rule at the deadline and the claim's end. */
	@Test
	void countLiveAndFindDraftPhotos_deadlineAndClaimEdges_agree() {
		String listing = insertListing(1);
		String uploader = ids.generateId();
		Instant createdAt = now();
		Instant deadline = createdAt.plus(ListingPhoto.UPLOAD_WINDOW);
		Instant claimEnd = deadline.plusSeconds(600);
		insert(received(listing, uploader, createdAt, null), 1, createdAt);
		insert(awaiting(listing, uploader, createdAt, null), 1, createdAt);
		String claimed = insert(awaiting(listing, uploader, createdAt, null), 1, createdAt).id();
		assertTrue(tx(() -> photos.claim(claimed, ids.generateId(), claimEnd.minus(ListingPhoto.CLAIM_TIME), claimEnd)));

		assertLive(3, listing, deadline.minus(ONE_MICRO));
		assertLive(2, listing, deadline);
		assertLive(2, listing, claimEnd.minus(ONE_MICRO));
		assertLive(1, listing, claimEnd);
	}

	private void assertLive(int expected, String listing, Instant at) {
		assertEquals(expected, tx(() -> photos.countLive(listing, 1, at)), "countLive at " + at);
		assertEquals(expected, tx(() -> listings.findDraftPhotos(listing, 1, at)).liveCount(), "findDraftPhotos at " + at);
		assertEquals(expected, tx(() -> photos.findMembers(listing, 1)).stream()
				.filter(member -> member.photo().isLive(at)).count(), "isLive at " + at);
	}

	@Test
	void findDraftPhotos_removedAndOtherRevisionsLeftOut_receivedCaptionsInOrder() {
		String listing = insertListing(1, 2);
		String uploader = ids.generateId();
		Instant now = now();
		insert(received(listing, uploader, now, "Bếp có cửa sổ"), 1, now.plusSeconds(2));
		insert(received(listing, uploader, now, "Phòng khách"), 1, now.plusSeconds(1));
		insert(received(listing, uploader, now, null), 1, now);
		insert(awaiting(listing, uploader, now, "Chưa có tệp"), 1, now);
		insert(awaiting(listing, uploader, now.minusSeconds(7_200), "Đã quá hạn"), 1, now);
		String gone = insert(received(listing, uploader, now, "Đã gỡ"), 1, now).id();
		assertTrue(tx(() -> photos.markRemoved(listing, 1, gone, uploader, now, null)));
		insert(received(listing, uploader, now, "Bản khác"), 2, now);

		assertEquals(new DraftPhotos(4, 4, false, List.of("Phòng khách", "Bếp có cửa sổ")),
				tx(() -> listings.findDraftPhotos(listing, 1, now)));
		assertEquals(4, tx(() -> photos.countLive(listing, 1, now)));
		assertEquals(DraftPhotos.NONE, tx(() -> listings.findDraftPhotos(listing, 3, now)));
		assertEquals(DraftPhotos.NONE, tx(() -> listings.findDraftPhotos(ids.generateId(), 1, now)));
	}

	/** Spec 4.2 row 10b, E06S11-P16: a second listing's photo under the uploader's used key is named, not a 500. */
	@Test
	void insert_sameUploaderSameKey_conflictNotServerError() {
		String listing = insertListing(1);
		String other = insertListing(1);
		String uploader = ids.generateId();
		Instant now = now();
		ListingPhoto first = insert(awaiting(listing, uploader, now, null), 1, now);
		ListingPhoto twin = withKey(other, uploader, first.uploadKey(), now);

		assertThrows(PhotoUploadKeyTakenException.class, () -> insert(twin, 1, now));

		assertEquals(0, count("SELECT count(*) FROM listing_photos WHERE listing_id = ?", other));
		assertEquals(0, count("SELECT count(*) FROM listing_revision_photos WHERE listing_id = ?", other));
		insert(withKey(other, ids.generateId(), first.uploadKey(), now), 1, now);
		assertEquals(1, count("SELECT count(*) FROM listing_revision_photos WHERE listing_id = ?", other));
	}

	/** E06S11-P2: the two-key advisory lock of the namespace 0x4C505550, one per uploader, until the transaction ends. */
	@Test
	void lockUploader_namespaceKey_heldUntilCommit() {
		String uploader = ids.generateId();
		String another = ids.generateId();

		int held = tx(() -> {
			photos.lockUploader(uploader);
			photos.lockUploader(uploader);
			int one = uploaderLocks();
			photos.lockUploader(another);
			assertEquals(one + 1, uploaderLocks());
			return one;
		});

		assertEquals(1, held);
		assertEquals(0, uploaderLocks());
		assertThrows(IllegalStateException.class, () -> photos.lockUploader(uploader), "no transaction holds it");
	}

	/** Spec 5.8: one row each, with the revision, the actor and the time; a removal without an entry leaves none. */
	@Test
	void markReceivedAndRemoved_historyRowsWithActorAndRevision() {
		String listing = insertListing(1, 2);
		String uploader = ids.generateId();
		String remover = ids.generateId();
		String token = ids.generateId();
		Instant now = now();
		String photo = insert(awaiting(listing, uploader, now, null), 2, now).id();
		String awaiting = insert(awaiting(listing, uploader, now, null), 2, now).id();
		tx(() -> photos.claim(photo, token, now, now.plusSeconds(900)));

		tx(() -> photos.markReceived(listing, photo, token, now.plusSeconds(1), "k", added(uploader, 2, now.plusSeconds(1))));
		tx(() -> photos.markRemoved(listing, 2, photo, remover, now.plusSeconds(2), removed(remover, 2, now.plusSeconds(2))));
		tx(() -> photos.markRemoved(listing, 2, awaiting, remover, now.plusSeconds(3), null));

		assertEquals(List.of("PHOTO_ADDED 2 " + uploader, "PHOTO_REMOVED 2 " + remover), historyRows(listing));
		assertEquals(List.of(ListingHistoryAction.PHOTO_REMOVED, ListingHistoryAction.PHOTO_ADDED),
				tx(() -> listings.findHistory(listing, null, 10)).stream().map(ListingHistoryEntry::action).toList());
	}

	/** Spec 4.2 row 15, 4.3 row 15: the records created after the instant, and the claims that run at it. */
	@Test
	void uploaderCounts_recordsOfTheHourAndLiveClaims() {
		String listing = insertListing(1);
		String uploader = ids.generateId();
		Instant now = now();
		Instant hourAgo = now.minusSeconds(3_600);
		insert(awaiting(listing, uploader, hourAgo, null), 1, hourAgo);
		String oldest = insert(awaiting(listing, uploader, hourAgo.plus(ONE_MICRO), null), 1, now).id();
		String newest = insert(awaiting(listing, uploader, now, null), 1, now).id();
		insert(awaiting(listing, ids.generateId(), now, null), 1, now);
		assertEquals(2, tx(() -> photos.countCreatedSince(uploader, hourAgo)));
		assertEquals(Optional.of(hourAgo.plus(ONE_MICRO)), tx(() -> photos.oldestCreatedSince(uploader, hourAgo)));
		assertEquals(Optional.empty(), tx(() -> photos.oldestCreatedSince(uploader, now)));
		assertEquals(0, tx(() -> photos.countLiveClaims(uploader, now)));
		assertEquals(Optional.empty(), tx(() -> photos.earliestClaimEnd(uploader, now)));

		tx(() -> photos.claim(oldest, ids.generateId(), now, now.plusSeconds(100)));
		tx(() -> photos.claim(newest, ids.generateId(), now, now.plusSeconds(200)));

		assertEquals(2, tx(() -> photos.countLiveClaims(uploader, now)));
		assertEquals(Optional.of(now.plusSeconds(100)), tx(() -> photos.earliestClaimEnd(uploader, now)));
		assertEquals(1, tx(() -> photos.countLiveClaims(uploader, now.plusSeconds(100))));
		assertEquals(Optional.of(now.plusSeconds(200)), tx(() -> photos.earliestClaimEnd(uploader, now.plusSeconds(100))));
	}

	private int uploaderLocks() {
		return count("SELECT count(*) FROM pg_locks l JOIN pg_database d ON d.oid = l.database"
				+ " WHERE d.datname = current_database() AND l.locktype = 'advisory' AND l.classid = 1280333136"
				+ " AND l.objsubid = 2 AND l.granted");
	}

	private ListingPhoto awaiting(String listing, String uploader, Instant createdAt, String captionOrNull) {
		return awaiting(ids.generateId(), listing, uploader, createdAt, captionOrNull);
	}

	private ListingPhoto awaiting(String id, String listing, String uploader, Instant createdAt, String captionOrNull) {
		return ListingPhoto.create(id, listing, uploader, ids.generateId(), uploader, LocalDate.of(2026, 12, 20),
				SpaceLabel.KITCHEN, captionOrNull, true, true, true, 5L, "a".repeat(64), createdAt);
	}

	private ListingPhoto withKey(String listing, String uploader, String uploadKey, Instant createdAt) {
		return ListingPhoto.create(ids.generateId(), listing, uploader, uploadKey, uploader, LocalDate.of(2026, 12, 20),
				SpaceLabel.KITCHEN, null, true, true, true, 5L, "a".repeat(64), createdAt);
	}

	private ListingPhoto received(String listing, String uploader, Instant createdAt, String captionOrNull) {
		ListingPhoto photo = awaiting(listing, uploader, createdAt, captionOrNull);
		String token = ids.generateId();
		photo.claim(token, createdAt);
		photo.receive(token, createdAt, photo.id() + "/" + token);
		return photo;
	}

	private ListingPhoto insert(ListingPhoto photo, int revisionNo, Instant addedAt) {
		return tx(() -> {
			photos.insert(photo, RevisionPhotoEntry.added(photo.listingId(), revisionNo, photo.id(), addedAt));
			return photo;
		});
	}

	private ListingHistoryEntry added(String actor, int revisionNo, Instant at) {
		return new ListingHistoryEntry(ids.generateId(), ListingHistoryAction.PHOTO_ADDED, revisionNo, actor, at);
	}

	private ListingHistoryEntry removed(String actor, int revisionNo, Instant at) {
		return new ListingHistoryEntry(ids.generateId(), ListingHistoryAction.PHOTO_REMOVED, revisionNo, actor, at);
	}

	private List<String> historyRows(String listing) {
		return jdbc.queryForList("SELECT action || ' ' || revision_no || ' ' || actor_user_id FROM listing_history"
				+ " WHERE listing_id = ? ORDER BY occurred_at, id", String.class, listing);
	}

	private String claimTokenOf(String photo) {
		return jdbc.queryForObject("SELECT claim_token FROM listing_photos WHERE id = ?", String.class, photo);
	}

	private String statusOf(String photo) {
		return jdbc.queryForObject("SELECT status FROM listing_photos WHERE id = ?", String.class, photo);
	}

	/** A listing with Needs changes revisions of the numbers given, the last one a Draft. */
	private String insertListing(int... revisionNumbers) {
		String id = ids.generateId();
		created.add(id);
		Timestamp at = Timestamp.from(now());
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)",
				id, ListingCode.draw(RANDOM).value(), ids.generateId(), ids.generateId(), ids.generateId(), at, at);
		for (int number : revisionNumbers) {
			jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
							+ " updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)", ids.generateId(), id, number,
					number == revisionNumbers[revisionNumbers.length - 1] ? "DRAFT" : "NEEDS_CHANGES", ids.generateId(), at, at);
		}
		return id;
	}

	private int count(String sql, Object... arguments) {
		return jdbc.queryForObject(sql, Integer.class, arguments);
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
