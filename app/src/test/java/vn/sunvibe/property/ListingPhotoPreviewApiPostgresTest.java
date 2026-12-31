package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * The photos of the staff preview over HTTP on PostgreSQL (listing-publish BR-14; E06-S14 spec 4.1, 5.6; S14-AC-18,
 * S14-AC-24 (e)): of any revision, the photos the public would see were it live now, in its order and with one cover;
 * none while the agreement permits none; never a marked one; and neither a space, a photographer nor a reason. Each
 * answer is also checked against the contract by the extension of the API tests. Needs Docker.
 */
class ListingPhotoPreviewApiPostgresTest extends ListingPhotoCopyApiTestBase {

	@Override
	String phonePrefix() {
		return "0382";
	}

	/** One listing from its Draft to live, then its Draft 2 with other photos until that is returned. */
	@Test
	void preview_eachStatus_photosInOrder() throws Exception {
		PhotoListing listing = draftWithPhotos("BEDROOM", "KITCHEN", "BALCONY");
		String listingId = listing.listingId();
		String bedroom = listing.photo(0);
		String kitchen = listing.photo(1);
		String balcony = listing.photo(2);
		setCaption(kitchen, "Bếp chung");
		arranged(listingId, List.of(kitchen, balcony, bedroom), balcony);

		List<String> found = new ArrayList<>();
		found.add(photosOf(listingId, 1));
		assertOk(submit(listingId));
		found.add(photosOf(listingId, 1));
		confirmFreshness(listingId);
		setAvailability(listing, "OCCUPIED");
		approved(listingId, 1);
		setAvailability(listing, "AVAILABLE");
		found.add(photosOf(listingId, 1));
		putLive(listingId, 1);
		found.add(photosOf(listingId, 1));

		copied(listingId);
		assertEquals(204, removePhoto(sale, listingId, "2", balcony).status());
		assertEquals(204, arrangePhotos(sale, listingId, "2", arrangementBody(List.of(bedroom, kitchen), kitchen))
				.status());
		submitRevision(listingId, 2);
		assertOk(decide(reviewer, listingId, "2", ListingReviewApiTestBase.returnBody(dataVersion(listingId),
				List.of("OTHER"), ListingReviewApiTestBase.NOTE)));
		found.add(photosOf(listingId, 2));
		found.add(photosOf(listingId, 1));

		String first = " [" + kitchen + " 'Bếp chung', " + balcony + " cover, " + bedroom + "]";
		assertEquals(List.of("DRAFT" + first, "PENDING_REVIEW" + first, "APPROVED" + first, "LIVE" + first,
				"NEEDS_CHANGES [" + bedroom + ", " + kitchen + " cover 'Bếp chung']", "LIVE" + first), found);
	}

	/** Spec 3.1: each item of the permission shows its own photos; the cover and the day are those of what is shown. */
	@Test
	void preview_oneItemOnly_itsPhotos() throws Exception {
		PhotoListing listing = draftWithPhotos("BEDROOM", "EXTERIOR");
		LocalDate insideOn = today().minusDays(2);
		LocalDate outsideOn = today().minusDays(6);
		setCapturedOn(listing.photo(0), insideOn);
		setCapturedOn(listing.photo(1), outsideOn);

		List<String> found = new ArrayList<>();
		found.add(photosAndDay(listing));
		setPhotoConsent(listing.chain(), true, false);
		found.add(photosAndDay(listing));
		setPhotoConsent(listing.chain(), true, true);
		withdraw(listing.chain(), "INTERIOR");
		found.add(photosAndDay(listing));

		String inside = listing.photo(0) + " cover";
		assertEquals(List.of("DRAFT [" + inside + ", " + listing.photo(1) + "] " + outsideOn,
				"DRAFT [" + inside + "] " + insideOn,
				"DRAFT [" + listing.photo(1) + " cover] " + outsideOn), found);
	}

	/** The photo permission is the one display condition the preview follows: the rest of the page stays. */
	@Test
	void preview_agreementSuspended_noPhotoOtherGroupsStay() throws Exception {
		PhotoListing listing = liveWithPhotos("BEDROOM");
		Result before = preview(sale, listing.listingId(), 1);
		assertEquals(1, before.body().path("photos").size(), before.rawBody());

		suspended(manager, listing.chain().agreementId());
		Result after = preview(sale, listing.listingId(), 1);

		assertEquals("[]", assertOk(after).body().path("photos").toString());
		assertTrue(after.body().path("photosTakenOn").isNull(), after.rawBody());
		for (String field : List.of("title", "description", "terms", "features", "areaSqm", "revisionStatus")) {
			assertEquals(before.body().path(field), after.body().path(field), field);
			assertFalse(after.body().path(field).isMissingNode(), field);
		}
	}

	/** Spec 3.6: the preview answers what a put live now would show, and the photo that is public stays public. */
	@Test
	void preview_markedPhoto_leftOutWhileStillPublic() throws Exception {
		PhotoListing listing = publicPhotos("BEDROOM", "KITCHEN");
		copied(listing.listingId());
		removedAsRuleBreaking(listing.listingId(), listing.photo(0));

		String kitchen = "[" + listing.photo(1) + " cover]";
		assertEquals("LIVE " + kitchen, photosOf(listing.listingId(), 1));
		assertEquals("DRAFT " + kitchen, photosOf(listing.listingId(), 2));
		assertEquals(List.of(liveImage(listing.photo(0)) + " cover", liveImage(listing.photo(1))),
				shownImages(listing.listingId()));
	}

	/** BR-14: exactly three fields for a photo, and nothing of its space, of who took it or of why a photo is missing. */
	@Test
	void preview_noLabelPhotographerOrReason() throws Exception {
		PhotoListing listing = draftWithPhotos("BALCONY", "EXTERIOR");
		setPhotoConsent(listing.chain(), true, false);

		Result answer = assertOk(preview(reviewer, listing.listingId(), 1));

		JsonNode photos = answer.body().path("photos");
		assertEquals(1, photos.size(), answer.rawBody());
		assertEquals(List.of("caption", "cover", "photoId"),
				AcquisitionApiTestSupport.fieldNames(photos.path(0)).stream().sorted().toList());
		for (String text : List.of("BALCONY", "EXTERIOR", sale.userId(), listing.photo(1), "consent", "Consent")) {
			assertFalse(answer.rawBody().contains(text), text + " in " + answer.rawBody());
		}
	}

	/** The preview by the Sale as "STATUS [id cover 'caption', id]", in the answer's order. */
	private String photosOf(String listingId, int revisionNo) throws Exception {
		Result answer = assertOk(preview(sale, listingId, revisionNo));
		List<String> photos = new ArrayList<>();
		answer.body().path("photos").forEach(photo -> photos.add(photo.path("photoId").asString()
				+ (photo.path("cover").asBoolean() ? " cover" : "")
				+ (photo.path("caption").isNull() ? "" : " '" + photo.path("caption").asString() + "'")));
		return answer.body().path("revisionStatus").asString() + " " + photos;
	}

	private String photosAndDay(PhotoListing listing) throws Exception {
		return photosOf(listing.listingId(), 1) + " "
				+ preview(sale, listing.listingId(), 1).body().path("photosTakenOn").asString();
	}
}
