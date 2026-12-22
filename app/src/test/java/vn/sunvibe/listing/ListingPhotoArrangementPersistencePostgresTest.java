package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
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
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoArrangement;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The place and the cover of a revision's photos on a real PostgreSQL (listing-publish E06-S13 spec 5.4): the two
 * statements of an arrangement against the unique index of the cover, the read order, what a removed membership keeps, and
 * until when a photo counts as held by its listing. The set-up is that of {@link ListingPhotoPersistencePostgresTest}, so
 * this class shares its context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoArrangementPersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();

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
	private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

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
	void arrange_orderAndCover_readBackInOrder() {
		String listing = insertListing(1, 2);
		String first = insertPhoto(listing, 1, 0);
		String second = insertPhoto(listing, 1, 1);
		String third = insertPhoto(listing, 1, 2);
		String otherRevision = insertPhoto(listing, 2, 0);
		String sale = ids.generateId();

		arrange(listing, new PhotoArrangement(List.of(third, first, second), first), sale);

		assertEquals(List.of(third + " 1 false", first + " 2 true", second + " 3 false"), read(listing, 1));
		assertEquals(List.of(otherRevision + " null false"), read(listing, 2), "another revision stays as it was");
		assertEquals(new RevisionPhotoEntry(listing, 1, first, now, null, null, 2, true),
				tx(() -> photos.findMembership(listing, 1, first)).orElseThrow());
		assertEquals(List.of("PHOTOS_ARRANGED 1 " + sale), historyRows(listing));
		assertEquals(List.of(ListingHistoryAction.PHOTOS_ARRANGED), tx(() -> listings.findHistory(listing, null, 10))
				.stream().map(ListingHistoryEntry::action).toList());

		assertThrows(IllegalStateException.class, () -> tx(() -> {
			photos.arrange(listing, 1, new PhotoArrangement(List.of(first, second, third), third), entry(sale));
			throw new IllegalStateException("the command fails after the write");
		}));

		assertEquals(List.of(third + " 1 false", first + " 2 true", second + " 3 false"), read(listing, 1));
		assertEquals(1, historyRows(listing).size(), "the places and the history row are one transaction");
	}

	/** Spec 5.4: a partial unique index is checked row by row, so the old cover goes in a statement of its own. */
	@Test
	void arrange_coverMoves_noIndexRefusal() {
		String listing = insertListing(1);
		String first = insertPhoto(listing, 1, 0);
		String middle = insertPhoto(listing, 1, 1);
		String last = insertPhoto(listing, 1, 2);
		List<String> order = List.of(first, middle, last);

		for (String cover : List.of(first, last, first, middle)) {
			arrange(listing, new PhotoArrangement(order, cover), ids.generateId());

			assertEquals(List.of(cover), coversOf(listing));
			assertEquals(order, placesOf(listing));
		}
	}

	@Test
	void arrange_noCover_clearsTheOldOne() {
		String listing = insertListing(1);
		String first = insertPhoto(listing, 1, 0);
		String second = insertPhoto(listing, 1, 1);
		arrange(listing, new PhotoArrangement(List.of(first, second), first), ids.generateId());

		arrange(listing, new PhotoArrangement(List.of(second, first), null), ids.generateId());

		assertEquals(List.of(second + " 1 false", first + " 2 false"), read(listing, 1));
	}

	/** Spec 3.2 rule 3: a new photo goes last; without any place the photos stand as they were added. */
	@Test
	void findMembers_withoutPlace_lastByTime() {
		String listing = insertListing(1);
		String later = insertPhoto(listing, 1, 5);
		String earlier = insertPhoto(listing, 1, 3);
		assertEquals(List.of(earlier, later), placesOf(listing));

		arrange(listing, new PhotoArrangement(List.of(later, earlier), later), ids.generateId());
		String newest = insertPhoto(listing, 1, 1);
		String second = insertPhoto(listing, 1, 0);

		assertEquals(List.of(later + " 1 true", earlier + " 2 false", second + " null false", newest + " null false"),
				read(listing, 1));
	}

	/** Spec 5.4: a removed membership keeps its place and its cover, which say what it was; no index refuses it. */
	@Test
	void arrange_removedMember_keepsItsPlaceAndCover() {
		String listing = insertListing(1);
		String gone = insertPhoto(listing, 1, 0);
		String stays = insertPhoto(listing, 1, 1);
		String remover = ids.generateId();
		arrange(listing, new PhotoArrangement(List.of(stays, gone), gone), ids.generateId());
		assertTrue(tx(() -> photos.markRemoved(listing, 1, gone, remover, now, null)));
		assertEquals(List.of(stays + " 1 false"), read(listing, 1), "no cover is left");

		arrange(listing, new PhotoArrangement(List.of(stays), stays), ids.generateId());

		assertEquals(List.of(stays + " 1 true"), read(listing, 1));
		assertEquals(new RevisionPhotoEntry(listing, 1, gone, now, now, remover, 2, true),
				tx(() -> photos.findMembership(listing, 1, gone)).orElseThrow());
	}

	/** An arrangement is written whole or not at all: a photo the revision does not hold is a defect of the caller. */
	@Test
	void arrange_photoNotInRevision_refusedNothingWritten() {
		String listing = insertListing(1);
		String first = insertPhoto(listing, 1, 0);
		String unknown = ids.generateId();

		assertThrows(IllegalStateException.class,
				() -> arrange(listing, new PhotoArrangement(List.of(unknown, first), first), ids.generateId()));

		assertEquals(List.of(first + " null false"), read(listing, 1));
		assertEquals(List.of(), historyRows(listing));
	}

	/** Spec 4.2: a photo is held by any revision of its listing that did not take it out, whatever became of the others. */
	@Test
	void findHeld_twoRevisions_untilBothRemovedIt() {
		String listing = insertListing(1, 2);
		String other = insertListing(1);
		String photo = insertPhoto(listing, 1, 0);
		assertEquals(1, jdbc.update("INSERT INTO listing_revision_photos (listing_id, revision_no, photo_id, added_at)"
				+ " VALUES (?, 2, ?, ?)", listing, photo, Timestamp.from(now)));
		assertEquals(List.of(photo), held(listing, photo));
		assertEquals(List.of(), held(other, photo), "a photo of another listing");

		assertTrue(tx(() -> photos.markRemoved(listing, 2, photo, ids.generateId(), now, null)));
		assertEquals(List.of(photo), held(listing, photo));

		assertTrue(tx(() -> photos.markRemoved(listing, 1, photo, ids.generateId(), now, null)));
		assertEquals(List.of(), held(listing, photo));
	}

	private List<String> held(String listing, String photo) {
		return tx(() -> photos.findHeld(listing, photo)).stream().map(ListingPhoto::id).toList();
	}

	private void arrange(String listing, PhotoArrangement arrangement, String actor) {
		assertNull(tx(() -> {
			photos.arrange(listing, 1, arrangement, entry(actor));
			return null;
		}));
	}

	private ListingHistoryEntry entry(String actor) {
		return new ListingHistoryEntry(ids.generateId(), ListingHistoryAction.PHOTOS_ARRANGED, 1, actor, now);
	}

	/** The members in the read order, each as its photo, its place and whether it is the cover. */
	private List<String> read(String listing, int revisionNo) {
		return tx(() -> photos.findMembers(listing, revisionNo)).stream().map(member -> member.photo().id() + " "
				+ member.entry().positionOrNull() + " " + member.entry().cover()).toList();
	}

	private List<String> placesOf(String listing) {
		return tx(() -> photos.findMembers(listing, 1)).stream().map(member -> member.photo().id()).toList();
	}

	private List<String> coversOf(String listing) {
		return tx(() -> photos.findMembers(listing, 1)).stream().filter(member -> member.entry().cover())
				.map(member -> member.photo().id()).toList();
	}

	/** A photo of the revision added so many seconds after {@link #now}. */
	private String insertPhoto(String listing, int revisionNo, int addedAfterSeconds) {
		String uploader = ids.generateId();
		ListingPhoto photo = ListingPhoto.create(ids.generateId(), listing, uploader, ids.generateId(), uploader,
				LocalDate.of(2026, 12, 20), SpaceLabel.KITCHEN, null, true, true, true, 5L, "a".repeat(64), now);
		tx(() -> {
			photos.insert(photo, RevisionPhotoEntry.added(listing, revisionNo, photo.id(), now.plusSeconds(addedAfterSeconds)));
			return null;
		});
		return photo.id();
	}

	private List<String> historyRows(String listing) {
		return jdbc.queryForList("SELECT action || ' ' || revision_no || ' ' || actor_user_id FROM listing_history"
				+ " WHERE listing_id = ? ORDER BY occurred_at, id", String.class, listing);
	}

	/** A listing with Needs changes revisions of the numbers given, the last one a Draft. */
	private String insertListing(int... revisionNumbers) {
		String id = ids.generateId();
		created.add(id);
		Timestamp at = Timestamp.from(now);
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

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}
}
