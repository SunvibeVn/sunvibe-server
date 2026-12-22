package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;

/**
 * A return that names photos which are not accepted (listing-publish US-4 AC-3, BR-5, BR-7, BR-13; E06-S13 spec 4.6, 4.7,
 * 5.3; S13-AC-12), over HTTP on PostgreSQL: the named photos are kept with the decision, read by the Sale, marked "not
 * used again" and left out of the next copy; a photo the reviewer's list does not show stores nothing at all, and is
 * named to nobody who may not review. Needs Docker.
 */
class ListingPhotoReturnApiPostgresTest extends ListingPhotoApiTestBase {

	private static final String NOTE = ListingReviewApiTestBase.NOTE;

	@Override
	String phonePrefix() {
		return "0855";
	}

	/** The photos are named in another order than the revision's; the answer has the revision's. */
	@Test
	void return_namedPhotos_storedMarkedAndReadBySale() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		String third = readyPhoto(listingId);
		arranged(listingId, List.of(third, first, second), first);
		completeAndSubmit(listingId);
		long version = dataVersion(listingId);

		Result returned = decide(reviewer, listingId, "1", returnNaming(listingId, second, third));

		assertEquals(200, returned.status(), returned.rawBody());
		assertEquals(version + 1, returned.body().path("dataVersion").asLong());
		assertEquals("PHOTO_NOT_ACCEPTED,OTHER", jdbc.queryForObject("select change_reasons from listing_revision_reviews"
				+ " where listing_id = ?", String.class, listingId));
		assertEquals(List.of(third, second), jdbc.queryForList("select photo_id from listing_revision_photos"
				+ " where listing_id = ? and not_accepted order by position", String.class, listingId));
		for (String named : List.of(second, third)) {
			assertEquals(reviewer.userId(), photoRow(named).get("barred_by"));
			assertEquals(jdbc.queryForObject("select decided_at from listing_revision_reviews where listing_id = ?",
					java.sql.Timestamp.class, listingId), photoRow(named).get("barred_at"));
		}
		assertEquals(null, photoRow(first).get("barred_at"));
		for (TestUser reader : List.of(sale, reviewer)) {
			Result decision = api.get(reader, LISTINGS + "/" + listingId + "/revisions/1/decision");
			assertEquals(200, decision.status(), decision.rawBody());
			assertEquals(List.of(third, second), notAccepted(decision));
			assertEquals("[\"PHOTO_NOT_ACCEPTED\",\"OTHER\"]", decision.body().path("changeReasons").toString());
		}
		// the revision itself stays what was reviewed
		assertEquals(List.of(third, first + " cover", second), shownPhotos(listingId));
	}

	/**
	 * Spec 4.6: a photo of nobody, of another listing, of another revision of this one, a removed one and a record whose
	 * upload expired without bytes; each beside a photo the revision does show.
	 */
	@Test
	void return_unknownForeignRemovedOrExpiredPhoto_422NothingStored() throws Exception {
		String listingId = photoDraft().listingId();
		String shown = readyPhoto(listingId);
		String removed = readyPhoto(listingId);
		String expired = insertPhotos(listingId, 1, sale.userId(), "AWAITING_CONTENT", 1).getFirst();
		expire(expired);
		assertEquals(204, removePhoto(sale, listingId, "1", removed).status());
		arranged(listingId, List.of(shown), shown);
		completeAndSubmit(listingId);
		String foreign = readyPhoto(photoDraft().listingId());
		String otherRevision = readyPhoto(listingId);
		jdbc.update("delete from listing_revision_photos where photo_id = ?", otherRevision);
		List<Object> before = stored(listingId);

		for (String named : List.of(UNKNOWN, foreign, otherRevision, removed, expired)) {
			Result refused = decide(reviewer, listingId, "1", returnNaming(listingId, shown, named));
			assertCode(422, "PHOTO_NOT_IN_REVISION", refused);
			assertEquals(0, refused.body().path("errors").size(), refused.rawBody());
			assertEquals(before, stored(listingId), named);
		}
	}

	/** Spec 4.6: whoever may not review learns nothing about which photos the revision holds. */
	@Test
	void return_dependentReviewerNamesForeignPhoto_notIndependentFirst() throws Exception {
		TestUser author = survey.user("Sale and reviewer", "SALE", "LISTING_REVIEWER");
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String listingId = draft.listingId();
		String photoId = readyPhoto(listingId);
		arranged(listingId, List.of(photoId), photoId);
		completeAndSubmit(listingId);
		fixture.checklists().reassign(leader, draft.chain().leadId(), author);

		Result refused = decide(author, listingId, "1", returnNaming(listingId, UNKNOWN));

		assertCode(403, "REVIEWER_NOT_INDEPENDENT", refused);
		assertEquals(0, count("select count(*) from listing_revision_reviews where listing_id = ?", listingId));
	}

	@Test
	void return_eachInvalidPhotoList_400() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		arranged(listingId, List.of(photoId), photoId);
		completeAndSubmit(listingId);
		List<Object> before = stored(listingId);
		List<String> reason = List.of("PHOTO_NOT_ACCEPTED");

		Map<Object, String> lists = new LinkedHashMap<>();
		lists.put(List.of("not-an-id"), "notAcceptedPhotoIds");
		lists.put(Arrays.asList(photoId, null), "notAcceptedPhotoIds");
		lists.put(List.of(photoId, photoId), "notAcceptedPhotoIds");
		lists.put(IntStream.range(0, 21).mapToObj(i -> newKey()).toList(), "notAcceptedPhotoIds");
		lists.put(List.of(), "decisionMatchesOutcome");
		for (Map.Entry<Object, String> list : lists.entrySet()) {
			assertValidation(decide(reviewer, listingId, "1", returnBody(listingId, reason, list.getKey())),
					list.getValue(), null);
		}
		assertValidation(decide(reviewer, listingId, "1", returnBody(listingId, reason, null)), "decisionMatchesOutcome",
				null);
		assertValidation(decide(reviewer, listingId, "1", returnBody(listingId, List.of("PHOTO_OUTSIDE_CONSENT"),
				List.of(photoId))), "decisionMatchesOutcome", null);
		Map<String, Object> approval = ListingReviewApiTestBase.approval(dataVersion(listingId));
		approval.put("notAcceptedPhotoIds", List.of(photoId));
		assertValidation(decide(reviewer, listingId, "1", approval), "decisionMatchesOutcome", null);

		assertEquals(before, stored(listingId));
	}

	/** listing-publish US-2 AC-6, BR-5: what the reviewer did not accept does not come back with the next Draft. */
	@Test
	void copy_afterReturn_namedPhotoLeftOut() throws Exception {
		String listingId = photoDraft().listingId();
		String named = readyPhoto(listingId);
		String kept = readyPhoto(listingId);
		arranged(listingId, List.of(named, kept), named);
		completeAndSubmit(listingId);
		assertEquals(200, decide(reviewer, listingId, "1", returnNaming(listingId, named)).status());

		copied(listingId);

		assertEquals(List.of(kept), shownPhotos(listingId, "2"));
		assertEquals(List.of(named + " cover", kept), shownPhotos(listingId, "1"));
	}

	/** A return on the data version stored now for "photo not accepted" and another reason, with these photos. */
	private Map<String, Object> returnNaming(String listingId, String... photoIds) {
		return returnBody(listingId, List.of("OTHER", "PHOTO_NOT_ACCEPTED"), List.of(photoIds));
	}

	private Map<String, Object> returnBody(String listingId, List<String> reasons, Object photoIds) {
		Map<String, Object> body = ListingReviewApiTestBase.returnBody(dataVersion(listingId), reasons, NOTE);
		body.put("notAcceptedPhotoIds", photoIds);
		return body;
	}

	private static List<String> notAccepted(Result decision) {
		List<String> photoIds = new ArrayList<>();
		decision.body().path("notAcceptedPhotoIds").forEach(id -> photoIds.add(id.asString()));
		return photoIds;
	}

	/** Everything a decision writes: the listing, its revisions, decisions and history, its photos and their places. */
	private List<Object> stored(String listingId) {
		List<Object> rows = new ArrayList<>();
		for (String sql : List.of("select * from listings where id = ?",
				"select * from listing_revisions where listing_id = ? order by revision_no",
				"select * from listing_revision_reviews where listing_id = ?",
				"select * from listing_history where listing_id = ? order by id",
				"select * from listing_photos where listing_id = ? order by id",
				"select * from listing_revision_photos where listing_id = ? order by revision_no, photo_id")) {
			rows.add(jdbc.queryForList(sql, listingId));
		}
		return rows;
	}
}
