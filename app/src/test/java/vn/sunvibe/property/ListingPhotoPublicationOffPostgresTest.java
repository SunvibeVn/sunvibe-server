package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

import vn.sunvibe.media.common.VariantKind;

/**
 * Photo publication switched off while the public store stays configured (listing-publish BR-5; E06-S14 spec 3.7, 5.10,
 * 5.11; ADR-013 amendment, point 7; S14-AC-15): no photo becomes public, and the sweep takes away the copies that were
 * made before, also of a listing the listing job has stored no fingerprint of. In a context of its own, whose two limits
 * of a command's lock waits are short. Needs Docker.
 */
@TestPropertySource(properties = {"app.listing.public-media.publication-enabled=false", "app.command.lock-wait=3s",
		"app.command.bound=7s"})
@ExtendWith(OutputCaptureExtension.class)
class ListingPhotoPublicationOffPostgresTest extends ListingPhotoCopyApiTestBase {

	@Override
	String phonePrefix() {
		return "0383";
	}

	@Test
	void publicationOff_copyWithoutFingerprint_removed() throws Exception {
		PhotoListing listing = liveWithPhotos("BEDROOM");
		String imageId = copyFromBefore(listing, 'a');
		assertEquals(List.of(200, 200), statuses(imageId));
		assertEquals(0, count("select count(*) from listing_public_fingerprints where listing_id = ?",
				listing.listingId()));
		assertEquals(List.of(), shownImages(listing.listingId()));

		photoSweep.sweep();
		assertEquals(List.of("REMOVING"), copyStates(listing.photo(0)));
		deliverRemovals();

		assertEquals(List.of("GONE"), copyStates(listing.photo(0)));
		assertEquals(List.of(404, 404), statuses(imageId));
		assertEquals(0, count("select count(*) from listing_publication_photos where listing_id = ?",
				listing.listingId()));
	}

	@Test
	void publicationOff_signal_noAttempt() throws Exception {
		PhotoListing listing = liveWithPhotos("BEDROOM", "EXTERIOR");

		copySignals.converge(listing.listingId());

		assertEquals(List.of(), copyRows(listing.listingId()));
		assertFalse(photoCopies.copyNext());
		assertEquals(200, publicRead(listing.listingId()).status());
	}

	/**
	 * S14-AC-21: a listing that another transaction holds keeps its copy until the next sweep, and the one after it in the
	 * order of the sweep does not wait for that.
	 */
	@Test
	void sweep_rowHeldElsewhere_othersConvergedThenIt(CapturedOutput output) throws Exception {
		PhotoListing held = liveWithPhotos("BEDROOM");
		String heldImage = copyFromBefore(held, 'b');
		PhotoListing other = liveWithPhotos("BEDROOM");
		copyFromBefore(other, 'c');
		assertTrue(held.listingId().compareTo(other.listingId()) < 0, "the held listing is not the first one");
		int logged = output.getAll().length();

		try (Hold row = new Hold(ListingLockWaits.LISTING, held.listingId())) {
			resultOf(executor.submit(photoSweep::sweep));

			assertEquals(List.of("LIVE"), copyStates(held.photo(0)));
			assertEquals(List.of(200, 200), statuses(heldImage));
			assertEquals(List.of("REMOVING"), copyStates(other.photo(0)));
			assertTrue(output.getAll().substring(logged).contains("LISTING_PUBLIC_PHOTO_SWEEP_LISTINGS_BUSY count=1"));
		}

		photoSweep.sweep();
		assertEquals(List.of("REMOVING"), copyStates(held.photo(0)));
		assertEquals(List.of(404, 404), statuses(heldImage));
	}

	/** The first photo's copy as publication left it before it was switched off: live, its place and its two files. */
	private String copyFromBefore(PhotoListing listing, char digit) throws Exception {
		String imageId = String.valueOf(digit).repeat(32);
		Instant liveAt = now().minusSeconds(3_600);
		jdbc.update("insert into listing_photo_copies (image_id, photo_id, listing_id, state, attempt_no, due_at,"
				+ " lease_token, lease_until, live_at, created_at) values (?, ?, ?, 'LIVE', 1, ?, ?, ?, ?, ?)", imageId,
				listing.photo(0), listing.listingId(), Timestamp.from(liveAt), newKey(),
				Timestamp.from(liveAt.plusSeconds(120)), Timestamp.from(liveAt), Timestamp.from(liveAt));
		jdbc.update("insert into listing_publication_photos (listing_id, image_id, position, is_cover, captured_on,"
				+ " preview_width, preview_height, thumbnail_width, thumbnail_height) values (?, ?, 1, true, ?, 40, 30, 40,"
				+ " 30)", listing.listingId(), imageId, Date.valueOf(today()));
		Path folder = Files.createDirectories(publicFolder().resolve(imageId));
		for (Map.Entry<Integer, VariantKind> file : Map.of(PREVIEW, VariantKind.PREVIEW, THUMBNAIL,
				VariantKind.THUMBNAIL).entrySet()) {
			Files.write(folder.resolve(file.getKey() + ".jpg"), variantBytes(listing.photo(0), file.getValue()));
		}
		return imageId;
	}
}
