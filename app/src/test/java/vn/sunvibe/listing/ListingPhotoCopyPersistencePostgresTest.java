package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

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

import vn.sunvibe.EmptyTablePlan;
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.domain.model.listing.DisplayConditions;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessChannel;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessOutcome;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessRecord;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessSummary;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.PauseReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.PublicFingerprint;
import vn.sunvibe.listing.core.domain.model.listing.PutLiveMoment;
import vn.sunvibe.listing.core.domain.model.listing.StopNote;
import vn.sunvibe.listing.core.domain.model.listing.UnitAvailability;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhotoVariant;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyErrorCode;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.policy.listing.FreshnessPolicy;
import vn.sunvibe.listing.core.domain.repository.ListingDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository.PublicPhotoRow;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository.Source;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository.ReadyPhoto;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.infrastructure.persistence.support.ListingPhotoCopySql;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The record of the public copies on a real PostgreSQL (listing-publish E06-S14 spec 5.2 to 5.4): the places of a
 * revision's photos, one claim per attempt, each guarded step with every guard broken once, the image rows and the
 * indexes of the reads. The annotations are those of {@link ListingPhotoPersistencePostgresTest}, so this class shares its
 * context; times come from the JVM clock. Needs Docker; a Linux run is the evidence of the race case.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoCopyPersistencePostgresTest {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Duration ONE_MICRO = Duration.of(1, ChronoUnit.MICROS);
	private static final Duration LEASE = Duration.ofMinutes(2);
	private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
	private static final String FIRST = "01CPYTOKENF1RST00000000001";
	private static final String SECOND = "01CPYTOKENSEC0ND0000000001";

	@Autowired
	private ListingPhotoCopyDomainRepository copies;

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

	private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private final List<String> created = new ArrayList<>();
	private String listing;

	/** The claim and the due reads look at every listing. */
	@BeforeEach
	void onlyOwnCopies() {
		deleteCopies();
		listing = insertListing("APPROVED");
	}

	@AfterEach
	void deleteRows() {
		deleteCopies();
		for (String id : created) {
			jdbc.update("DELETE FROM listing_freshness_records WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_pauses WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_history WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", id);
			jdbc.update("DELETE FROM listings WHERE id = ?", id);
		}
		created.clear();
	}

	/** Spec 5.2: a record whose file never came is no photo of the revision, and with it a place would be 21. */
	@Test
	void findReadyPhotos_twentyBesideAnUnreceived_places1To20() {
		insert(photo(listing, SpaceLabel.OTHER, null, DAY), 1, false);
		List<String> ready = new ArrayList<>();
		for (int place = 2; place <= 21; place++) {
			ready.add(ready(listing, SpaceLabel.BEDROOM, null, place, place == 5));
		}

		List<ReadyPhoto> found = tx(() -> photos.findReadyPhotos(listing, 1));

		assertEquals(ready, found.stream().map(ReadyPhoto::photoId).toList());
		assertEquals(IntStream.rangeClosed(1, 20).boxed().toList(),
				found.stream().map(ReadyPhoto::place).toList());
		assertEquals(List.of(4), found.stream().filter(ReadyPhoto::cover).map(ReadyPhoto::place).toList());
	}

	/** Spec 5.2: a marked photo keeps its place, because its copy may be live; one taken out has none. */
	@Test
	void findReadyPhotos_removedAndMarked_removedLeftOutMarkedCounted() {
		String removed = ready(listing, SpaceLabel.KITCHEN, null, 1, false);
		String marked = ready(listing, SpaceLabel.BEDROOM, "Phòng ngủ", 2, true);
		String last = ready(listing, SpaceLabel.EXTERIOR, null, 3, false);
		assertTrue(tx(() -> photos.markRemoved(listing, 1, removed, ids.generateId(), now, null)));
		assertTrue(tx(() -> photos.bar(marked, ids.generateId(), now)));

		assertEquals(List.of(new ReadyPhoto(marked, 1, true, SpaceLabel.BEDROOM, "Phòng ngủ", DAY, true),
						new ReadyPhoto(last, 2, false, SpaceLabel.EXTERIOR, null, DAY, false)),
				tx(() -> photos.findReadyPhotos(listing, 1)));
		assertEquals(List.of(), tx(() -> photos.findReadyPhotos(listing, 2)));
	}

	@Test
	void findReadyPhotos_orderNullsLastThenAddedThenId() {
		String unplacedLater = readyAt(listing, null, now.plusSeconds(2));
		List<String> unplacedAtOnce = Stream.of(readyAt(listing, null, now), readyAt(listing, null, now))
				.sorted().toList();
		String placed = readyAt(listing, 7, now.plusSeconds(9));

		assertEquals(List.of(placed, unplacedAtOnce.get(0), unplacedAtOnce.get(1), unplacedLater),
				tx(() -> photos.findReadyPhotos(listing, 1)).stream().map(ReadyPhoto::photoId).toList());
	}

	/** R-10: a claim that has not committed yet holds its attempt; another worker goes on to the next one, or has none. */
	@Test
	void claimDue_twoConnections_oneClaimEach() {
		String oldest = attempt(ready(listing), now.minusSeconds(2));
		String next = attempt(ready(listing), now.minusSeconds(1));
		try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
			tx(() -> {
				assertEquals(oldest, copies.claimDue(FIRST, now, now.plus(LEASE)).orElseThrow().imageId());

				assertEquals(Optional.of(next), await(executor.submit(() -> claim(SECOND))).map(PhotoCopy::imageId));
				assertEquals(Optional.empty(), await(executor.submit(() -> claim(SECOND))));
				return null;
			});
		}

		assertEquals(FIRST, row(oldest).get("lease_token"));
		assertEquals(SECOND, row(next).get("lease_token"));
	}

	@Test
	void claimDue_notDueLeasedOrNotCopying_empty() {
		attempt(ready(listing), now.plus(ONE_MICRO));
		assertEquals(Optional.empty(), claim(FIRST), "due later");

		String due = attempt(ready(listing), now);
		PhotoCopy claimed = claim(FIRST).orElseThrow();
		assertAll(
				() -> assertEquals(due, claimed.imageId()),
				() -> assertEquals(PhotoCopyState.COPYING, claimed.state()),
				() -> assertEquals(FIRST, claimed.leaseTokenOrNull()),
				() -> assertEquals(now.plus(LEASE), claimed.leaseUntilOrNull()));
		assertEquals(Optional.empty(), tx(() -> copies.claimDue(SECOND, now.plus(LEASE).plusSeconds(1), now.plusSeconds(999))
				.filter(copy -> copy.imageId().equals(due))), "claimed once in its life, its lease over or not");

		deleteCopies();
		String abandoned = attempt(ready(listing), now);
		assertTrue(tx(() -> copies.beginRemoval(find(abandoned), now, null)));
		assertEquals(Optional.empty(), claim(FIRST), "being removed");
	}

	@Test
	void claimDue_oldestFirst() {
		String second = attempt(ready(listing), now.minusSeconds(1));
		String first = attempt(ready(listing), now.minusSeconds(5));
		String third = attempt(ready(listing), now);

		assertEquals(List.of(first, second, third), List.of(claim(FIRST).orElseThrow().imageId(),
				claim(FIRST).orElseThrow().imageId(), claim(FIRST).orElseThrow().imageId()));
	}

	@Test
	void findSources_publicVariantsOnly_withTheirRows() {
		String photo = ready(listing);

		List<Source> sources = tx(() -> copies.findSources(photo));

		assertEquals(List.of(VariantKind.PREVIEW, VariantKind.THUMBNAIL), sources.stream().map(Source::kind).toList());
		assertAll(sources.stream().map(source -> () -> assertEquals(Map.of("attempt", source.attempt(), "size_bytes",
						source.sizeBytes(), "sha256", source.sha256()),
				jdbc.queryForMap("SELECT attempt, size_bytes, sha256 FROM listing_photo_variants WHERE photo_id = ? AND"
						+ " variant = ?", photo, source.kind().name()))));
		assertFalse(sources.toString().contains(sources.getFirst().sha256()));
	}

	/** R-9 and the fence: nothing goes live under another token, out of another state or after the lease. */
	@Test
	void putLive_eachBrokenGuard_nothing() {
		String copy = attempt(ready(listing), now);
		assertFalse(tx(() -> copies.putLive(copy, FIRST, now)), "never claimed");
		assertEquals(copy, claim(FIRST).orElseThrow().imageId());
		Map<String, Object> before = row(copy);

		assertAll(
				() -> assertFalse(tx(() -> copies.putLive(copy, SECOND, now)), "another token"),
				() -> assertFalse(tx(() -> copies.putLive(copy, FIRST, now.plus(LEASE))), "a lease that ends now"),
				() -> assertEquals(before, row(copy)));
		assertTrue(tx(() -> copies.putLive(copy, FIRST, now.plus(LEASE).minus(ONE_MICRO))));

		assertEquals("LIVE", row(copy).get("state"));
		assertEquals(now.plus(LEASE).minus(ONE_MICRO), instant(copy, "live_at"));
		assertFalse(tx(() -> copies.putLive(copy, FIRST, now)), "already live");

		String abandoned = claimed(ready(listing));
		assertTrue(tx(() -> copies.beginRemoval(find(abandoned), now, null)));
		assertFalse(tx(() -> copies.putLive(abandoned, FIRST, now)), "being removed");
	}

	@Test
	void beginRemoval_neverLive_firstPassDueNow() {
		String copy = claimed(ready(listing));

		assertTrue(tx(() -> copies.beginRemoval(find(copy), now.plusSeconds(1), PhotoCopyErrorCode.LEASE_ENDED)));

		assertAll(
				() -> assertEquals("REMOVING", row(copy).get("state")),
				() -> assertEquals(now.plusSeconds(1), instant(copy, "removing_at")),
				() -> assertEquals(now.plusSeconds(1), instant(copy, "pass_due_at")),
				() -> assertNull(row(copy).get("first_pass_at")),
				() -> assertEquals("LEASE_ENDED", row(copy).get("last_error_code")),
				() -> assertEquals(List.of(copy), imageIds(tx(() -> copies.findDuePasses(now.plusSeconds(1), 10)))),
				() -> assertEquals(List.of(), tx(() -> copies.findDuePasses(now.plusSeconds(1).minus(ONE_MICRO), 10))),
				() -> assertFalse(tx(() -> copies.hasLiveRemovals(listing))));
	}

	/** The removal of a copy that was public is the consumer's: no pass of the worker ever takes it. */
	@Test
	void beginRemoval_live_noPassOfTheWorker() {
		String copy = live(ready(listing));

		assertTrue(tx(() -> copies.beginRemoval(find(copy), now.plusSeconds(1), null)));

		assertAll(
				() -> assertEquals("REMOVING", row(copy).get("state")),
				() -> assertNull(row(copy).get("pass_due_at")),
				() -> assertEquals(List.of(), tx(() -> copies.findDuePasses(now.plusSeconds(999), 10))),
				() -> assertTrue(tx(() -> copies.hasLiveRemovals(listing))),
				() -> assertEquals(List.of(copy), imageIds(tx(() -> copies.findLiveRemovals(listing, 10)))));
	}

	/** The state and the token are those that were read: what moved in between is not moved again. */
	@Test
	void beginRemoval_stateMovedMeanwhile_false() {
		String unclaimed = attempt(ready(listing), now);
		PhotoCopy readBeforeTheClaim = find(unclaimed);
		PhotoCopy readBeforeItWentLive = claim(FIRST).orElseThrow();
		assertFalse(tx(() -> copies.beginRemoval(readBeforeTheClaim, now, null)), "claimed meanwhile");
		assertTrue(tx(() -> copies.putLive(unclaimed, FIRST, now)));

		assertFalse(tx(() -> copies.beginRemoval(readBeforeItWentLive, now, null)), "live meanwhile");

		assertEquals("LIVE", row(unclaimed).get("state"));
		PhotoCopy live = find(unclaimed);
		assertTrue(tx(() -> copies.beginRemoval(live, now, null)));
		assertFalse(tx(() -> copies.beginRemoval(live, now, null)), "being removed already");
	}

	@Test
	void recordFirstPass_thenClose_goneOnce() {
		String copy = abandoned();
		Instant second = now.plusSeconds(190);

		assertTrue(tx(() -> copies.recordFirstPass(copy, now.plusSeconds(1), second)));
		assertAll(
				() -> assertEquals(now.plusSeconds(1), instant(copy, "first_pass_at")),
				() -> assertEquals(second, instant(copy, "pass_due_at")),
				() -> assertFalse(tx(() -> copies.recordFirstPass(copy, now.plusSeconds(2), second)), "one first pass"));

		assertTrue(tx(() -> copies.closeAbandoned(copy, second)));
		assertAll(
				() -> assertEquals("GONE", row(copy).get("state")),
				() -> assertEquals(second, instant(copy, "gone_at")),
				() -> assertNull(row(copy).get("pass_due_at")),
				() -> assertFalse(tx(() -> copies.closeAbandoned(copy, second)), "once"),
				() -> assertEquals(List.of(), tx(() -> copies.findNotGone(listing))));
	}

	/** Spec 3.3: without the second pass a write whose answer was lost could still land. */
	@Test
	void closeAbandoned_withoutFirstPass_false() {
		String copy = abandoned();
		String wasLive = live(ready(listing));
		assertTrue(tx(() -> copies.beginRemoval(find(wasLive), now, null)));

		assertFalse(tx(() -> copies.closeAbandoned(copy, now)));
		assertFalse(tx(() -> copies.closeAbandoned(wasLive, now)), "a copy that was live is not the worker's");

		assertEquals("REMOVING", row(copy).get("state"));
		assertEquals("REMOVING", row(wasLive).get("state"));
	}

	@Test
	void postponePass_countsAndKeepsTheCode() {
		String copy = abandoned();

		tx(() -> {
			copies.postponePass(copy, now.plusSeconds(60), PhotoCopyErrorCode.PURGE_FAILED);
			copies.postponePass(copy, now.plusSeconds(120), PhotoCopyErrorCode.STILL_PUBLIC);
			return null;
		});

		assertAll(
				() -> assertEquals(2, find(copy).removalFailures()),
				() -> assertEquals("STILL_PUBLIC", row(copy).get("last_error_code")),
				() -> assertEquals(now.plusSeconds(120), instant(copy, "pass_due_at")));
	}

	/** EG-1: 15 copies are the 30 addresses of one purge. */
	@Test
	void findLiveRemovals_moreThan15_oldestFifteen() {
		List<String> removing = new ArrayList<>();
		for (int number = 0; number < 17; number++) {
			String copy = live(ready(listing));
			Instant at = now.plusSeconds(100 - number);
			assertTrue(tx(() -> copies.beginRemoval(find(copy), at, null)));
			removing.addFirst(copy);
		}
		live(ready(listing));

		assertEquals(removing.subList(0, 15), imageIds(tx(() -> copies.findLiveRemovals(listing, 15))));
		assertEquals(List.of(), tx(() -> copies.findLiveRemovals(insertListing("APPROVED"), 15)));
	}

	@Test
	void markGone_twice_secondZero() {
		String removed = live(ready(listing));
		assertTrue(tx(() -> copies.beginRemoval(find(removed), now, null)));
		String stillLive = live(ready(listing));
		String neverLive = abandoned();
		List<String> all = List.of(removed, stillLive, neverLive);

		assertEquals(1, tx(() -> copies.markGone(all, now.plusSeconds(3))));
		assertEquals(0, tx(() -> copies.markGone(all, now.plusSeconds(4))));

		assertAll(
				() -> assertEquals("GONE", row(removed).get("state")),
				() -> assertEquals(now.plusSeconds(3), instant(removed, "gone_at")),
				() -> assertEquals("LIVE", row(stillLive).get("state")),
				() -> assertEquals("REMOVING", row(neverLive).get("state")),
				() -> assertEquals(0, tx(() -> copies.markGone(List.of(), now))));
	}

	@Test
	void recordRemovalFailure_removingOnly_countsAndKeepsTheCode() {
		String removed = live(ready(listing));
		assertTrue(tx(() -> copies.beginRemoval(find(removed), now, null)));
		String stillLive = live(ready(listing));

		tx(() -> {
			copies.recordRemovalFailure(List.of(removed, stillLive), PhotoCopyErrorCode.PUBLIC_STORE_UNAVAILABLE);
			copies.recordRemovalFailure(List.of(), PhotoCopyErrorCode.UNEXPECTED);
			return null;
		});

		assertAll(
				() -> assertEquals(1, find(removed).removalFailures()),
				() -> assertEquals("PUBLIC_STORE_UNAVAILABLE", row(removed).get("last_error_code")),
				() -> assertEquals(0, find(stillLive).removalFailures()));
	}

	/** Plan, review focus 4: what the Sale typed reaches the public as it is, and nothing where nothing was typed. */
	@Test
	void goLive_captionNullOrMarkup_storedAsTyped() {
		String typed = "<b>\"ä\"</b> & co";
		String plain = ready(listing, SpaceLabel.KITCHEN, null, 1, true);
		String markup = ready(listing, SpaceLabel.BEDROOM, typed, 2, false);
		String first = live(plain);
		String second = live(markup);
		insertPublication(listing);

		assertEquals(2, tx(() -> copies.linkImages(listing, 1, List.of(first, second))));

		assertNull(jdbc.queryForObject("SELECT caption FROM listing_publication_photos WHERE image_id = ?", String.class,
				first));
		assertEquals(Arrays.asList(null, typed),
				tx(() -> copies.findPublicPhotos(listing)).stream().map(PublicPhotoRow::captionOrNull).toList());
	}

	/** Spec 5.5: the place, the cover and the caption are the revision's; the pixel sizes those of the two variants. */
	@Test
	void linkImages_placeCoverSizes_ofTheRevisionAndTheVariants() {
		ready(listing, SpaceLabel.OTHER, null, 1, false);
		String cover = ready(listing, SpaceLabel.LIVING_ROOM, "Phòng khách", 2, true);
		String copy = live(cover);
		insertPublication(listing);

		assertEquals(1, tx(() -> copies.linkImages(listing, 1, List.of(copy))));

		assertEquals(List.of(new PublicPhotoRow(copy, 2, true, SpaceLabel.LIVING_ROOM, "Phòng khách", DAY, 1_600, 1_200, 400,
				300)), tx(() -> copies.findPublicPhotos(listing)));
		assertEquals(Set.of(copy), tx(() -> copies.findImageIdsWithRow(listing)));

		tx(() -> {
			copies.deleteImageRows(List.of());
			copies.deleteImageRows(List.of(copy));
			return null;
		});
		assertEquals(Set.of(), tx(() -> copies.findImageIdsWithRow(listing)));
	}

	/** Spec 3.6, 5.5: each of the four conditions left out once; the photo beside them is linked. */
	@Test
	void linkImages_markedNotLiveOrNotNamed_notInserted() {
		String marked = ready(listing, SpaceLabel.BEDROOM, null, 1, false);
		String ofMarked = live(marked);
		assertTrue(tx(() -> photos.bar(marked, ids.generateId(), now)));
		String stillCopying = claimed(ready(listing, SpaceLabel.BEDROOM, null, 2, false));
		String notNamed = live(ready(listing, SpaceLabel.BEDROOM, null, 3, false));
		String removedFromTheRevision = ready(listing, SpaceLabel.BEDROOM, null, 4, false);
		String ofRemoved = live(removedFromTheRevision);
		assertTrue(tx(() -> photos.markRemoved(listing, 1, removedFromTheRevision, ids.generateId(), now, null)));
		String linked = live(ready(listing, SpaceLabel.BEDROOM, null, 5, false));
		insertPublication(listing);

		assertEquals(1, tx(() -> copies.linkImages(listing, 1, List.of(ofMarked, stillCopying, ofRemoved, linked))));

		assertEquals(Set.of(linked), tx(() -> copies.findImageIdsWithRow(listing)));
		assertFalse(tx(() -> copies.findImageIdsWithRow(listing)).contains(notNamed));
		assertEquals(0, tx(() -> copies.linkImages(listing, 1, List.of())));
	}

	/** Spec 5.5: the same copies stay public, with the place and the cover the new revision gives their photos. */
	@Test
	void putLiveAgain_liveCopies_linkedWithTheNewPlaceCoverCaption() {
		String kitchen = ready(listing, SpaceLabel.KITCHEN, "Bếp", 1, true);
		String bedroom = ready(listing, SpaceLabel.BEDROOM, null, 2, false);
		String ofKitchen = live(kitchen);
		String ofBedroom = live(bedroom);
		publish(ofKitchen, ofBedroom);
		insertNextRevision();
		addToNextRevision(bedroom, 1, true);
		addToNextRevision(kitchen, 2, false);

		putNextRevisionLive();

		assertEquals(List.of(
						new PublicPhotoRow(ofBedroom, 1, true, SpaceLabel.BEDROOM, null, DAY, 1_600, 1_200, 400, 300),
						new PublicPhotoRow(ofKitchen, 2, false, SpaceLabel.KITCHEN, "Bếp", DAY, 1_600, 1_200, 400, 300)),
				tx(() -> copies.findPublicPhotos(listing)));
	}

	/** Spec 5.5: the photo leaves the answer with the put live; its copy is the convergence's to remove. */
	@Test
	void putLiveAgain_photoLeftOut_noImageRowCopyStaysLive() {
		String leftOut = live(ready(listing, SpaceLabel.KITCHEN, null, 1, true));
		String kept = ready(listing, SpaceLabel.BEDROOM, null, 2, false);
		String ofKept = live(kept);
		publish(leftOut, ofKept);
		insertNextRevision();
		addToNextRevision(kept, 1, true);

		putNextRevisionLive();

		assertEquals(Set.of(ofKept), tx(() -> copies.findImageIdsWithRow(listing)));
		assertEquals("LIVE", row(leftOut).get("state"));
	}

	/** Spec 3.6: a mark set since the last put live takes the photo out of the public answer here. */
	@Test
	void putLiveAgain_markedPhoto_notLinked() {
		String marked = ready(listing, SpaceLabel.KITCHEN, null, 1, true);
		String unmarked = ready(listing, SpaceLabel.BEDROOM, null, 2, false);
		String ofUnmarked = live(unmarked);
		publish(live(marked), ofUnmarked);
		insertNextRevision();
		addToNextRevision(marked, 1, true);
		addToNextRevision(unmarked, 2, false);
		assertTrue(tx(() -> photos.bar(marked, ids.generateId(), now)));

		putNextRevisionLive();

		assertEquals(Set.of(ofUnmarked), tx(() -> copies.findImageIdsWithRow(listing)));
	}

	/**
	 * A copy being removed never keeps its image row in the code. This one does, because without the row its id would not be
	 * among those the delete answers, and the condition on the state would go untested.
	 */
	@Test
	void putLiveAgain_copyBeingRemoved_notLinked() {
		String leaving = ready(listing, SpaceLabel.KITCHEN, null, 1, true);
		String staying = ready(listing, SpaceLabel.BEDROOM, null, 2, false);
		String ofLeaving = live(leaving);
		String ofStaying = live(staying);
		publish(ofLeaving, ofStaying);
		assertTrue(tx(() -> copies.beginRemoval(find(ofLeaving), now, null)));
		assertEquals(Set.of(ofLeaving, ofStaying), tx(() -> copies.findImageIdsWithRow(listing)));
		insertNextRevision();
		addToNextRevision(leaving, 1, true);
		addToNextRevision(staying, 2, false);

		putNextRevisionLive();

		assertEquals(Set.of(ofStaying), tx(() -> copies.findImageIdsWithRow(listing)));
	}

	/** Spec 5.2: the one rule of the places holds for the rows linked again too. */
	@Test
	void putLiveAgain_unreceivedRecordInTheRevision_countsForNoPlace() {
		String photo = ready(listing, SpaceLabel.BEDROOM, null, 1, true);
		publish(live(photo));
		insertNextRevision();
		addToNextRevision(insert(photo(listing, SpaceLabel.OTHER, null, DAY), null, false), 1, false);
		addToNextRevision(photo, 2, true);

		putNextRevisionLive();

		assertEquals(List.of(1), tx(() -> copies.findPublicPhotos(listing)).stream().map(PublicPhotoRow::place).toList());
	}

	/** The other write that puts a revision live: a valid confirmation. */
	@Test
	void recordFreshnessWithPutLive_liveCopies_linked() {
		String photo = ready(listing, SpaceLabel.BEDROOM, null, 1, true);
		String copy = live(photo);
		publish(copy);
		insertNextRevision();
		addToNextRevision(photo, 3, false);
		LocalDate today = FreshnessPolicy.today(now);

		tx(() -> {
			Listing loaded = listings.findForPutLive(listing, 2).orElseThrow();
			long version = loaded.rowVersion();
			assertEquals(List.of(), tryPutLive(loaded, PutLiveMoment.VALID_CONFIRMATION));
			String sale = ids.generateId();
			listings.recordFreshnessWithPutLive(loaded, version, now, new FreshnessSummary(today, true),
					new FreshnessRecord(ids.generateId(), listing, version + 1, today, now, sale, FreshnessChannel.CALL,
							FreshnessOutcome.AVAILABLE, true, true, null),
					new ListingHistoryEntry(ids.generateId(), ListingHistoryAction.FRESHNESS_RECORDED, null, sale, now));
			return null;
		});

		assertEquals(Set.of(copy), tx(() -> copies.findImageIdsWithRow(listing)));
	}

	/** Spec 5.5: a resumption replaces no row, so it links nothing; the photo gets a new copy instead. */
	@Test
	void pauseThenResume_noRowReplaced_nothingLinked() {
		String copy = live(ready(listing, SpaceLabel.BEDROOM, null, 1, true));
		publish(copy);
		fillRevision(1);

		tx(() -> {
			Listing published = listings.findForPutLive(listing, null).orElseThrow();
			published.pause(PauseReasonGroup.CONTENT_EDIT, new StopNote("Đang sửa ảnh"), ids.generateId(),
					ids.generateId(), ids.generateId(), now);
			listings.update(published);
			return null;
		});
		assertEquals(Set.of(), tx(() -> copies.findImageIdsWithRow(listing)));
		tx(() -> {
			Listing paused = listings.findForPutLive(listing, null).orElseThrow();
			paused.resume(listings.findOpenStops(listing).pauseOrNull(), ids.generateId(), ids.generateId(), now);
			listings.update(paused);
			return null;
		});

		assertAll(
				() -> assertEquals(1, jdbc.queryForObject(
						"SELECT count(*) FROM listing_publications WHERE listing_id = ?", Integer.class, listing)),
				() -> assertEquals(Set.of(), tx(() -> copies.findImageIdsWithRow(listing))),
				() -> assertEquals("LIVE", row(copy).get("state")));
	}

	/** Spec 5.6: the public tables do not store the label, so the read takes it from the photo. */
	@Test
	void findPublicPhotos_labelReadThroughTheJoin() {
		String photo = ready(listing, SpaceLabel.BEDROOM, null, 1, false);
		String copy = live(photo);
		insertPublication(listing);
		assertEquals(1, tx(() -> copies.linkImages(listing, 1, List.of(copy))));

		jdbc.update("UPDATE listing_photos SET space_label = 'EXTERIOR' WHERE id = ?", photo);

		assertEquals(List.of(SpaceLabel.EXTERIOR),
				tx(() -> copies.findPublicPhotos(listing)).stream().map(PublicPhotoRow::label).toList());
		assertEquals(List.of(), tx(() -> copies.findPublicPhotos(insertListing("APPROVED"))));
	}

	/** S13 spec N-8: the photos of a live revision are shown only when its stored decision approved it. */
	@Test
	void findApprovedLiveRevisionNo_otherOutcomeOrNone_empty() {
		String undecided = insertListing(null);
		String returned = insertListing("NEEDS_CHANGES");
		String replaced = insertListing("APPROVED");
		jdbc.update("UPDATE listing_revisions SET status = 'REPLACED', replaced_at = ? WHERE listing_id = ?",
				Timestamp.from(now), replaced);

		assertAll(
				() -> assertEquals(Optional.of(1), tx(() -> copies.findApprovedLiveRevisionNo(listing))),
				() -> assertEquals(Optional.empty(), tx(() -> copies.findApprovedLiveRevisionNo(undecided))),
				() -> assertEquals(Optional.empty(), tx(() -> copies.findApprovedLiveRevisionNo(returned))),
				() -> assertEquals(Optional.empty(), tx(() -> copies.findApprovedLiveRevisionNo(replaced))));
	}

	/** Spec 5.3: the first question of the consumer; most listings end here. */
	@Test
	void hasPhotoWork_eachCase() {
		assertFalse(work(listing), "no photo, no copy");
		String photo = ready(listing);
		assertTrue(work(listing), "a photo in the live revision");
		assertTrue(tx(() -> photos.markRemoved(listing, 1, photo, ids.generateId(), now, null)));
		assertFalse(work(listing), "the photo was removed from it");

		String copy = attempt(photo, now);
		assertTrue(work(listing), "a copy that is not gone");
		jdbc.update("UPDATE listing_photo_copies SET state = 'GONE', removing_at = ?, gone_at = ? WHERE image_id = ?",
				Timestamp.from(now), Timestamp.from(now), copy);
		assertFalse(work(listing), "a copy that is gone");
	}

	/** Spec 5.10, refusal 2. */
	@Test
	void anyNotGone_eachState() {
		assertFalse(tx(() -> copies.anyNotGone()), "no copy on record");
		String copy = attempt(ready(listing), now);
		assertTrue(tx(() -> copies.anyNotGone()), "COPYING");
		assertEquals(copy, claim(FIRST).orElseThrow().imageId());
		assertTrue(tx(() -> copies.putLive(copy, FIRST, now)));
		assertTrue(tx(() -> copies.anyNotGone()), "LIVE");
		assertTrue(tx(() -> copies.beginRemoval(find(copy), now, null)));
		assertTrue(tx(() -> copies.anyNotGone()), "REMOVING");
		assertEquals(1, tx(() -> copies.markGone(List.of(copy), now)));
		assertFalse(tx(() -> copies.anyNotGone()), "GONE");
	}

	@Test
	void recordFailure_thenRead_ofItsListingOnly() {
		String photo = ready(listing);
		String other = insertListing("APPROVED");

		tx(() -> {
			copies.recordFailure(photo, listing, PhotoCopyErrorCode.SOURCE_DIFFERS, 1, now);
			copies.recordFailure(photo, listing, PhotoCopyErrorCode.LEASE_ENDED, 6, now.plusSeconds(1));
			return null;
		});

		assertEquals(Set.of(photo), tx(() -> copies.findFailedPhotoIds(listing)));
		assertEquals(Set.of(), tx(() -> copies.findFailedPhotoIds(other)));
		assertEquals(Map.of("code", "LEASE_ENDED", "attempts", 6, "failed_at", Timestamp.from(now.plusSeconds(1))),
				jdbc.queryForMap("SELECT code, attempts, failed_at FROM listing_photo_copy_failures WHERE photo_id = ?", photo));
	}

	/** An attempt nobody claimed has no lease that could end. */
	@Test
	void findLapsed_leaseEndedOnly_oldestFirst() {
		attempt(ready(listing), now.plusSeconds(3_600));
		String second = claimedUntil(ready(listing), now.minusSeconds(1));
		String first = claimedUntil(ready(listing), now.minusSeconds(9));
		claimedUntil(ready(listing), now.plus(ONE_MICRO));
		String atItsEnd = claimedUntil(ready(listing), now);

		assertEquals(List.of(first, second, atItsEnd), imageIds(tx(() -> copies.findLapsed(now, 10))));
		assertEquals(List.of(first), imageIds(tx(() -> copies.findLapsed(now, 1))));
	}

	@Test
	void findByImageIds_unknownLeftOut_everyStateRead() {
		String copying = attempt(ready(listing), now);
		String gone = live(ready(listing));
		assertTrue(tx(() -> copies.beginRemoval(find(gone), now, null)));
		assertEquals(1, tx(() -> copies.markGone(List.of(gone), now)));

		assertEquals(Set.of(copying, gone), Set.copyOf(imageIds(tx(() ->
				copies.findByImageIds(List.of(copying, gone, imageId()))))));
		assertEquals(List.of(), tx(() -> copies.findByImageIds(List.of())));
		assertEquals(List.of(copying), imageIds(tx(() -> copies.findNotGone(listing))));
	}

	@Test
	void findListingsWithActiveCopies_pagesInOrder_copyingOrLiveOnce() {
		String live = insertListing("APPROVED");
		live(ready(live));
		attempt(ready(live), now.plusSeconds(60));
		String copying = insertListing("APPROVED");
		attempt(ready(copying), now.plusSeconds(60));
		String abandoned = insertListing("APPROVED");
		String copy = attempt(ready(abandoned), now.plusSeconds(60));
		assertTrue(tx(() -> copies.beginRemoval(find(copy), now, null)));
		List<String> active = Stream.of(live, copying).sorted().toList();

		assertAll(
				() -> assertEquals(active, tx(() -> copies.findListingsWithActiveCopies(null, 10))),
				() -> assertEquals(active.subList(0, 1), tx(() -> copies.findListingsWithActiveCopies(null, 1))),
				() -> assertEquals(active.subList(1, 2), tx(() -> copies.findListingsWithActiveCopies(active.get(0), 10))),
				() -> assertEquals(List.of(), tx(() -> copies.findListingsWithActiveCopies(active.get(1), 10))));
	}

	/** Spec 5.6: the two photo labels of a fingerprint come back, and a stale read of either writes nothing. */
	@Test
	void saveFingerprint_photoFlags_roundTripAndGuard() {
		insertPublication(listing);
		PublicFingerprint interior = new PublicFingerprint(true, 3, DAY, true, false);
		PublicFingerprint exterior = new PublicFingerprint(true, 3, DAY, false, true);

		boolean inserted = saveFingerprint(null, interior);
		PublicFingerprint firstBack = storedFingerprint();
		boolean updated = saveFingerprint(interior, exterior);
		PublicFingerprint secondBack = storedFingerprint();

		assertAll(
				() -> assertTrue(inserted),
				() -> assertEquals(interior, firstBack),
				() -> assertTrue(updated),
				() -> assertEquals(exterior, secondBack),
				() -> assertFalse(saveFingerprint(new PublicFingerprint(true, 3, DAY, true, true), interior), "the interior read"),
				() -> assertFalse(saveFingerprint(new PublicFingerprint(true, 3, DAY, false, false), interior),
						"the exterior read"),
				() -> assertEquals(exterior, storedFingerprint(), "neither stale read wrote"));
	}

	private boolean saveFingerprint(PublicFingerprint readOrNull, PublicFingerprint next) {
		return tx(() -> listings.saveFingerprint(listing, readOrNull, next, now));
	}

	private PublicFingerprint storedFingerprint() {
		return tx(() -> listings.findPublicationCandidates(List.of(listing))).getFirst().storedOrNull();
	}

	/** Every row stays in the table after its copy is gone, so each frequent read has its index. */
	@Test
	void queries_emptyTables_useTheirIndexes() {
		String at = "TIMESTAMPTZ '2026-12-31T00:00:00Z'";
		String ofListing = "'01CPYLISTING00000000000001'";
		String claim = plan(List.of("listing_photo_copies"), ListingPhotoCopySql.CLAIM, List.of("now", "token", "until"),
				List.of(at, "'" + FIRST + "'", at));
		String passes = plan(List.of("listing_photo_copies"), ListingPhotoCopySql.DUE_PASSES, List.of("now", "limit"),
				List.of(at, "20"));
		String notGone = plan(List.of("listing_photo_copies"), ListingPhotoCopySql.NOT_GONE, List.of("listingId"),
				List.of(ofListing));
		String liveRemovals = plan(List.of("listing_photo_copies"), ListingPhotoCopySql.LIVE_REMOVALS,
				List.of("listingId", "limit"), List.of(ofListing, "15"));
		String work = plan(List.of("listing_photo_copies", "listing_revisions", "listing_revision_photos"),
				ListingPhotoCopySql.PHOTO_WORK, List.of("listingId"), List.of(ofListing));
		String images = plan(List.of("listing_publication_photos", "listing_photo_copies", "listing_photos"),
				ListingPhotoCopySql.PUBLIC_PHOTOS, List.of("listingId"), List.of(ofListing));
		String failed = plan(List.of("listing_photo_copy_failures", "listing_photos"), ListingPhotoCopySql.FAILED_PHOTOS,
				List.of("listingId"), List.of(ofListing));

		assertAll(
				() -> assertTrue(EmptyTablePlan.searches(claim, "idx_listing_photo_copies_due", "due_at"), claim),
				() -> assertFalse(claim.contains("Sort"), claim),
				() -> assertTrue(EmptyTablePlan.searches(passes, "idx_listing_photo_copies_pass", "pass_due_at"), passes),
				() -> assertFalse(passes.contains("Sort"), passes),
				() -> assertTrue(EmptyTablePlan.searches(notGone, "idx_listing_photo_copies_listing", "listing_id"), notGone),
				() -> assertTrue(EmptyTablePlan.searches(liveRemovals, "idx_listing_photo_copies_listing", "listing_id"),
						liveRemovals),
				() -> assertTrue(EmptyTablePlan.searches(work, "idx_listing_photo_copies_listing", "listing_id"), work),
				() -> assertTrue(EmptyTablePlan.searches(images, "listing_publication_photos_pkey", "listing_id"), images),
				() -> assertTrue(EmptyTablePlan.searches(images, "listing_photo_copies_pkey", "image_id"), images),
				() -> assertTrue(EmptyTablePlan.searches(failed, "idx_listing_photos_listing", "listing_id"), failed),
				() -> assertFalse(failed.contains("Seq Scan"), failed));
	}

	private String plan(List<String> tables, String namedSql, List<String> names, List<String> arguments) {
		String sql = namedSql;
		for (int index = 0; index < names.size(); index++) {
			sql = sql.replaceAll(":" + names.get(index) + "\\b", "\\$" + (index + 1));
		}
		return EmptyTablePlan.of(jdbc.getDataSource(), tables, sql, arguments);
	}

	private boolean work(String listingId) {
		return tx(() -> copies.hasPhotoWork(listingId));
	}

	private Optional<PhotoCopy> claim(String token) {
		return tx(() -> copies.claimDue(token, now, now.plus(LEASE)));
	}

	/** An attempt of the photo, recorded and not claimed. */
	private String attempt(String photo, Instant dueAt) {
		String imageId = imageId();
		String listingId = jdbc.queryForObject("SELECT listing_id FROM listing_photos WHERE id = ?", String.class, photo);
		tx(() -> {
			copies.insertAttempt(imageId, photo, listingId, 1, dueAt, now);
			return null;
		});
		return imageId;
	}

	private String claimed(String photo) {
		return claimedUntil(photo, now.plus(LEASE));
	}

	/** An attempt of the photo that this test claimed: long due, so the claim takes it before any other. */
	private String claimedUntil(String photo, Instant until) {
		String copy = attempt(photo, now.minusSeconds(86_400));
		assertEquals(copy, tx(() -> copies.claimDue(FIRST, now, until)).orElseThrow().imageId());
		return copy;
	}

	private String live(String photo) {
		String copy = claimed(photo);
		assertTrue(tx(() -> copies.putLive(copy, FIRST, now)));
		return copy;
	}

	/** An attempt being removed that never went live. */
	private String abandoned() {
		String copy = claimed(ready(listing));
		assertTrue(tx(() -> copies.beginRemoval(find(copy), now, null)));
		return copy;
	}

	private PhotoCopy find(String imageId) {
		return tx(() -> copies.findByImageIds(List.of(imageId))).getFirst();
	}

	private static List<String> imageIds(List<PhotoCopy> found) {
		return found.stream().map(PhotoCopy::imageId).toList();
	}

	private Map<String, Object> row(String imageId) {
		return jdbc.queryForMap("SELECT * FROM listing_photo_copies WHERE image_id = ?", imageId);
	}

	private Instant instant(String imageId, String column) {
		return ((Timestamp) row(imageId).get(column)).toInstant();
	}

	private String ready(String listingId) {
		return ready(listingId, SpaceLabel.BEDROOM, null, null, false);
	}

	private String ready(String listingId, SpaceLabel label, String captionOrNull, Integer positionOrNull, boolean cover) {
		return finish(insert(received(photo(listingId, label, captionOrNull, DAY)), positionOrNull, cover));
	}

	private String readyAt(String listingId, Integer positionOrNull, Instant addedAt) {
		return finish(insertAt(received(photo(listingId, SpaceLabel.OTHER, null, DAY)), positionOrNull, false, addedAt));
	}

	private String finish(String photo) {
		assertTrue(tx(() -> photos.finishReady(photo, now, List.of(variant(VariantKind.FULL, 4_000, 3_000),
				variant(VariantKind.PREVIEW, 1_600, 1_200), variant(VariantKind.THUMBNAIL, 400, 300)))));
		return photo;
	}

	private ListingPhotoVariant variant(VariantKind kind, int width, int height) {
		return new ListingPhotoVariant(kind, 1, sha(), width, width, height, "dev-8.17.2", now);
	}

	private String insert(ListingPhoto photo, Integer positionOrNull, boolean cover) {
		return insertAt(photo, positionOrNull, cover, now);
	}

	private String insertAt(ListingPhoto photo, Integer positionOrNull, boolean cover, Instant addedAt) {
		tx(() -> {
			photos.insert(photo, new RevisionPhotoEntry(photo.listingId(), 1, photo.id(), addedAt, null, null, positionOrNull,
					cover));
			return null;
		});
		return photo.id();
	}

	/** A photo whose file never came. */
	private ListingPhoto photo(String listingId, SpaceLabel label, String captionOrNull, LocalDate capturedOn) {
		String uploader = ids.generateId();
		return ListingPhoto.create(ids.generateId(), listingId, uploader, ids.generateId(), uploader, capturedOn, label,
				captionOrNull, true, true, true, 5L, sha(), now);
	}

	private ListingPhoto received(ListingPhoto photo) {
		String token = ids.generateId();
		photo.claim(token, now);
		photo.receive(token, now, PhotoObjectKeys.source(photo.id(), token));
		return photo;
	}

	/** A published listing whose revision 1 is live, decided with the outcome when there is one. */
	private String insertListing(String outcomeOrNull) {
		String id = ids.generateId();
		String revision = ids.generateId();
		created.add(id);
		Timestamp at = Timestamp.from(now);
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'PUBLISHED', ?, ?, ?)",
				id, ListingCode.draw(RANDOM).value(), ids.generateId(), ids.generateId(), ids.generateId(), at, at);
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at,"
				+ " went_live_at) VALUES (?, ?, 1, 'LIVE', ?, ?, ?, ?)", revision, id, ids.generateId(), at, at, at);
		if (outcomeOrNull != null) {
			boolean approved = outcomeOrNull.equals("APPROVED");
			jdbc.update("INSERT INTO listing_revision_reviews (revision_id, listing_id, outcome, checklist_version,"
							+ " change_reasons, note, decided_by, decided_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", revision, id,
					outcomeOrNull, approved ? 1 : null, approved ? null : "OTHER", approved ? null : "Ghi chú",
					ids.generateId(), at);
		}
		return id;
	}

	private void insertPublication(String listingId) {
		jdbc.update("INSERT INTO listing_publications (listing_id, code, transaction_type, property_type, bedrooms,"
				+ " bathrooms, area_sqm, monthly_rent, deposit_basis, deposit_months, minimum_term_months,"
				+ " payment_period_months, title, description, feature_air_conditioner, feature_water_heater, feature_fridge,"
				+ " feature_balcony, feature_elevator, feature_motorbike_parking, feature_car_parking, feature_internet,"
				+ " feature_no_shared_landlord, went_live_at, unit_id, agreement_id, terms_digest, row_version)"
				+ " SELECT id, code, 'LONG_TERM_RENT', 'HOUSE', 1, 1, 20.0, 8000000, 'MONTHS', 2, 6, 1,"
				+ " 'Phòng trọ mới, sạch sẽ gần chợ Hàn', 'Phòng rộng.', false, false, false, false, false, false, false,"
				+ " false, false, ?, unit_id, agreement_id, ?, 0 FROM listings WHERE id = ?", Timestamp.from(now),
				"0".repeat(64), listingId);
	}

	/** The listing's row of revision 1, showing these copies. */
	private void publish(String... imageIds) {
		insertPublication(listing);
		assertEquals(imageIds.length, tx(() -> copies.linkImages(listing, 1, List.of(imageIds))));
	}

	/** Revision 2, approved and ready to replace the live revision 1; it holds no photo yet. */
	private void insertNextRevision() {
		Timestamp at = Timestamp.from(now);
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at)"
				+ " VALUES (?, ?, 2, 'APPROVED', ?, ?, ?)", ids.generateId(), listing, ids.generateId(), at, at);
		fillRevision(1);
		fillRevision(2);
	}

	/** What a revision needs to go live or to be published again. */
	private void fillRevision(int revisionNo) {
		Timestamp at = Timestamp.from(now);
		assertEquals(1, jdbc.update("UPDATE listing_revisions SET title = 'Phòng trọ mới gần chợ Hải Châu', description = ?,"
				+ " terms_source = 'IN_EFFECT', terms_captured_at = ?, terms_monthly_rent = 8000000,"
				+ " terms_deposit_basis = 'MONTHS', terms_deposit_months = 2, terms_minimum_term_months = 6,"
				+ " terms_payment_period_months = 1, unit_asset_type = 'APARTMENT', unit_bedrooms = 2, unit_bathrooms = 1,"
				+ " unit_area_sqm = 32.5, submitted_at = ?, submitted_by = ?, fee_names_checked = TRUE"
				+ " WHERE listing_id = ? AND revision_no = ?", "Mô tả ".repeat(30), at, at, ids.generateId(), listing,
				revisionNo));
	}

	private void addToNextRevision(String photo, int position, boolean cover) {
		jdbc.update("INSERT INTO listing_revision_photos (listing_id, revision_no, photo_id, added_at, position, is_cover)"
				+ " VALUES (?, 2, ?, ?, ?, ?)", listing, photo, Timestamp.from(now), position, cover);
	}

	private void putNextRevisionLive() {
		tx(() -> {
			Listing loaded = listings.findForPutLive(listing, 2).orElseThrow();
			assertEquals(List.of(), tryPutLive(loaded, PutLiveMoment.APPROVAL));
			listings.update(loaded);
			return null;
		});
		assertEquals(1, jdbc.queryForObject("SELECT row_version FROM listing_publications WHERE listing_id = ?",
				Integer.class, listing), "the publication row was replaced once");
	}

	/** The try with every display condition holding for revision 2. */
	private List<DisplayReason> tryPutLive(Listing loaded, PutLiveMoment moment) {
		DisplayConditions holding = new DisplayConditions(ListingState.PUBLISHED, false, true, List.of(),
				loaded.revision(2).orElseThrow().termsOrNull(), UnitAvailability.AVAILABLE, false,
				new FreshnessSummary(FreshnessPolicy.today(now), true));
		return loaded.tryPutLive(2, holding, moment, null, now, ids.generateId(), ids.generateId());
	}

	/** The copies first: a photo does not go while its copy is on record. */
	private void deleteCopies() {
		jdbc.update("DELETE FROM listing_publication_photos");
		jdbc.update("DELETE FROM listing_photo_copies");
	}

	private static String imageId() {
		return hex(16);
	}

	private static String sha() {
		return hex(32);
	}

	private static String hex(int length) {
		byte[] bytes = new byte[length];
		RANDOM.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes);
	}

	/** Without a wait of its own a claim answers at once; one that waited for the first would never come back here. */
	private static <T> T await(Future<T> work) {
		try {
			return work.get(20, TimeUnit.SECONDS);
		} catch (Exception e) {
			throw new AssertionError("the second claim did not answer", e);
		}
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}
}
