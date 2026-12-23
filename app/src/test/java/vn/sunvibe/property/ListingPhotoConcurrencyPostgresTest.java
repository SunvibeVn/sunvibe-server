package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.listing.core.application.usecase.ListingPhotoCommandUseCase;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingPhotoJpaRepository;

/**
 * The races of a Draft's photo commands and its submission on PostgreSQL (listing-publish US-2 AC-5, US-3 AC-4; E06-S11
 * spec 5.5, 7.1; S11-AC-4, S11-AC-5, S11-AC-6, S11-AC-8, S11-AC-11, S11-AC-17; plan E06S11-P5, P13, P16). A transaction
 * of the test holds the listing's row; each contender starts only after the one before it is seen waiting, so they take
 * the row in that order once it is released. An upload is held between its object and its commit by the gate of the
 * photo store. Nothing sleeps to order two sides (testing.md); a Linux run is required before the issue closes (SV-068).
 * Needs Docker.
 */
class ListingPhotoConcurrencyPostgresTest extends ListingPhotoApiTestBase {

	private static final int ANSWER = 30_000;

	@Autowired
	private ListingPhotoCommandUseCase photoCommands;

	@Override
	String phonePrefix() {
		return "0868";
	}

	/**
	 * (a) S11-AC-17: the photo counts whichever side comes first, so the submission is refused and the bytes are
	 * received.
	 */
	@Test
	void commitAgainstSubmit_bothOrders_submitRefusedCommitReceived() throws Exception {
		for (boolean commitFirst : List.of(true, false)) {
			String listingId = photoDraft().listingId();
			completeDraft(listingId);
			String photoId = recorded(listingId);
			PutGate gate = photoStore.holdNextPut();
			try (RawPhotoUpload upload = sent(listingId, photoId)) {
				gate.awaitHeld();
				Future<Result> submission;
				try (Hold row = holdListing(listingId)) {
					if (commitFirst) {
						gate.release();
						awaitWaiters(1);
						submission = started(() -> submit(listingId));
					} else {
						submission = started(() -> submit(listingId));
						awaitWaiters(1);
						gate.release();
					}
					awaitWaiters(2);
				}

				assertReceived(upload.answer(ANSWER));
				Result refused = answerOf(submission);
				assertCode(422, "REVISION_NOT_SUBMITTABLE", refused);
				assertEntries(List.of("photoCover.REQUIRED", "photoFile.NOT_READY"), refused);
			}
			assertEquals("DRAFT", revisionStatus(listingId));
			assertEquals(1, storedKeys(photoId).size());
			// the next pass sends the same bytes for a listing of another property
			deleteListing(listingId);
		}
	}

	/**
	 * (a') S11-AC-8: the photo's time and its claim are over while its bytes are stored, so a submission goes through; the
	 * commit behind it finds no Draft and takes its object away.
	 */
	@Test
	void commitAfterDeadline_behindWinningSubmit_notDraftObjectDeleted() throws Exception {
		String listingId = photoDraft().listingId();
		completeDraft(listingId);
		String photoId = recorded(listingId);
		PutGate gate = photoStore.holdNextPut();
		try (RawPhotoUpload upload = sent(listingId, photoId)) {
			gate.awaitHeld();
			expire(photoId);
			endClaim(photoId);
			Future<Result> submission;
			try (Hold row = holdListing(listingId)) {
				submission = started(() -> submit(listingId));
				awaitWaiters(1);
				gate.release();
				awaitWaiters(2);
			}

			assertEquals(200, answerOf(submission).status());
			assertCode(409, "REVISION_NOT_DRAFT", upload.answer(ANSWER));
		}
		assertEquals("PENDING_REVIEW", revisionStatus(listingId));
		assertAwaitingUnclaimed(photoId);
		assertEquals(List.of(), storedKeys(photoId));
		assertEquals(List.of(), photoHistory(listingId));
	}

	/** (b) S11-AC-5: one upload holds a photo; the other is refused before its body. */
	@Test
	void twoClaims_onePhoto_oneInProgress() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		PutGate gate = photoStore.holdNextPut();
		RawPhotoUpload first;
		RawPhotoUpload second;
		try (Hold row = holdListing(listingId)) {
			first = sent(listingId, photoId);
			awaitWaiters(1);
			second = announced(listingId, photoId);
			awaitWaiters(2);
		}

		try (first; second) {
			gate.awaitHeld();
			assertClosed(409, "MEDIA_UPLOAD_IN_PROGRESS", second.answer(10_000));
			gate.release();
			assertReceived(first.answer(ANSWER));
		}
		assertEquals(1, storedKeys(photoId).size());
		assertEquals(1, photoHistory(listingId).size());
	}

	/** (c) S11-AC-4: two creates for the twentieth place. */
	@Test
	void twoCreates_twentiethPlace_oneLimitReached() throws Exception {
		String listingId = photoDraft().listingId();
		insertPhotos(listingId, 1, sale.userId(), "AWAITING_CONTENT", 19);
		Future<Result> first;
		Future<Result> second;
		try (Hold row = holdListing(listingId)) {
			first = started(() -> createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO)));
			awaitWaiters(1);
			second = started(() -> createPhoto(sale, listingId, "1", photoBody(sale.userId(), PHOTO)));
			awaitWaiters(2);
		}

		assertEquals(201, answerOf(first).status());
		assertCode(409, "PHOTO_LIMIT_REACHED", answerOf(second));
		assertEquals(20, photoCount(listingId));
	}

	/** (d) S11-AC-6: a photo whose upload started is not removed; one removed takes no upload. */
	@Test
	void claimAgainstRemoval_bothOrders_eachSpecAnswer() throws Exception {
		String listingId = photoDraft().listingId();
		String claimedFirst = recorded(listingId);
		PutGate gate = photoStore.holdNextPut();
		RawPhotoUpload upload;
		Future<Result> removal;
		try (Hold row = holdListing(listingId)) {
			upload = sent(listingId, claimedFirst);
			awaitWaiters(1);
			removal = started(() -> removePhoto(sale, listingId, "1", claimedFirst));
			awaitWaiters(2);
		}
		try (upload) {
			gate.awaitHeld();
			assertCode(409, "MEDIA_UPLOAD_IN_PROGRESS", answerOf(removal));
			gate.release();
			assertReceived(upload.answer(ANSWER));
		}
		assertNull(membershipRow(claimedFirst).get("removed_at"));

		String removedFirst = recorded(listingId);
		RawPhotoUpload late;
		try (Hold row = holdListing(listingId)) {
			removal = started(() -> removePhoto(sale, listingId, "1", removedFirst));
			awaitWaiters(1);
			late = announced(listingId, removedFirst);
			awaitWaiters(2);
		}
		try (late) {
			assertEquals(204, answerOf(removal).status());
			assertClosed(404, "NOT_FOUND", late.answer(10_000));
		}
		assertNotNull(membershipRow(removedFirst).get("removed_at"));
		assertAwaitingUnclaimed(removedFirst);
	}

	/** (e) S11-AC-8, S11-AC-17: a photo recorded first stops the submission; a submission first stops the record. */
	@Test
	void createAgainstSubmit_bothOrders_eachSpecAnswer() throws Exception {
		String createdFirst = photoDraft().listingId();
		completeDraft(createdFirst);
		Future<Result> create;
		Future<Result> submission;
		try (Hold row = holdListing(createdFirst)) {
			create = started(() -> createPhoto(sale, createdFirst, "1", photoBody(sale.userId(), PHOTO)));
			awaitWaiters(1);
			submission = started(() -> submit(createdFirst));
			awaitWaiters(2);
		}
		assertEquals(201, answerOf(create).status());
		Result refused = answerOf(submission);
		assertCode(422, "REVISION_NOT_SUBMITTABLE", refused);
		assertEntries(List.of("photoCover.REQUIRED", "photoFile.NOT_READY"), refused);
		assertEquals("DRAFT", revisionStatus(createdFirst));

		String submittedFirst = photoDraft().listingId();
		completeDraft(submittedFirst);
		try (Hold row = holdListing(submittedFirst)) {
			submission = started(() -> submit(submittedFirst));
			awaitWaiters(1);
			create = started(() -> createPhoto(sale, submittedFirst, "1", photoBody(sale.userId(), PHOTO)));
			awaitWaiters(2);
		}
		assertEquals(200, answerOf(submission).status());
		assertCode(409, "REVISION_NOT_DRAFT", answerOf(create));
		assertEquals("PENDING_REVIEW", revisionStatus(submittedFirst));
		assertEquals(0, photoCount(submittedFirst));
	}

	/** (f) spec 4.3 row 19: a claim that ended while its bytes came gives way to another upload or to a removal. */
	@Test
	void commitAfterClaimLapsed_takenOverOrRemoved_refusedObjectDeleted() throws Exception {
		String listingId = photoDraft().listingId();
		String takenOver = recorded(listingId);
		PutGate firstGate = photoStore.holdNextPut();
		try (RawPhotoUpload first = sent(listingId, takenOver)) {
			firstGate.awaitHeld();
			List<String> firstObject = storedKeys(takenOver);
			endClaim(takenOver);
			PutGate secondGate = photoStore.holdNextPut();
			try (RawPhotoUpload second = sent(listingId, takenOver)) {
				secondGate.awaitHeld();
				assertEquals(2, storedKeys(takenOver).size());

				firstGate.release();
				assertCode(409, "MEDIA_UPLOAD_IN_PROGRESS", first.answer(ANSWER));
				assertEquals(1, storedKeys(takenOver).size());
				assertFalse(storedKeys(takenOver).containsAll(firstObject), "the refused upload's own object went");

				secondGate.release();
				assertReceived(second.answer(ANSWER));
			}
		}
		assertEquals(1, photoHistory(listingId).size());

		String removed = recorded(listingId);
		PutGate gate = photoStore.holdNextPut();
		try (RawPhotoUpload upload = sent(listingId, removed)) {
			gate.awaitHeld();
			endClaim(removed);
			assertEquals(204, removePhoto(sale, listingId, "1", removed).status());

			gate.release();
			assertCode(404, "NOT_FOUND", upload.answer(ANSWER));
		}
		assertEquals(List.of(), storedKeys(removed));
		assertAwaitingUnclaimed(removed);
	}

	/** (g) plan E06S11-P13: the listing's row is gone when the command gets to it. */
	@Test
	void rowLockLost_createRemoveClaimCommit_409Concurrent() throws Exception {
		String ofCreate = photoDraft().listingId();
		assertCode(409, "CONCURRENT_MODIFICATION", answerOf(behindDeletion(ofCreate,
				() -> createPhoto(sale, ofCreate, "1", photoBody(sale.userId(), PHOTO)))));

		String ofRemoval = photoDraft().listingId();
		String toRemove = recorded(ofRemoval);
		assertCode(409, "CONCURRENT_MODIFICATION",
				answerOf(behindDeletion(ofRemoval, () -> removePhoto(sale, ofRemoval, "1", toRemove))));

		String ofClaim = photoDraft().listingId();
		String toClaim = recorded(ofClaim);
		assertClosed(409, "CONCURRENT_MODIFICATION", answerOf(behindDeletion(ofClaim, () -> {
			try (RawPhotoUpload head = announced(ofClaim, toClaim)) {
				return head.answer(ANSWER);
			}
		})));

		String ofCommit = photoDraft().listingId();
		String toCommit = recorded(ofCommit);
		PutGate gate = photoStore.holdNextPut();
		try (RawPhotoUpload upload = sent(ofCommit, toCommit)) {
			gate.awaitHeld();
			assertEquals(1, storedKeys(toCommit).size());
			RawAnswer lost = answerOf(behindDeletion(ofCommit, () -> {
				gate.release();
				return upload.answer(ANSWER);
			}));
			assertCode(409, "CONCURRENT_MODIFICATION", lost);
		}
		assertEquals(List.of(), storedKeys(toCommit));
	}

	/** (h) S11-AC-11, plan E06S11-P16: one upload key on two listings; the second to insert is refused, never a 500. */
	@Test
	void twoCreates_sameKeyTwoListings_oneKeyReused() throws Exception {
		String one = photoDraft().listingId();
		String other = photoDraft().listingId();
		Map<String, Object> body = photoBody(sale.userId(), PHOTO);
		Future<Result> first;
		Future<Result> second;
		try (Hold uploader = new Hold("select pg_advisory_xact_lock(?, hashtext(?))",
				ListingPhotoJpaRepository.UPLOADER_LOCK_NAMESPACE, sale.userId())) {
			first = started(() -> createPhoto(sale, one, "1", body));
			awaitWaiters(1);
			second = started(() -> createPhoto(sale, other, "1", body));
			awaitWaiters(2);
		}

		assertEquals(201, answerOf(first).status());
		assertCode(409, "IDEMPOTENCY_KEY_REUSED", answerOf(second));
		assertEquals(1, photoCount(one));
		assertEquals(0, photoCount(other));
	}

	/**
	 * S12-AC-4, listing-publish BR-5: one file arrives for listings of two properties at once. Both uploads are seen
	 * waiting for the lock of the file's hash, so neither has read the other's photo; the second reads it behind the lock.
	 */
	@Test
	void twoCommits_sameBytesTwoProperties_oneReceivedOtherRefused() throws Exception {
		String one = photoDraft().listingId();
		String other = photoDraft().listingId();
		String receivedPhoto = recorded(one);
		String refusedPhoto = recorded(other);
		RawPhotoUpload first;
		RawPhotoUpload second;
		try (Hold content = new Hold("select pg_advisory_xact_lock(?, hashtext(?))",
				ListingPhotoJpaRepository.CONTENT_LOCK_NAMESPACE, sha256(PHOTO))) {
			first = sent(one, receivedPhoto);
			awaitWaiters(1);
			second = sent(other, refusedPhoto);
			awaitWaiters(2);
		}

		try (first; second) {
			assertReceived(first.answer(ANSWER));
			assertCode(409, "PHOTO_SAME_AS_OTHER_PROPERTY", second.answer(ANSWER));
		}
		assertEquals(List.of(receivedPhoto), jdbc.queryForList("select p.id from listing_photos p join listing_photo_jobs j"
				+ " on j.photo_id = p.id where p.listing_id in (?, ?)", String.class, one, other));
		assertEquals("RECEIVED", photoRow(receivedPhoto).get("status"));
		assertEquals(1, storedKeys(receivedPhoto).size());
		assertAwaitingUnclaimed(refusedPhoto);
		assertEquals(List.of(), storedKeys(refusedPhoto));
		assertEquals(List.of(), photoHistory(other));
	}

	/** E06-S12 spec 5.5, SV-387: the receipt whose answer was lost commits while the settle waits; its object stays. */
	@Test
	void settleBehindReceipt_keyHeld_answersKept() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		claim(photoId, now().plusSeconds(900));
		String token = (String) photoRow(photoId).get("claim_token");
		String key = photoId + "/" + token;
		Future<Boolean> kept;
		try (Hold receipt = holdListing(listingId).beforeCommit(() -> assertEquals(1, jdbc.update("update listing_photos"
				+ " set status = 'RECEIVED', received_at = ?, quarantine_key = ?, claim_token = null, claimed_until = null"
				+ " where id = ?", Timestamp.from(now()), key, photoId)))) {
			kept = started(() -> photoCommands.settleContentClaim(listingId, photoId, token, key));
			awaitWaiters(1);
		}

		assertTrue(answerOf(kept));
		assertEquals("RECEIVED", photoRow(photoId).get("status"));
		assertEquals(key, photoRow(photoId).get("quarantine_key"));
	}

	/** E06-S12 spec 5.5, SV-387: the photo still awaits its bytes behind the lock; the claim goes, then the object. */
	@Test
	void settleBehindRow_stillAwaiting_claimReleasedObjectToDelete() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = recorded(listingId);
		claim(photoId, now().plusSeconds(900));
		String token = (String) photoRow(photoId).get("claim_token");
		Future<Boolean> kept;
		try (Hold row = holdListing(listingId)) {
			kept = started(() -> photoCommands.settleContentClaim(listingId, photoId, token, photoId + "/" + token));
			awaitWaiters(1);
			assertEquals(token, photoRow(photoId).get("claim_token"));
		}

		assertFalse(answerOf(kept));
		assertAwaitingUnclaimed(photoId);
	}

	/** S12-AC-13, listing BR-16: the lead went to another Sale while the former one's create waited for the row. */
	@Test
	void createBehindReassignment_formerSale_notFoundNothingWritten() throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		List<List<Map<String, Object>>> before = rowsOf(draft.listingId());

		assertCode(404, "NOT_FOUND", answerOf(behindReassignment(draft,
				() -> createPhoto(sale, draft.listingId(), "1", photoBody(sale.userId(), PHOTO)))));

		assertEquals(before, rowsOf(draft.listingId()));
	}

	/** S12-AC-13: the same for the start of an upload; its body is never read. */
	@Test
	void claimBehindReassignment_formerSale_notFoundNothingWritten() throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String photoId = recorded(draft.listingId());
		List<List<Map<String, Object>>> before = rowsOf(draft.listingId());

		assertClosed(404, "NOT_FOUND", answerOf(behindReassignment(draft, () -> {
			try (RawPhotoUpload head = announced(draft.listingId(), photoId)) {
				return head.answer(ANSWER);
			}
		})));

		assertEquals(before, rowsOf(draft.listingId()));
		assertAwaitingUnclaimed(photoId);
	}

	/** S12-AC-13: the same for its end; the bytes were stored before the row was held, and go again. */
	@Test
	void commitBehindReassignment_formerSale_notFoundObjectDeleted() throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String photoId = recorded(draft.listingId());
		List<List<Map<String, Object>>> before = rowsOf(draft.listingId());
		PutGate gate = photoStore.holdNextPut();
		try (RawPhotoUpload upload = sent(draft.listingId(), photoId)) {
			gate.awaitHeld();
			assertEquals(1, storedKeys(photoId).size());

			assertCode(404, "NOT_FOUND", answerOf(behindReassignment(draft, () -> {
				gate.release();
				return upload.answer(ANSWER);
			})));
		}

		assertAwaitingUnclaimed(photoId);
		assertEquals(before, rowsOf(draft.listingId()));
		assertEquals(List.of(), storedKeys(photoId));
	}

	/** S12-AC-13: the same for a removal; the received photo stays in the revision. */
	@Test
	void removeBehindReassignment_formerSale_notFoundNothingWritten() throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		String photoId = insertPhotos(draft.listingId(), 1, sale.userId(), "RECEIVED", 1).getFirst();
		List<List<Map<String, Object>>> before = rowsOf(draft.listingId());

		assertCode(404, "NOT_FOUND",
				answerOf(behindReassignment(draft, () -> removePhoto(sale, draft.listingId(), "1", photoId))));

		assertEquals(before, rowsOf(draft.listingId()));
	}

	/** S12-AC-13, listing-publish US-9 AC-3: the agreement ended while the create waited; its Sale reads "archived". */
	@Test
	void createBehindAgreementEnd_sale_409Archived() throws Exception {
		ListingRevisionApiTestBase.Drafting draft = photoDraft();
		List<List<Map<String, Object>>> before = rowsOf(draft.listingId());
		Future<Result> create;
		try (Hold row = holdListing(draft.listingId())) {
			create = started(() -> createPhoto(sale, draft.listingId(), "1", photoBody(sale.userId(), PHOTO)));
			awaitWaiters(1);
			Result ended = terminate(sale, draft.chain().agreementId(), ownerWithdrew());
			assertEquals(204, ended.status(), ended.rawBody());
		}

		assertCode(409, "LISTING_ARCHIVED", answerOf(create));
		assertEquals(before, rowsOf(draft.listingId()));
	}

	/**
	 * The command while the listing's row is held: once it is seen waiting, the leader gives the lead to another Sale,
	 * and that is committed before the row is let go.
	 */
	private <T> Future<T> behindReassignment(ListingRevisionApiTestBase.Drafting draft, Callable<T> command)
			throws Exception {
		try (Hold row = holdListing(draft.listingId())) {
			Future<T> answer = started(command);
			awaitWaiters(1);
			fixture.checklists().reassign(leader, draft.chain().leadId(), otherSale);
			return answer;
		}
	}

	/** The listing's photo, membership, job and history rows as stored. */
	private List<List<Map<String, Object>>> rowsOf(String listingId) {
		return List.of(jdbc.queryForList("select * from listing_photos where listing_id = ? order by id", listingId),
				jdbc.queryForList("select * from listing_revision_photos where listing_id = ? order by photo_id", listingId),
				jdbc.queryForList("select j.* from listing_photo_jobs j join listing_photos p on p.id = j.photo_id"
						+ " where p.listing_id = ? order by j.photo_id", listingId),
				jdbc.queryForList("select * from listing_history where listing_id = ? order by id", listingId));
	}

	/** The listing's row held as the photo commands and the submission lock it. */
	private Hold holdListing(String listingId) throws Exception {
		return new Hold("select 1 from listings where id = ? for update", listingId);
	}

	/**
	 * The command while the listing's row is held: once it is seen waiting, the holder deletes the listing, children
	 * first, and commits.
	 */
	private <T> Future<T> behindDeletion(String listingId, Callable<T> command) throws Exception {
		try (Hold row = holdListing(listingId).beforeCommit(() -> deleteListing(listingId))) {
			Future<T> answer = started(command);
			awaitWaiters(1);
			return answer;
		}
	}

	private void deleteListing(String listingId) {
		jdbc.update("delete from listing_history where listing_id = ?", listingId);
		jdbc.update("delete from listing_revisions where listing_id = ?", listingId);
		jdbc.update("delete from listings where id = ?", listingId);
	}

	private <T> Future<T> started(Callable<T> command) {
		return executor.submit(command);
	}

	private static <T> T answerOf(Future<T> answer) throws Exception {
		return answer.get(60, TimeUnit.SECONDS);
	}

	private String revisionStatus(String listingId) {
		return jdbc.queryForObject("select status from listing_revisions where listing_id = ? and revision_no = 1",
				String.class, listingId);
	}
}
