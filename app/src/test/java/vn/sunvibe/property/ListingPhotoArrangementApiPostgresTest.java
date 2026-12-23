package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * The order and the cover of a Draft's photos over HTTP (listing-publish US-3 AC-4, BR-5, US-4 AC-4; listing BR-5, BR-16;
 * E06-S13 spec 3.2, 4.1, 4.3; S13-AC-1, S13-AC-2): one command names every photo the Draft holds and its cover, the list
 * shows both, a refused command writes nothing, and who arranged the photos is an author of the revision. Needs Docker.
 */
class ListingPhotoArrangementApiPostgresTest extends ListingPhotoApiTestBase {

	@Override
	String phonePrefix() {
		return "0850";
	}

	/** S13-AC-1: the list shows the order and the cover, one history row says who, and the data version stays. */
	@Test
	void arrange_orderAndCover_204ListShowsThem() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		String waiting = recorded(listingId);
		assertEquals(List.of(first, second, waiting), shownPhotos(listingId));
		long version = dataVersion(listingId);

		// a photo that still waits for its bytes may be the cover already
		arranged(listingId, List.of(waiting, second, first), waiting);

		assertEquals(List.of(waiting + " cover", second, first), shownPhotos(listingId));
		assertEquals(List.of("PHOTOS_ARRANGED 1 " + sale.userId()), photoHistory(listingId));
		assertEquals(version, dataVersion(listingId));

		arranged(listingId, List.of(second, waiting, first), first);

		assertEquals(List.of(second, waiting, first + " cover"), shownPhotos(listingId));
		assertEquals(2, photoHistory(listingId).size());
	}

	/** S13-AC-1, spec 3.2: what is stored already is not written again, for photos never arranged before too. */
	@Test
	void arrange_sameAgain_204NoHistoryRow() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);

		arranged(listingId, List.of(first, second), null);
		assertEquals(List.of(), photoHistory(listingId));

		arranged(listingId, List.of(second, first), second);
		List<Map<String, Object>> before = memberships(listingId);
		arranged(listingId, List.of(second, first), second);

		assertEquals(before, memberships(listingId));
		assertEquals(1, photoHistory(listingId).size());
	}

	@Test
	void arrange_coverNull_noCover() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		arranged(listingId, List.of(first, second), first);
		assertEquals(List.of(first + " cover", second), shownPhotos(listingId));

		arranged(listingId, List.of(first, second), null);

		assertEquals(List.of(first, second), shownPhotos(listingId));
		assertEquals(2, photoHistory(listingId).size());
	}

	/** Spec 3.2: the order already chosen stays; the photo added later stands behind it and is not the cover. */
	@Test
	void arrange_newPhotoAfterwards_isLast() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		arranged(listingId, List.of(second, first), first);

		String added = recorded(listingId);

		assertEquals(List.of(second, first + " cover", added), shownPhotos(listingId));
	}

	/** Spec 3.2: the system never chooses another cover. */
	@Test
	void arrange_coverPhotoRemoved_noCoverLeft() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		String third = readyPhoto(listingId);
		arranged(listingId, List.of(third, second, first), third);

		assertEquals(204, removePhoto(sale, listingId, "1", third).status());

		assertEquals(List.of(second, first), shownPhotos(listingId));
		arranged(listingId, List.of(second, first), first);
		assertEquals(List.of(second, first + " cover"), shownPhotos(listingId));
	}

	/** S13-AC-2, listing BR-5, BR-16: one answer for a listing out of scope, unknown or malformed, and its revision. */
	@Test
	void arrange_otherSaleLeaderUnknownOrMalformed_oneNotFound() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		Map<String, Object> body = arrangementBody(List.of(photoId), photoId);
		JsonNode unknown = notFound(arrangePhotos(sale, UNKNOWN, "1", body));

		List<Result> answers = new ArrayList<>(List.of(arrangePhotos(otherSale, listingId, "1", body),
				arrangePhotos(leader, listingId, "1", body), arrangePhotos(sale, "not-an-id", "1", body)));
		for (String revisionNo : List.of("abc", "0", "99999999999", "2")) {
			answers.add(arrangePhotos(sale, listingId, revisionNo, body));
		}

		for (Result answer : answers) {
			assertEquals(unknown, notFound(answer), answer.response().request().toString());
		}
		assertNothingArranged(listingId, List.of(photoId));
	}

	@Test
	void arrange_noToken_401() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);

		assertCode(401, "UNAUTHORIZED", arrangePhotos(null, listingId, "1", arrangementBody(List.of(photoId), photoId)));

		assertNothingArranged(listingId, List.of(photoId));
	}

	/** S13-AC-2: the roles that read every listing do not arrange its photos; an unknown listing answers the same. */
	@Test
	void arrange_otherRoles_403() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);

		for (TestUser caller : List.of(manager, admin, reviewer, customer)) {
			for (String asked : List.of(listingId, UNKNOWN)) {
				assertCode(403, "FORBIDDEN", arrangePhotos(caller, asked, "1", arrangementBody(List.of(photoId), photoId)));
			}
		}

		assertNothingArranged(listingId, List.of(photoId));
	}

	/** Spec 4.1: a body that breaks a rule answers exactly one entry, by the name of what broke. */
	@Test
	void arrange_eachInvalidBody_400ItsField() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		List<String> twentyOne = new ArrayList<>(Collections.nCopies(21, null));
		twentyOne.replaceAll(none -> newKey());
		Map<String, List<Map<String, Object>>> invalid = new LinkedHashMap<>();
		invalid.put("photoIds", List.of(arrangementBody(null, photoId), arrangementBody(List.of(), photoId),
				arrangementBody(twentyOne, null), arrangementBody(Arrays.asList(photoId, null), photoId),
				arrangementBody(List.of(photoId, photoId), photoId), arrangementBody(List.of(photoId, "not-an-id"), photoId)));
		invalid.put("coverPhotoId", List.of(arrangementBody(List.of(photoId), "not-an-id")));
		invalid.put("coverListed", List.of(arrangementBody(List.of(photoId), newKey())));

		for (Map.Entry<String, List<Map<String, Object>>> bodies : invalid.entrySet()) {
			for (Map<String, Object> body : bodies.getValue()) {
				assertValidation(arrangePhotos(sale, listingId, "1", body), bodies.getKey(), null);
			}
		}

		assertNothingArranged(listingId, List.of(photoId));
	}

	@Test
	void arrange_missingPropertyOrUnreadable_malformedRequest() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);

		assertMalformed(arrangePhotos(sale, listingId, "1", Map.of()));
		assertMalformed(arrangePhotos(sale, listingId, "1", Map.of("photoIds", List.of(photoId))));
		assertMalformed(arrangePhotos(sale, listingId, "1", Map.of("coverPhotoId", photoId)));
		for (String raw : List.of("", "{\"photoIds\":", "[]")) {
			assertMalformed(api.send(api.request(sale, photosPath(listingId, "1") + "/arrangement")
					.header("Content-Type", "application/json")
					.PUT(HttpRequest.BodyPublishers.ofString(raw, StandardCharsets.UTF_8)).build()));
		}

		assertNothingArranged(listingId, List.of(photoId));
	}

	/** listing-publish US-9 AC-3: before the revision's status and before the list. */
	@Test
	void arrange_archivedListing_409() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		archiveListing(listingId);

		assertCode(409, "LISTING_ARCHIVED",
				arrangePhotos(sale, listingId, "1", arrangementBody(List.of(photoId), photoId)));
		assertCode(409, "LISTING_ARCHIVED",
				arrangePhotos(sale, listingId, "1", arrangementBody(List.of(newKey()), null)));

		assertNothingArranged(listingId, List.of(photoId));
	}

	/** listing-publish US-2 AC-5: the photos of a revision are locked from its submission on. */
	@Test
	void arrange_submittedRevision_409NotDraft() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		arranged(listingId, List.of(first, second), first);
		completeAndSubmit(listingId);

		for (List<String> asked : List.of(List.of(second, first), List.of(second))) {
			assertCode(409, "REVISION_NOT_DRAFT", arrangePhotos(sale, listingId, "1", arrangementBody(asked, second)));
		}

		assertEquals(List.of(first + " cover", second), shownPhotos(listingId));
		assertEquals(1, photoHistory(listingId).size());
	}

	/** S13-AC-2, spec 3.2: a list that is not exactly the Draft's live photos changes nothing. */
	@Test
	void arrange_missingForeignRemovedOrExpired_409ListChanged() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		String removed = readyPhoto(listingId);
		assertEquals(204, removePhoto(sale, listingId, "1", removed).status());
		String expired = recorded(listingId);
		expire(expired);
		String foreign = readyPhoto(photoDraft().listingId());
		List<Map<String, Object>> before = memberships(listingId);

		for (List<String> asked : List.of(List.of(second), List.of(second, foreign), List.of(second, first, foreign),
				List.of(second, first, removed), List.of(second, first, expired), List.of(second, first, newKey()))) {
			assertCode(409, "PHOTO_LIST_CHANGED", arrangePhotos(sale, listingId, "1", arrangementBody(asked, second)));
		}

		assertEquals(before, memberships(listingId));
		assertEquals(List.of("PHOTO_REMOVED 1 " + sale.userId()), photoHistory(listingId));
		arranged(listingId, List.of(second, first), second);
		assertEquals(List.of(second + " cover", first), shownPhotos(listingId));
	}

	/** listing-publish US-4 AC-4, BR-7: who arranged the photos does not decide on the revision, whoever holds it now. */
	@Test
	void arrange_arrangerReviews_notIndependent() throws Exception {
		TestUser arranger = survey.user("Arranging Reviewer", "SALE", "LISTING_REVIEWER");
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String listingId = draft.listingId();
		completeDraft(listingId);
		String photoId = readyPhoto(listingId);
		fixture.checklists().reassign(leader, draft.chain().leadId(), arranger);
		Result arranged = arrangePhotos(arranger, listingId, "1", arrangementBody(List.of(photoId), photoId));
		assertEquals(204, arranged.status(), arranged.rawBody());
		fixture.checklists().reassign(leader, draft.chain().leadId(), sale);
		Result submitted = submit(listingId);
		assertEquals(200, submitted.status(), submitted.rawBody());

		Result decision = decide(arranger, listingId, "1", ListingReviewApiTestBase.approval(dataVersion(listingId)));

		assertCode(403, "REVIEWER_NOT_INDEPENDENT", decision);
		assertEntries(List.of("reasons.AUTHOR"), decision);
	}

	/** No photo has a place or the cover, and no history row was written. */
	private void assertNothingArranged(String listingId, List<String> photoIds) {
		assertEquals(photoIds.size(), count("select count(*) from listing_revision_photos where listing_id = ?"
				+ " and position is null and not is_cover", listingId));
		assertEquals(List.of(), photoHistory(listingId));
	}

	private List<Map<String, Object>> memberships(String listingId) {
		return jdbc.queryForList("select * from listing_revision_photos where listing_id = ? order by photo_id", listingId);
	}

	/** The 404 body without its correlation id, which differs from call to call. */
	private static JsonNode notFound(Result answer) {
		assertCode(404, "NOT_FOUND", answer);
		ObjectNode body = (ObjectNode) answer.body().deepCopy();
		body.remove("correlationId");
		return body;
	}
}
