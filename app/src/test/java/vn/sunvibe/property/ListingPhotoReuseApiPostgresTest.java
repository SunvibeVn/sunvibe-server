package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * What a copy of a revision takes over of its photos, and what a removal leaves (listing-publish US-2 AC-6, BR-5, LP-20;
 * E06-S13 spec 3.4, 5.4; S13-AC-4, S13-AC-5; SV-388 item 4), over HTTP on PostgreSQL: both revisions name the same private
 * photo, in the source's order without gaps, and neither the photo's record nor its objects change. Needs Docker.
 */
class ListingPhotoReuseApiPostgresTest extends ListingPhotoApiTestBase {

	@Override
	String phonePrefix() {
		return "0852";
	}

	/** S13-AC-4: whatever made the source copyable; a photo removed before leaves no gap, one never placed is last. */
	@Test
	void copy_eachSourceStatus_photosOrderAndCoverTakenOver() throws Exception {
		for (String status : List.of("LIVE", "APPROVED", "NEEDS_CHANGES")) {
			String listingId = photoDraft().listingId();
			String first = readyPhoto(listingId);
			String second = readyPhoto(listingId);
			String third = readyPhoto(listingId);
			String fourth = readyPhoto(listingId);
			arranged(listingId, List.of(fourth, third, second, first), second);
			String unplaced = readyPhoto(listingId);
			assertEquals(204, removePhoto(sale, listingId, "1", third).status());
			completeAndSubmit(listingId);
			become(status, listingId);

			copied(listingId);

			List<String> expected = List.of(fourth, second + " cover", first, unplaced);
			assertEquals(expected, shownPhotos(listingId, "2"), status);
			assertEquals(expected, shownPhotos(listingId, "1"), status);
			assertEquals(List.of(1, 2, 3, 4), jdbc.queryForList("select position from listing_revision_photos"
					+ " where listing_id = ? and revision_no = 2 order by position", Integer.class, listingId), status);
			assertEquals(jdbc.queryForList("select created_at from listing_revisions where listing_id = ? and revision_no = 2",
					Timestamp.class, listingId), jdbc.queryForList("select distinct added_at from listing_revision_photos"
							+ " where listing_id = ? and revision_no = 2", Timestamp.class, listingId), status);
		}
	}

	/** S13-AC-4, S13-AC-5: only a photo still in the source, processed and free of the mark goes on. */
	@Test
	void copy_removedMarkedOrRejected_leftOut() throws Exception {
		String listingId = photoDraft().listingId();
		String kept = readyPhoto(listingId);
		String marked = readyPhoto(listingId);
		String removed = readyPhoto(listingId);
		arranged(listingId, List.of(removed, marked, kept), kept);
		assertEquals(204, removePhoto(sale, listingId, "1", removed).status());
		completeAndSubmit(listingId);
		become("NEEDS_CHANGES", listingId);
		bar(marked, reviewer.userId());
		// a revision submitted before every photo had to be ready may hold these
		String rejected = finishedPhoto(listingId, "REJECTED", "UNREADABLE");
		String failed = finishedPhoto(listingId, "FAILED", null);
		String waiting = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();

		copied(listingId);

		assertEquals(List.of(kept + " cover"), shownPhotos(listingId, "2"));
		assertEquals(List.of(marked, kept + " cover", rejected, failed, waiting), shownPhotos(listingId, "1"));
	}

	/** S13-AC-4: the Sale chooses the new cover; the system never does. */
	@Test
	void copy_markedCover_noCover() throws Exception {
		String listingId = photoDraft().listingId();
		String cover = readyPhoto(listingId);
		String other = readyPhoto(listingId);
		arranged(listingId, List.of(cover, other), cover);
		completeAndSubmit(listingId);
		become("NEEDS_CHANGES", listingId);
		bar(cover, reviewer.userId());

		copied(listingId);

		assertEquals(List.of(other), shownPhotos(listingId, "2"));
		assertEquals(List.of(cover + " cover", other), shownPhotos(listingId, "1"));
	}

	/** S13-AC-4: the copy names the source's photos; nothing is stored again. */
	@Test
	void copy_store_getsNoWrite() throws Exception {
		String listingId = photoDraft().listingId();
		List<String> photoIds = List.of(readyPhoto(listingId), readyPhoto(listingId));
		arranged(listingId, photoIds, photoIds.getFirst());
		completeAndSubmit(listingId);
		become("NEEDS_CHANGES", listingId);
		int variants = variantRows(listingId);

		copied(listingId);

		assertEquals(photoIds, jdbc.queryForList("select photo_id from listing_revision_photos where listing_id = ?"
				+ " and revision_no = 2 order by position", String.class, listingId));
		assertEquals(photoIds.size(), photoCount(listingId));
		assertEquals(variants, variantRows(listingId));
		assertEquals(List.of(), photoStore.transactionActivePerPut());
	}

	/** listing-publish US-2 AC-5: the revision that was submitted stays what it was. */
	@Test
	void removeInCopy_source_keepsThePhoto() throws Exception {
		String listingId = photoDraft().listingId();
		String first = readyPhoto(listingId);
		String second = readyPhoto(listingId);
		arranged(listingId, List.of(first, second), first);
		completeAndSubmit(listingId);
		become("NEEDS_CHANGES", listingId);
		copied(listingId);

		assertEquals(204, removePhoto(sale, listingId, "2", first).status());

		assertEquals(List.of(second), shownPhotos(listingId, "2"));
		assertEquals(List.of(first + " cover", second), shownPhotos(listingId, "1"));
	}

	/** LP-20: a photo taken out for another reason than the photo rules may come back. */
	@Test
	void remove_withoutBreaksRules_bytesUsableAgain() throws Exception {
		String listingId = photoDraft().listingId();
		String removed = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		assertEquals(204, removePhoto(sale, listingId, "1", removed).status());

		String again = recorded(listingId);
		assertReceived(uploaded(listingId, again));

		assertEquals(List.of(again), shownPhotos(listingId));
	}

	/** SV-388 item 4, listing-publish BR-5: a removal deletes neither the photo's record nor its object. */
	@Test
	void remove_received_recordAndObjectStay() throws Exception {
		String listingId = photoDraft().listingId();
		Map<String, Object> body = photoBodyWith("caption", "Phòng ngủ nhìn ra vườn");
		String photoId = recorded(listingId, body);
		assertReceived(uploaded(listingId, photoId));
		Map<String, Object> record = photoRow(photoId);
		assertEquals("Phòng ngủ nhìn ra vườn", record.get("caption"));
		List<String> objects = storedKeys(photoId);
		assertEquals(1, objects.size());

		assertEquals(204, removePhoto(sale, listingId, "1", photoId).status());

		assertNotNull(membershipRow(photoId).get("removed_at"));
		assertEquals(record, photoRow(photoId));
		assertEquals(objects, storedKeys(photoId));
	}

	/** The submitted revision 1 as a reviewer left it; Live by SQL, since going live needs more than a review. */
	private void become(String status, String listingId) throws Exception {
		if ("LIVE".equals(status)) {
			assertEquals(1, jdbc.update("update listing_revisions set status = 'LIVE', went_live_at = ? where listing_id = ?"
					+ " and revision_no = 1", Timestamp.from(now()), listingId));
			return;
		}
		long version = dataVersion(listingId);
		Result decided = decide(reviewer, listingId, "1", "APPROVED".equals(status)
				? ListingReviewApiTestBase.approval(version)
				: ListingReviewApiTestBase.returnBody(version, List.of("TEXT_RULE_VIOLATION"), ListingReviewApiTestBase.NOTE));
		assertEquals(200, decided.status(), decided.rawBody());
		assertEquals(status, jdbc.queryForObject("select status from listing_revisions where listing_id = ?"
				+ " and revision_no = 1", String.class, listingId));
	}

	private int variantRows(String listingId) {
		return count("select count(*) from listing_photo_variants v join listing_photos p on p.id = v.photo_id"
				+ " where p.listing_id = ?", listingId);
	}
}
