package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * Who a photo makes an author of its revision (listing-publish US-4 AC-4, E-6; E06-S11 spec 5.8, S11-AC-8): the uploader
 * of a received photo and whoever removes one, so neither reviews the revision; a record whose bytes never came makes no
 * author. The annotations are those of {@link ListingReviewPersistencePostgresTest}, so this class shares its context.
 * Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoAuthorsPostgresTest {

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

	private String listing;
	private String creator;
	private String revisionId;
	private String copyId;

	/** A returned revision and its copy, the open Draft, both created by one Sale. */
	@BeforeEach
	void insertListing() {
		listing = ids.generateId();
		creator = ids.generateId();
		revisionId = ids.generateId();
		copyId = ids.generateId();
		Timestamp at = Timestamp.from(now());
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)", listing,
				ListingCode.draw(RANDOM).value(), ids.generateId(), ids.generateId(), creator, at, at);
		insertRevision(revisionId, 1, "NEEDS_CHANGES", null, at);
		insertRevision(copyId, 2, "DRAFT", 1, at);
	}

	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_history WHERE listing_id = ?", listing);
		jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", listing);
		jdbc.update("DELETE FROM listings WHERE id = ?", listing);
	}

	@Test
	void findAuthors_uploaderAndRemover_authors() {
		String uploader = ids.generateId();
		String remover = ids.generateId();
		Instant now = now();
		String photo = record(uploader, now);
		String token = ids.generateId();
		assertTrue(tx(() -> photos.claim(photo, token, now, now.plusSeconds(900))));

		assertTrue(tx(() -> photos.markReceived(listing, photo, token, now, photo + "/" + token,
				entry(ListingHistoryAction.PHOTO_ADDED, uploader, now))));
		assertEquals(Set.of(creator, uploader), authorsOf(revisionId));

		assertTrue(tx(() -> photos.markRemoved(listing, 1, photo, remover, now,
				entry(ListingHistoryAction.PHOTO_REMOVED, remover, now))));
		assertEquals(Set.of(creator, uploader, remover), authorsOf(revisionId));
		assertEquals(Set.of(creator, uploader, remover), authorsOf(copyId), "followed back through the copy");
	}

	@Test
	void findAuthors_awaitingPhotoCreator_notAuthor() {
		record(ids.generateId(), now());

		assertEquals(Set.of(creator), authorsOf(revisionId));
	}

	private Set<String> authorsOf(String id) {
		return tx(() -> listings.findAuthors(List.of(id))).get(id);
	}

	private String record(String uploader, Instant now) {
		ListingPhoto photo = ListingPhoto.create(ids.generateId(), listing, uploader, ids.generateId(), uploader,
				LocalDate.of(2026, 12, 20), SpaceLabel.BEDROOM, null, true, true, true, 5L, "a".repeat(64), now);
		return tx(() -> {
			photos.insert(photo, RevisionPhotoEntry.added(listing, 1, photo.id(), now));
			return photo.id();
		});
	}

	private ListingHistoryEntry entry(ListingHistoryAction action, String actor, Instant at) {
		return new ListingHistoryEntry(ids.generateId(), action, 1, actor, at);
	}

	private void insertRevision(String id, int number, String status, Integer copiedFrom, Timestamp at) {
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at,"
				+ " updated_at, copied_from_revision_no) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", id, listing, number, status,
				creator, at, at, copiedFrom);
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
