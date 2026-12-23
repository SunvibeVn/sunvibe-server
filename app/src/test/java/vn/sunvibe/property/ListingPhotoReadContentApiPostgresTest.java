package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.listing.core.application.service.ListingPhotoReadService;
import vn.sunvibe.media.common.VariantKind;

/**
 * The staff read of a photo's images (ADR-011 decision 2; listing BR-5, listing-publish BR-5; E06-S13 spec 4.2;
 * S13-AC-7, S13-AC-8), over HTTP on PostgreSQL. It asserts the code of each refusal itself: the check of every answer
 * against the contract leaves this path out, since its answer is bytes. Needs Docker.
 */
class ListingPhotoReadContentApiPostgresTest extends ListingPhotoApiTestBase {

	private final Logger logger = (Logger) LoggerFactory.getLogger(ListingPhotoReadService.class);
	private final ListAppender<ILoggingEvent> log = new ListAppender<>();

	@Override
	String phonePrefix() {
		return "0830";
	}

	@BeforeEach
	void captureLog() {
		log.list.clear();
		log.start();
		logger.addAppender(log);
	}

	@AfterEach
	void releaseLog() {
		logger.detachAppender(log);
	}

	@Test
	void content_eachReaderRole_bytesAndHeaders() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);

		for (TestUser reader : List.of(sale, leader, manager, admin, reviewer)) {
			for (VariantKind kind : VariantKind.values()) {
				HttpResponse<byte[]> answer = assertImage(reader, listingId, photoId, kind);

				assertHeader("image/jpeg", "Content-Type", answer);
				assertHeader(String.valueOf(variantBytes(photoId, kind).length), "Content-Length", answer);
				assertHeader("no-store", "Cache-Control", answer);
				assertHeader("nosniff", "X-Content-Type-Options", answer);
				assertHeader("default-src 'none'; sandbox", "Content-Security-Policy", answer);
				assertHeader("same-site", "Cross-Origin-Resource-Policy", answer);
				assertHeader("inline; filename=\"photo-" + photoId + ".jpg\"", "Content-Disposition", answer);
				assertEquals(List.of(), answer.headers().allValues("Accept-Ranges"));
			}
		}
	}

	/** The role is asked before the ids: the same answer for a photo there is and for one there is not. */
	@Test
	void content_noTokenOrOtherRole_401Or403Closed() throws Exception {
		String listingId = photoDraft().listingId();
		String path = imagePath(listingId, readyPhoto(listingId), "thumbnail");

		for (String asked : List.of(path, imagePath(UNKNOWN, UNKNOWN, "thumbnail"))) {
			assertClosed(401, "UNAUTHORIZED", refusedImage(null, asked));
			assertClosed(403, "FORBIDDEN", refusedImage(customer, asked));
		}
		assertEquals(List.of(), photoStore.imageReads());
	}

	/** listing BR-5, BR-16: whatever is not the caller's to see answers as what does not exist. */
	@Test
	void content_outOfScopeOtherListingOrRemoved_oneNotFoundClosed() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		String removed = readyPhoto(listingId);
		assertEquals(204, removePhoto(sale, listingId, "1", removed).status());
		String otherListingId = photoDraft().listingId();
		String elsewhere = readyPhoto(otherListingId);

		RawAnswer unknown = refusedImage(sale, imagePath(UNKNOWN, photoId, "full"));
		List<RawAnswer> answers = List.of(unknown,
				refusedImage(otherSale, imagePath(listingId, photoId, "full")),
				refusedImage(sale, imagePath(listingId, elsewhere, "full")),
				refusedImage(reviewer, imagePath(listingId, elsewhere, "full")),
				refusedImage(sale, imagePath(listingId, removed, "full")),
				refusedImage(sale, imagePath(listingId, UNKNOWN, "full")));

		for (RawAnswer answer : answers) {
			assertClosed(404, "NOT_FOUND", answer);
			assertEquals(unknown.body().path("message"), answer.body().path("message"));
			assertEquals(List.of(), answer.fields(), answer.toString());
		}
		assertEquals(List.of(), photoStore.imageReads());
		assertImage(sale, listingId, photoId, VariantKind.FULL);
	}

	/** Spec 4.2 rows 3 to 5: the form of the ids, then the variant's word, then whether there is such a photo. */
	@Test
	void content_malformedIdThenVariant_404Then400() throws Exception {
		assertCode(404, "NOT_FOUND", api.get(sale, imagePath("not-an-id", UNKNOWN, "original")));
		assertCode(404, "NOT_FOUND", api.get(sale, imagePath(UNKNOWN, "not-an-id", "original")));
		for (String word : List.of("original", "FULL", "source")) {
			assertValidation(api.get(sale, imagePath(UNKNOWN, UNKNOWN, word)), "variant", null);
		}
		assertCode(404, "NOT_FOUND", api.get(sale, imagePath(UNKNOWN, UNKNOWN, "full")));
	}

	@Test
	void content_notReady_409() throws Exception {
		String listingId = photoDraft().listingId();
		List<String> notReady = List.of(recorded(listingId),
				insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst(),
				finishedPhoto(listingId, "REJECTED", "UNREADABLE"), finishedPhoto(listingId, "FAILED", null));

		for (String photoId : notReady) {
			Result answer = api.get(sale, imagePath(listingId, photoId, "thumbnail"));
			assertCode(409, "MEDIA_NOT_AVAILABLE", answer);
			assertEntries(List.of(), answer);
		}
		assertEquals(List.of(), photoStore.imageReads());
	}

	@Test
	void content_range_wholeVariant() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);

		HttpResponse<byte[]> answer = image(sale, imagePath(listingId, photoId, "full"), "Range", "bytes=0-9");

		assertEquals(200, answer.statusCode());
		assertEquals(variantBytes(photoId, VariantKind.FULL).length, answer.body().length);
		assertEquals(List.of(), answer.headers().allValues("Content-Range"));
		assertEquals(List.of(), answer.headers().allValues("Accept-Ranges"));
	}

	@Test
	void content_head_405WithAllow() throws Exception {
		String listingId = photoDraft().listingId();
		HttpRequest head = api.request(sale, imagePath(listingId, readyPhoto(listingId), "full"))
				.method("HEAD", HttpRequest.BodyPublishers.noBody()).build();

		Result answer = api.send(head);

		assertEquals(405, answer.status());
		assertEquals("GET", answer.header("Allow"));
		assertEquals(List.of(), photoStore.imageReads());
	}

	@Test
	void content_storeDown_503() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		photoStore.failNextOpen();

		Result answer = api.get(sale, imagePath(listingId, photoId, "preview"));

		assertCode(503, "MEDIA_STORE_UNAVAILABLE", answer);
		assertEquals("10", answer.header("Retry-After"));
		assertEntries(List.of(), answer);
		assertImage(sale, listingId, photoId, VariantKind.PREVIEW);
	}

	/** A copy the store has lost: one line for whoever looks after it, without the key. */
	@Test
	void content_objectMissing_409() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		List<String> full = storedKeys(photoId).stream().filter(file -> file.endsWith("FULL")).toList();
		assertEquals(1, full.size());
		Files.delete(Path.of(full.getFirst()));

		Result answer = api.get(sale, imagePath(listingId, photoId, "full"));

		assertCode(409, "MEDIA_NOT_AVAILABLE", answer);
		assertEquals(1, log.list.size(), log.list.toString());
		assertEquals(Level.ERROR, log.list.getFirst().getLevel());
		String line = log.list.getFirst().getFormattedMessage();
		assertTrue(line.contains(photoId), line);
		assertFalse(line.contains(photoId + "/"), line);
		assertImage(sale, listingId, photoId, VariantKind.PREVIEW);
	}

	/** S13-AC-8: six reads of one user run; another user is served meanwhile, and the user again once they ended. */
	@Test
	void content_seventhAtOnce_429() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		String path = imagePath(listingId, photoId, "preview");
		ReadGate gate = photoStore.holdNextReads(6);
		List<Future<HttpResponse<byte[]>>> running = new ArrayList<>();
		for (int number = 0; number < 6; number++) {
			running.add(executor.submit(() -> image(sale, path)));
		}
		gate.awaitAllHeld();

		Result seventh = api.get(sale, path);

		assertCode(429, "RATE_LIMITED", seventh);
		assertEntries(List.of("concurrency"), seventh);
		assertEquals("2", seventh.header("Retry-After"));
		assertEquals(6, photoStore.imageReads().stream().filter(read -> read.at().equals("open")).count(),
				"refused before the store is asked");
		assertImage(leader, listingId, photoId, VariantKind.PREVIEW);
		gate.release();
		for (Future<HttpResponse<byte[]>> read : running) {
			assertEquals(200, read.get(30, TimeUnit.SECONDS).statusCode());
		}
		assertImage(sale, listingId, photoId, VariantKind.PREVIEW);
	}

	/** S13-AC-8: counted per user and image; the first refusal of the hour leaves the only line. */
	@Test
	void content_budgetUsed_429OneLogLine() throws Exception {
		String listingId = photoDraft().listingId();
		String photoId = readyPhoto(listingId);
		Instant hour = now().truncatedTo(ChronoUnit.HOURS);
		for (Instant start : List.of(hour, hour.plus(1, ChronoUnit.HOURS))) {
			jdbc.update("insert into listing_photo_read_counts (user_id, hour_start, kind, reads)"
					+ " values (?, ?, 'PREVIEW', 1200) on conflict (user_id, hour_start, kind)"
					+ " do update set reads = 1200, refused_at = null", sale.userId(), Timestamp.from(start));
		}
		try {
			for (int refusal = 0; refusal < 2; refusal++) {
				Result answer = api.get(sale, imagePath(listingId, photoId, "preview"));

				assertCode(429, "RATE_LIMITED", answer);
				assertEntries(List.of("budget"), answer);
				long wait = Long.parseLong(answer.header("Retry-After"));
				assertTrue(wait >= 1 && wait <= 3_600, "Retry-After " + wait);
			}
			assertEquals(List.of(), photoStore.imageReads());
			assertEquals(1, log.list.size(), log.list.toString());
			assertEquals(Level.WARN, log.list.getFirst().getLevel());
			assertTrue(log.list.getFirst().getFormattedMessage().contains(sale.userId()));

			assertImage(sale, listingId, photoId, VariantKind.THUMBNAIL);
			assertImage(reviewer, listingId, photoId, VariantKind.PREVIEW);
		} finally {
			jdbc.update("delete from listing_photo_read_counts where user_id = ?", sale.userId());
		}
	}

	/** S13-AC-4: a copy names the same photo, and the revision it was copied from keeps it readable. */
	@Test
	void content_photoOfACopy_readable() throws Exception {
		String listingId = returnedListing();
		String photoId = shownPhotos(listingId).getFirst().replace(" cover", "");

		copied(listingId);

		assertEquals(List.of(photoId + " cover"), shownPhotos(listingId, "2"));
		assertImage(sale, listingId, photoId, VariantKind.FULL);
		assertEquals(204, removePhoto(sale, listingId, "2", photoId).status());
		assertImage(sale, listingId, photoId, VariantKind.FULL);
	}

	/** listing-publish BR-5: a marked photo is not used again; the history still shows it. */
	@Test
	void content_marked_stillReadable() throws Exception {
		String listingId = returnedListing();
		String photoId = shownPhotos(listingId).getFirst().replace(" cover", "");
		bar(photoId, reviewer.userId());

		for (TestUser reader : List.of(sale, reviewer)) {
			assertImage(reader, listingId, photoId, VariantKind.THUMBNAIL);
		}
	}

	/** A listing whose revision 1, with one photo as its cover, the reviewer returned. */
	private String returnedListing() throws Exception {
		String listingId = photoDraft().listingId();
		chooseCover(listingId, 1, readyPhoto(listingId));
		completeAndSubmit(listingId);
		Result returned = decide(reviewer, listingId, "1", ListingReviewApiTestBase.returnBody(dataVersion(listingId),
				List.of("TEXT_RULE_VIOLATION"), ListingReviewApiTestBase.NOTE));
		assertEquals(200, returned.status(), returned.rawBody());
		return listingId;
	}

	/** The header once, with exactly this value. */
	private static void assertHeader(String expected, String name, HttpResponse<byte[]> answer) {
		assertEquals(List.of(expected), answer.headers().allValues(name), name);
	}
}
