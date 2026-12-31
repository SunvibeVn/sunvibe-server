package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.application.query.ListingPublicView;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.store.PublicMediaObjectStore;
import vn.sunvibe.shared.outbox.ListingPhotoRemovalEvent;

/**
 * The public copies of listing photos over the real commands, a local public store and its addresses (listing-publish
 * BR-5, BR-13, US-5 AC-5; E06-S14 spec 3.1 to 3.6, 5.3 to 5.7, 5.11; S14-AC-1 to AC-8, AC-13, AC-17, AC-19, AC-24): a
 * photo has a public copy exactly while the public may see it, the page leaves it out at the first read after it may not,
 * and its addresses answer 404 once the event of that change is handled. Needs Docker.
 */
class ListingPhotoCopyApiPostgresTest extends ListingPhotoCopyApiTestBase {

	private static final List<Integer> ANSWERING = List.of(200, 200);
	private static final List<Integer> GONE_404 = List.of(404, 404);

	@Override
	String phonePrefix() {
		return "0381";
	}

	// ==================== which photos have a copy, and what it is ====================

	@Test
	void copies_onlyFromTheLiveRevision_draftPhotoHasNone() throws Exception {
		PhotoListing listing = liveWithPhotos("BEDROOM");
		copied(listing.listingId());
		String ofTheDraft = readyPhoto(listing.listingId());
		assertEquals(1, jdbc.update("update listing_revision_photos set revision_no = 2 where photo_id = ?", ofTheDraft));

		settle(listing.listingId());

		assertEquals(List.of("LIVE"), copyStates(listing.photo(0)));
		assertEquals(List.of(), copyStates(ofTheDraft));
		assertEquals(List.of(liveImage(listing.photo(0)) + " cover"), shownImages(listing.listingId()));
	}

	/** S14-AC-2: the bytes behind each public address are those of the private variant, under their two headers. */
	@Test
	void copies_publicAddresses_bytesOfThePrivateVariants() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM", "EXTERIOR");

		for (String photoId : listing.photoIds()) {
			String imageId = liveImage(photoId);
			for (Map.Entry<Integer, VariantKind> file : Map.of(PREVIEW, VariantKind.PREVIEW, THUMBNAIL,
					VariantKind.THUMBNAIL).entrySet()) {
				HttpResponse<byte[]> answer = get(address(imageId, file.getKey()));
				assertEquals(200, answer.statusCode());
				assertArrayEquals(variantBytes(photoId, file.getValue()), answer.body(), "the width " + file.getKey());
				assertEquals(List.of(PublicMediaObjectStore.CONTENT_TYPE), answer.headers().allValues("Content-Type"));
				assertEquals(List.of(PublicMediaObjectStore.CACHE_CONTROL), answer.headers().allValues("Cache-Control"));
			}
		}
	}

	/** Spec 3.1: a photo of the outside asks the exterior item, any other the interior one; cover and day follow. */
	@Test
	void readModel_eachPermission_onlyItsLabels() throws Exception {
		PhotoListing listing = draftWithPhotos("BEDROOM", "EXTERIOR");
		LocalDate insideOn = today().minusDays(3);
		LocalDate outsideOn = today().minusDays(5);
		setCapturedOn(listing.photo(0), insideOn);
		setCapturedOn(listing.photo(1), outsideOn);
		approvedWaiting(listing);
		putLive(listing.listingId(), 1);
		settle(listing.listingId());
		String inside = liveImage(listing.photo(0));
		String outside = liveImage(listing.photo(1));

		Map<String, String> shown = new LinkedHashMap<>();
		shown.put("both", photosAndDay(listing));
		setPhotoConsent(listing.chain(), true, false);
		shown.put("interior", photosAndDay(listing));
		setPhotoConsent(listing.chain(), false, false);
		shown.put("none", photosAndDay(listing));
		setPhotoConsent(listing.chain(), true, true);
		withdraw(listing.chain(), "INTERIOR");
		shown.put("exterior", photosAndDay(listing));

		assertEquals(Map.of("both", List.of(inside + " cover", outside) + " " + outsideOn,
				"interior", List.of(inside + " cover") + " " + insideOn,
				"none", "[] null",
				"exterior", List.of(outside + " cover") + " " + outsideOn), shown);
	}

	// ==================== a photo that may no longer be shown ====================

	/** BR-13: the page follows the agreement at each read; no consumer has run, so the copy itself is still there. */
	@Test
	void withdrawal_firstReadAfterCommit_photoGoneListingStays() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM");

		withdraw(listing.chain(), "INTERIOR");

		ListingPublicView shown = readModel(codeOf(listing.listingId()));
		assertEquals(List.of(), shown.photos());
		assertNull(shown.photosTakenOnOrNull());
		assertEquals(200, publicRead(listing.listingId()).status());
		assertEquals(List.of("LIVE"), copyStates(listing.photo(0)));
	}

	/** SV-355, first case. */
	@Test
	void withdrawal_bothItems_copiesGone404() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM", "EXTERIOR");
		List<String> images = List.of(liveImage(listing.photo(0)), liveImage(listing.photo(1)));

		withdraw(listing.chain(), "BOTH");
		settle(listing.listingId());

		assertEquals(List.of("GONE", "GONE"), statesOf(images));
		assertEquals(List.of(GONE_404, GONE_404), answersOf(images));
		assertEquals(200, publicRead(listing.listingId()).status());
	}

	/** SV-355, second case: what the owner still permits keeps its copy and its addresses. */
	@Test
	void withdrawal_narrowedToOne_onlyItsCopiesGone() throws Exception {
		PhotoListing listing = publicPhotos("EXTERIOR", "BEDROOM");
		List<String> images = List.of(liveImage(listing.photo(0)), liveImage(listing.photo(1)));

		withdraw(listing.chain(), "EXTERIOR");
		settle(listing.listingId());

		assertEquals(List.of("GONE", "LIVE"), statesOf(images));
		assertEquals(List.of(GONE_404, ANSWERING), answersOf(images));
		assertEquals(List.of(images.get(1) + " cover"), shownImages(listing.listingId()));
	}

	/** SV-565: E05 announces a withdrawal that repeats an earlier one; nothing shown changed, so nothing moves. */
	@Test
	void secondEqualWithdrawal_overHttp_noRowMoves() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM", "EXTERIOR");
		withdraw(listing.chain(), "INTERIOR");
		settle(listing.listingId());
		List<Map<String, Object>> before = copyRows(listing.listingId());
		int removals = removalEvents(listing.listingId());
		assertNotEquals(0, removals);
		assertEquals(List.of("LIVE"), copyStates(listing.photo(1)));

		withdraw(listing.chain(), "INTERIOR");
		settle(listing.listingId());

		assertEquals(before, copyRows(listing.listingId()));
		assertEquals(removals, removalEvents(listing.listingId()));
	}

	/** Spec 3.3: whatever hides the photo, its record ends GONE and both addresses answer 404. */
	@Test
	void hidden_eachReason_bothAddressesAnswer404() throws Exception {
		Map<String, Hiding> reasons = new LinkedHashMap<>();
		reasons.put("withdrawal", listing -> withdraw(listing.chain(), "INTERIOR"));
		reasons.put("pause", listing -> pause(listing.listingId()));
		reasons.put("takedown", listing -> takeDown(listing.listingId()));
		reasons.put("archive", listing -> archive(listing.listingId()));
		reasons.put("agreement ended", listing -> assertEquals(204, terminate(manager, listing.chain().agreementId(),
				sunvibeTerminated("A dispute with the owner.")).status()));
		reasons.put("confirmation too old", listing -> confirmedDaysAgo(listing.listingId(), 15));
		reasons.put("new revision without it", listing -> {
			copied(listing.listingId());
			assertEquals(204, removePhoto(sale, listing.listingId(), "2", listing.photo(0)).status());
			replacedByDraft(listing.listingId());
		});

		Map<String, String> found = new LinkedHashMap<>();
		Map<String, String> expected = new LinkedHashMap<>();
		for (Map.Entry<String, Hiding> reason : reasons.entrySet()) {
			PhotoListing listing = publicPhotos("BEDROOM");
			String imageId = liveImage(listing.photo(0));
			assertEquals(ANSWERING, statuses(imageId), reason.getKey());
			reason.getValue().hide(listing);
			settle(listing.listingId());
			found.put(reason.getKey(), copyStates(listing.photo(0)) + " " + statuses(imageId));
			expected.put(reason.getKey(), "[GONE] " + GONE_404);
		}

		assertEquals(expected, found);
	}

	// ==================== a photo that may be shown again, or in another revision ====================

	/** Spec 3.2: the photo comes back under a new name, from the revision that was approved then; nobody reviews it again. */
	@Test
	void permissionBack_sameRevision_anotherImageIdNoReview() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM");
		String first = liveImage(listing.photo(0));
		withdraw(listing.chain(), "INTERIOR");
		settle(listing.listingId());

		permitPhotosAgain(listing.chain());
		settle(listing.listingId());

		assertEquals(List.of("GONE", "LIVE"), copyStates(listing.photo(0)));
		String second = liveImage(listing.photo(0));
		assertNotEquals(first, second);
		assertEquals(List.of(GONE_404, ANSWERING), answersOf(List.of(first, second)));
		assertEquals(List.of(second + " cover"), shownImages(listing.listingId()));
		assertEquals("LIVE", revisionStatus(listing.listingId(), 1));
		assertEquals(1, count("select count(*) from listing_revision_reviews where listing_id = ?", listing.listingId()));
	}

	/** S14-AC-13: the page has the photos in the new order at the first read after the put live, no event handled yet. */
	@Test
	void newRevision_photosItKeeps_sameCopiesNewOrder() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM", "KITCHEN");
		String bedroom = liveImage(listing.photo(0));
		String kitchen = liveImage(listing.photo(1));
		copied(listing.listingId());
		assertEquals(204, arrangePhotos(sale, listing.listingId(), "2",
				arrangementBody(listing.photoIds().reversed(), listing.photo(1))).status());

		replacedByDraft(listing.listingId());

		List<String> newOrder = List.of(kitchen + " cover", bedroom);
		assertEquals(newOrder, shownImages(listing.listingId()));
		settle(listing.listingId());
		assertEquals(newOrder, shownImages(listing.listingId()));
		assertEquals(List.of(List.of("LIVE"), List.of("LIVE")),
				List.of(copyStates(listing.photo(0)), copyStates(listing.photo(1))));
	}

	// ==================== a photo marked "not used again" ====================

	/** Spec 3.6, S14-AC-24: the approval came before the mark; the photo stays out, and the next one is the cover. */
	@Test
	void marked_waitingApprovedRevision_goesLiveWithoutIt() throws Exception {
		PhotoListing listing = draftWithPhotos("BEDROOM", "KITCHEN");
		approvedWaiting(listing);
		bar(listing.photo(0), reviewer.userId());

		putLive(listing.listingId(), 1);
		settle(listing.listingId());

		assertEquals(List.of(), copyStates(listing.photo(0)));
		assertEquals(List.of(liveImage(listing.photo(1)) + " cover"), shownImages(listing.listingId()));
	}

	/**
	 * S14-AC-24: a photo marked while the listing or the photo is hidden does not come back with it. After the pause no
	 * event is handled until the listing is shown again: its copy is still there then, without a place on the page.
	 */
	@Test
	void marked_whileHidden_doesNotComeBack() throws Exception {
		PhotoListing paused = publicPhotos("BEDROOM", "KITCHEN");
		pause(paused.listingId());
		bar(paused.photo(0), reviewer.userId());
		resume(paused.listingId());
		assertEquals(List.of("LIVE"), copyStates(paused.photo(0)));
		assertEquals(List.of(), shownImages(paused.listingId()));
		settle(paused.listingId());

		PhotoListing takenDown = publicPhotos("BEDROOM", "KITCHEN");
		takeDown(takenDown.listingId());
		settle(takenDown.listingId());
		bar(takenDown.photo(0), reviewer.userId());
		reinstate(takenDown.listingId());
		settle(takenDown.listingId());

		PhotoListing withdrawn = publicPhotos("BEDROOM", "KITCHEN");
		withdraw(withdrawn.chain(), "INTERIOR");
		settle(withdrawn.listingId());
		bar(withdrawn.photo(0), reviewer.userId());
		permitPhotosAgain(withdrawn.chain());
		settle(withdrawn.listingId());

		for (PhotoListing listing : List.of(paused, takenDown, withdrawn)) {
			assertEquals(List.of("GONE"), copyStates(listing.photo(0)));
			assertEquals(List.of(liveImage(listing.photo(1)) + " cover"), shownImages(listing.listingId()));
		}
	}

	/** Spec 3.6: the mark by the Sale in Draft 2 takes nothing away that is public; the urgent unpublish does. */
	@Test
	void marked_whileLive_staysUntilTakedown() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM", "KITCHEN");
		List<String> images = List.of(liveImage(listing.photo(0)), liveImage(listing.photo(1)));
		List<String> shown = List.of(images.get(0) + " cover", images.get(1));
		copied(listing.listingId());
		removedAsRuleBreaking(listing.listingId(), listing.photo(0));

		settle(listing.listingId());

		assertEquals(shown, shownImages(listing.listingId()));
		assertEquals(List.of(ANSWERING, ANSWERING), answersOf(images));

		takeDown(listing.listingId());
		settle(listing.listingId());
		reinstate(listing.listingId());
		settle(listing.listingId());

		assertEquals(List.of("GONE"), copyStates(listing.photo(0)));
		assertEquals(List.of(liveImage(listing.photo(1)) + " cover"), shownImages(listing.listingId()));
		assertEquals(List.of(GONE_404, GONE_404), answersOf(images));
	}

	// ==================== the public answers, and the sweep ====================

	/** S14-AC-19: the read model knows the photos, and no public answer has them yet. */
	@Test
	void publicAnswers_withLivePhotos_asWithoutThem() throws Exception {
		PhotoListing listing = liveWithPhotos("BEDROOM", "EXTERIOR");
		List<String> without = publicAnswers(listing.listingId());

		settle(listing.listingId());

		assertEquals(2, shownImages(listing.listingId()).size());
		assertEquals(without, publicAnswers(listing.listingId()));
	}

	/**
	 * S14-AC-17: an object nobody recorded, one under a name of the listing's own form and one under any other. The local
	 * store serves only its own form, so the folder is asked as well.
	 */
	@Test
	void sweep_foreignObject_goneAndAnswers404() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM");
		String unknownImage = "0".repeat(32);
		Path ownForm = publicFolder().resolve(unknownImage).resolve("1600.jpg");
		Path otherForm = publicFolder().resolve("left").resolve("by-hand.txt");
		for (Path file : List.of(ownForm, otherForm)) {
			Files.createDirectories(file.getParent());
			Files.write(file, PHOTO);
		}
		assertEquals(200, get(address(unknownImage, PREVIEW)).statusCode());

		photoSweep.sweep();

		assertFalse(Files.exists(otherForm), "the object under another name is still there");
		assertFalse(Files.exists(ownForm), "the object nobody recorded is still there");
		assertEquals(404, get(address(unknownImage, PREVIEW)).statusCode());
		assertEquals(404, get(environment.getRequiredProperty("app.listing.public-media.base-url") + "/left/by-hand.txt")
				.statusCode());
		assertEquals(ANSWERING, statuses(liveImage(listing.photo(0))));
	}

	// ==================== helpers ====================

	/** A command, or a fact that changes, after which the photo may not be shown. */
	@FunctionalInterface
	private interface Hiding {

		void hide(PhotoListing listing) throws Exception;
	}

	private String photosAndDay(PhotoListing listing) {
		return shownImages(listing.listingId()) + " " + readModel(codeOf(listing.listingId())).photosTakenOnOrNull();
	}

	private List<String> statesOf(List<String> images) {
		return images.stream().map(imageId -> jdbc.queryForObject(
				"select state from listing_photo_copies where image_id = ?", String.class, imageId)).toList();
	}

	private List<List<Integer>> answersOf(List<String> images) throws Exception {
		List<List<Integer>> answers = new ArrayList<>();
		for (String imageId : images) {
			answers.add(statuses(imageId));
		}
		return answers;
	}

	private int removalEvents(String listingId) {
		return count("select count(*) from outbox_events where event_type = ? and aggregate_id = ?",
				ListingPhotoRemovalEvent.TYPE, listingId);
	}

	/** The whole bodies of the detail, the list and the sitemap feed, as an anonymous caller gets them. */
	private List<String> publicAnswers(String listingId) throws Exception {
		List<String> bodies = new ArrayList<>();
		for (String path : List.of("/" + codeOf(listingId), "", "/sitemap-entries")) {
			Result answer = assertOk(api.get(null, "/api/v1/public/listings" + path));
			bodies.add(answer.response().body());
		}
		return bodies;
	}

	/** The listing's latest valid confirmation dated that many days back, from the JVM's clock (testing.md). */
	private void confirmedDaysAgo(String listingId, long days) {
		Date day = Date.valueOf(today().minusDays(days));
		assertEquals(1, jdbc.update("update listing_freshness_records set contact_date = ? where listing_id = ?", day,
				listingId));
		assertEquals(1, jdbc.update("update listings set freshness_confirmed_on = ? where id = ?", day, listingId));
	}
}
