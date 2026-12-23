package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.github.f4b6a3.ulid.UlidCreator;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.listing.core.application.shared.external.media.OpenedPhotoVariant;
import vn.sunvibe.listing.core.application.shared.external.media.PhotoStoreUnavailableException;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.survey.MediaTestStoreReset;

/**
 * What the photo API tests of listing-publish E06-S11 share (plan E06S11-P5): {@link ListingApiTestBase} (unchanged) with
 * uploads on, a local store and spool in a new folder of this test JVM and three body slots; the photo store behind a
 * double that is inert unless a test holds or fails a put; the photo calls over HTTP, and the content upload over a raw
 * socket, so a test sees an answer given before the body is sent; and the fixtures, each a call over HTTP or an SQL
 * write with the JVM's time (testing.md). The two photo tables go with their listing (cascade). Every photo HTTP and
 * race class extends this base, so they share one Spring context. Needs Docker.
 */
@Import(ListingPhotoApiTestBase.StoreDouble.class)
abstract class ListingPhotoApiTestBase extends ListingApiTestBase {

	/** The bytes of a photo a test sends or a fixture stands for. */
	static final byte[] PHOTO = bytes(1_000, 11);
	/** The bodies this context's instance takes at once: one Sale's three uploads fill it (plan E06S11-P5). */
	static final int BODY_SLOTS = 3;
	/** Above what Tomcat reads to its end (2 MiB) and inside the upload's limit. */
	static final long LARGE_LENGTH = 20_000_000L;

	private static final Path FOLDER = folder();
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final Map<String, String> sqlListings = new LinkedHashMap<>();

	@Autowired
	GatedPhotoStore photoStore;

	@DynamicPropertySource
	static void listingMedia(DynamicPropertyRegistry registry) {
		registry.add("app.listing.media.upload-enabled", () -> true);
		registry.add("app.listing.media.store", () -> "local");
		registry.add("app.listing.media.local.root", () -> FOLDER.resolve("store").toString());
		registry.add("app.listing.media.spool-dir", () -> FOLDER.resolve("spool").toString());
		registry.add("app.listing.media.bodies-per-instance", () -> BODY_SLOTS);
	}

	/** The migration leaves the intake paused, and a test may have paused it. */
	@BeforeEach
	void openPhotoIntake() {
		ListingPhotoHealthFixture.open(jdbc);
	}

	/** Lets every held put go, so no upload of one test runs in the next. */
	@AfterEach
	void resetPhotoStore() {
		photoStore.reset();
	}

	/** The listings and units {@link #otherListingOfProperty} wrote; the photos of a listing go with it. */
	@AfterEach
	void deleteSqlListings() {
		sqlListings.forEach((listingId, unitId) -> {
			jdbc.update("delete from listing_revisions where listing_id = ?", listingId);
			jdbc.update("delete from listings where id = ?", listingId);
			jdbc.update("delete from units where id = ?", unitId);
		});
		sqlListings.clear();
	}

	// ==================== the photo calls over HTTP ====================

	static String photosPath(String listingId, String revisionNo) {
		return LISTINGS + "/" + listingId + "/revisions/" + revisionNo + "/photos";
	}

	static String contentPath(String listingId, String photoId) {
		return LISTINGS + "/" + listingId + "/photos/" + photoId + "/content";
	}

	static String imagePath(String listingId, String photoId, String variant) {
		return contentPath(listingId, photoId) + "/" + variant;
	}

	/** The answer to the read of an image, its bytes as they came; with these headers beside the token. */
	HttpResponse<byte[]> image(TestUser caller, String imagePath, String... headers) throws Exception {
		HttpRequest.Builder request = api.request(caller, imagePath).GET();
		if (headers.length > 0) {
			request.headers(headers);
		}
		return api.http().send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	/** The caller reads the image of a {@link #readyPhoto}: 200 and exactly its bytes; the answer. */
	HttpResponse<byte[]> assertImage(TestUser caller, String listingId, String photoId, VariantKind kind)
			throws Exception {
		HttpResponse<byte[]> answer = image(caller, imagePath(listingId, photoId, kind.name().toLowerCase(Locale.ROOT)));
		assertEquals(200, answer.statusCode(), caller + " " + kind);
		assertArrayEquals(variantBytes(photoId, kind), answer.body(), caller + " " + kind);
		return answer;
	}

	/** A refused read of an image on a connection of its own, which shows whether the server closes it. */
	RawAnswer refusedImage(TestUser caller, String imagePath) throws IOException {
		String token = caller == null ? "" : "Authorization: Bearer " + caller.secret() + "\r\n";
		try (RawPhotoUpload read = new RawPhotoUpload(new Socket("localhost", port()))) {
			return read.send(("GET " + imagePath + " HTTP/1.1\r\nHost: localhost\r\n" + token + "\r\n")
					.getBytes(StandardCharsets.US_ASCII)).answer(30_000);
		}
	}

	Result createPhoto(TestUser caller, String listingId, String revisionNo, Object body) throws Exception {
		return api.post(caller, photosPath(listingId, revisionNo), body);
	}

	Result removePhoto(TestUser caller, String listingId, String revisionNo, String photoId) throws Exception {
		return api.delete(caller, photosPath(listingId, revisionNo) + "/" + photoId);
	}

	Result readPhotos(TestUser caller, String listingId, String revisionNo) throws Exception {
		return api.get(caller, photosPath(listingId, revisionNo));
	}

	Result photographers(TestUser caller, String listingId) throws Exception {
		return api.get(caller, LISTINGS + "/" + listingId + "/photographers");
	}

	Result arrangePhotos(TestUser caller, String listingId, String revisionNo, Object body) throws Exception {
		return api.put(caller, photosPath(listingId, revisionNo) + "/arrangement", body);
	}

	/** Both properties of an arrangement; a null cover is none yet. */
	static Map<String, Object> arrangementBody(List<String> photoIds, String coverPhotoIdOrNull) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("photoIds", photoIds);
		body.put("coverPhotoId", coverPhotoIdOrNull);
		return body;
	}

	/** The arrangement of revision 1 by the assigned Sale, which must answer 204. */
	void arranged(String listingId, List<String> photoIds, String coverPhotoIdOrNull) throws Exception {
		Result answer = arrangePhotos(sale, listingId, "1", arrangementBody(photoIds, coverPhotoIdOrNull));
		assertEquals(204, answer.status(), answer.rawBody());
	}

	/** The copy of the revision into a new Draft by the assigned Sale, on the data version stored now. */
	Result copyRevision(String listingId, String revisionNo) throws Exception {
		return api.post(sale, LISTINGS + "/" + listingId + "/revisions/" + revisionNo + "/copies",
				Map.of("dataVersion", dataVersion(listingId)));
	}

	/** {@link #copyRevision} of revision 1, which must answer 201 with Draft 2. */
	void copied(String listingId) throws Exception {
		Result answer = copyRevision(listingId, "1");
		assertEquals(201, answer.status(), answer.rawBody());
		assertEquals("2 DRAFT", answer.body().path("revisionNo").asString() + " " + answer.body().path("status").asString());
	}

	/** {@link #shownPhotos(String, String)} of revision 1. */
	List<String> shownPhotos(String listingId) throws Exception {
		return shownPhotos(listingId, "1");
	}

	/** The photos of the revision as the assigned Sale's list shows them, in its order: "id", or "id cover". */
	List<String> shownPhotos(String listingId, String revisionNo) throws Exception {
		Result answer = readPhotos(sale, listingId, revisionNo);
		assertEquals(200, answer.status(), answer.rawBody());
		List<String> shown = new ArrayList<>();
		answer.body().path("photos").forEach(photo -> shown.add(photo.path("photoId").asString()
				+ (photo.path("cover").asBoolean() ? " cover" : "")));
		return shown;
	}

	Result decide(TestUser caller, String listingId, String revisionNo, Object body) throws Exception {
		return api.post(caller, LISTINGS + "/" + listingId + "/revisions/" + revisionNo + "/decision", body);
	}

	/** Every property of a valid create: a bedroom photo taken today by the photographer, with these bytes to come. */
	static Map<String, Object> photoBody(String photographerId, byte[] bytes) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("uploadKey", newKey());
		body.put("photographerId", photographerId);
		body.put("capturedOn", today().toString());
		body.put("spaceLabel", "BEDROOM");
		body.put("caption", null);
		body.put("takenAtUnit", true);
		body.put("unitUnoccupied", true);
		body.put("takenWhilePermitted", true);
		body.put("sizeBytes", bytes.length);
		body.put("contentSha256", sha256(bytes));
		return body;
	}

	/** {@link #photoBody} of {@link #PHOTO} with one property changed. */
	Map<String, Object> photoBodyWith(String property, Object value) {
		Map<String, Object> body = photoBody(sale.userId(), PHOTO);
		body.put(property, value);
		return body;
	}

	/** A photo of revision 1 recorded by the assigned Sale, with {@link #PHOTO} to come; its id. */
	String recorded(String listingId) throws Exception {
		return recorded(listingId, photoBody(sale.userId(), PHOTO));
	}

	String recorded(String listingId, Map<String, Object> body) throws Exception {
		Result answer = createPhoto(sale, listingId, "1", body);
		assertEquals(201, answer.status(), answer.rawBody());
		return answer.body().path("photoId").asString();
	}

	static String newKey() {
		return UlidCreator.getMonotonicUlid().toString();
	}

	/** Deterministic bytes of the length, different per seed. */
	static byte[] bytes(int length, int seed) {
		byte[] bytes = new byte[length];
		new Random(seed).nextBytes(bytes);
		return bytes;
	}

	static String sha256(byte[] bytes) {
		return HexFormat.of().formatHex(hash(bytes));
	}

	/** RFC 9530: {@code sha-256=:<base64>:}. */
	static String digest(byte[] bytes) {
		return "sha-256=:" + Base64.getEncoder().encodeToString(hash(bytes)) + ":";
	}

	private static byte[] hash(byte[] bytes) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(bytes);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Exactly these entries, in this order. */
	static void assertEntries(List<String> fields, Result answer) {
		assertEquals(fields, ListingRevisionApiTestBase.fields(answer), answer.rawBody());
	}

	// ==================== the content upload over a raw socket (spec 7.1) ====================

	int port() {
		return api.uri("/").getPort();
	}

	/** The head of a content upload, its body still to send; without a token when no caller is given. */
	static RawPhotoUpload openPhotoUpload(int port, TestUser caller, String listingId, String photoId, long length,
			String digest) throws IOException {
		return openPhotoUpload(port, caller, listingId, photoId, List.of("Content-Type: application/octet-stream",
				"Content-Length: " + length, "Content-Digest: " + digest));
	}

	/** The head of a content upload with exactly these header lines beside the host and the token. */
	static RawPhotoUpload openPhotoUpload(int port, TestUser caller, String listingId, String photoId,
			List<String> headers) throws IOException {
		List<String> lines = new ArrayList<>();
		lines.add("PUT " + contentPath(listingId, photoId) + " HTTP/1.1");
		lines.add("Host: localhost");
		if (caller != null) {
			lines.add("Authorization: Bearer " + caller.secret());
		}
		lines.addAll(headers);
		Socket socket = new Socket("localhost", port);
		RawPhotoUpload upload = new RawPhotoUpload(socket);
		upload.send((String.join("\r\n", lines) + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
		return upload;
	}

	/** The head of the assigned Sale's upload of {@link #PHOTO}, as it was recorded; no body byte is sent. */
	RawPhotoUpload announced(String listingId, String photoId) throws IOException {
		return openPhotoUpload(port(), sale, listingId, photoId, PHOTO.length, digest(PHOTO));
	}

	/** The assigned Sale's whole upload of {@link #PHOTO}, on its way; the answer is still to read. */
	RawPhotoUpload sent(String listingId, String photoId) throws IOException {
		return announced(listingId, photoId).send(PHOTO);
	}

	/** The answer to the assigned Sale's whole upload of {@link #PHOTO}. */
	RawAnswer uploaded(String listingId, String photoId) throws IOException {
		try (RawPhotoUpload upload = sent(listingId, photoId)) {
			return upload.answer(30_000);
		}
	}

	/** 202, and the photo RECEIVED. */
	static void assertReceived(RawAnswer answer) {
		assertEquals(202, answer.status(), answer.toString());
		assertEquals("RECEIVED", answer.body().path("status").asString(), answer.toString());
	}

	static void assertCode(int status, String code, RawAnswer answer) {
		assertEquals(status, answer.status(), answer.toString());
		assertEquals(code, answer.body().path("code").asString(), answer.toString());
	}

	/** The refusal of an upload whose body is not read: its code, and the connection closed after it. */
	static void assertClosed(int status, String code, RawAnswer answer) {
		assertCode(status, code, answer);
		assertEquals("close", answer.header("connection"), answer.toString());
	}

	/** {@link #assertClosed} with exactly one entry on the field. */
	static void assertClosed(int status, String code, String field, RawAnswer answer) {
		assertClosed(status, code, answer);
		assertEquals(List.of(field), answer.fields(), answer.toString());
	}

	/** An answer read from a raw socket: status 0 when none came in time, so the server still waits for the body. */
	record RawAnswer(int status, Map<String, String> headers, JsonNode body, String text) {

		String header(String lowerCaseName) {
			return headers.get(lowerCaseName);
		}

		/** The entries' fields of an error body, in order. */
		List<String> fields() {
			List<String> fields = new ArrayList<>();
			body.path("errors").forEach(entry -> fields.add(entry.path("field").asString()));
			return fields;
		}

		@Override
		public String toString() {
			return status == 0 ? "no answer: the server waits for the body" : status + " " + headers + " " + text;
		}
	}

	/** An upload in flight on its own connection (after {@code MediaApiTestSupport.RawUpload} of the survey tests). */
	static final class RawPhotoUpload implements AutoCloseable {

		private final Socket socket;

		private RawPhotoUpload(Socket socket) {
			this.socket = socket;
		}

		RawPhotoUpload send(byte[] bytes) throws IOException {
			socket.getOutputStream().write(bytes);
			socket.getOutputStream().flush();
			return this;
		}

		/** Ends the request body here, while the answer can still be read. */
		RawPhotoUpload halfClose() throws IOException {
			socket.shutdownOutput();
			return this;
		}

		/** The whole answer; status 0 when nothing came in time. */
		RawAnswer answer(int timeoutMillis) throws IOException {
			socket.setSoTimeout(timeoutMillis);
			InputStream in = socket.getInputStream();
			int status = 0;
			Map<String, String> headers = new LinkedHashMap<>();
			try {
				String statusLine = line(in);
				if (statusLine.isEmpty()) {
					return new RawAnswer(0, headers, JSON.missingNode(), "");
				}
				status = Integer.parseInt(statusLine.split(" ")[1]);
				for (String line = line(in); !line.isEmpty(); line = line(in)) {
					int colon = line.indexOf(':');
					headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
				}
				String text = new String(body(in, headers), StandardCharsets.UTF_8);
				return new RawAnswer(status, headers, text.isBlank() ? JSON.missingNode() : JSON.readTree(text), text);
			} catch (SocketTimeoutException e) {
				return new RawAnswer(status, headers, JSON.missingNode(), "");
			}
		}

		/** The body as its headers frame it: by length, in chunks, or up to the end of the connection. */
		private static byte[] body(InputStream in, Map<String, String> headers) throws IOException {
			if (headers.containsKey("content-length")) {
				return in.readNBytes(Integer.parseInt(headers.get("content-length")));
			}
			if (!"chunked".equalsIgnoreCase(headers.get("transfer-encoding"))) {
				return in.readAllBytes();
			}
			ByteArrayOutputStream body = new ByteArrayOutputStream();
			for (int size = Integer.parseInt(line(in), 16); size > 0; size = Integer.parseInt(line(in), 16)) {
				body.write(in.readNBytes(size));
				line(in);
			}
			return body.toByteArray();
		}

		/** One line without its end; empty at an empty line and at the end of the connection. */
		private static String line(InputStream in) throws IOException {
			StringBuilder line = new StringBuilder();
			for (int next = in.read(); next != -1 && next != '\n'; next = in.read()) {
				if (next != '\r') {
					line.append((char) next);
				}
			}
			return line.toString();
		}

		@Override
		public void close() throws IOException {
			socket.close();
		}
	}

	// ==================== the listings a test works on ====================

	/** A listing of {@code sale} under an agreement in effect, interior photos allowed and exterior ones not: a Draft. */
	ListingRevisionApiTestBase.Drafting photoDraft() throws Exception {
		Chain chain = inEffect();
		return new ListingRevisionApiTestBase.Drafting(chain, newListing(sale, chain.agreementId()));
	}

	/**
	 * A listing with a Draft for a second unit of the chain's property, written by SQL (after
	 * {@code ListingArchiveApiTestBase}) under an agreement E05 does not know; its id. This base deletes the listing and
	 * the unit after the test.
	 */
	String otherListingOfProperty(Chain chain) {
		String listingId = ids.generateId();
		String unitId = unit(chain.propertyId(), "U" + listingId.substring(20), "AVAILABLE");
		Timestamp at = Timestamp.from(now());
		jdbc.update("insert into listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at, row_version) values (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?, 0)",
				listingId, ListingCode.draw(new SecureRandom()).value(), unitId, ids.generateId(), sale.userId(), at, at);
		jdbc.update("insert into listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at)"
				+ " values (?, ?, 1, 'DRAFT', ?, ?, ?)", ids.generateId(), listingId, sale.userId(), at, at);
		sqlListings.put(listingId, unitId);
		return listingId;
	}

	/** The listing's data version as stored. */
	long dataVersion(String listingId) {
		return jdbc.queryForObject("select row_version from listings where id = ?", Long.class, listingId);
	}

	/** Revision 1 with its content saved and the terms in effect captured: ready to submit, its photos aside. */
	void completeDraft(String listingId) throws Exception {
		String revision = LISTINGS + "/" + listingId + "/revisions/1";
		Result saved = api.put(sale, revision + "/content",
				ListingRevisionApiTestBase.completeContentBody(dataVersion(listingId)));
		assertEquals(200, saved.status(), saved.rawBody());
		Result captured = api.put(sale, revision + "/terms",
				Map.of("dataVersion", dataVersion(listingId), "source", "IN_EFFECT"));
		assertEquals(200, captured.status(), captured.rawBody());
	}

	/** The submission of revision 1 by the assigned Sale, on the data version stored now. */
	Result submit(String listingId) throws Exception {
		return api.post(sale, LISTINGS + "/" + listingId + "/revisions/1/submission",
				Map.of("dataVersion", dataVersion(listingId)));
	}

	void completeAndSubmit(String listingId) throws Exception {
		completeDraft(listingId);
		Result submitted = submit(listingId);
		assertEquals(200, submitted.status(), submitted.rawBody());
	}

	void archiveListing(String listingId) throws Exception {
		Result archived = api.post(sale, LISTINGS + "/" + listingId + "/archive",
				ListingArchiveApiTestBase.archiveBody(dataVersion(listingId), "OTHER", null));
		assertEquals(200, archived.status(), archived.rawBody());
	}

	/** The photo consent of the agreement's version, which E05 reads at each call; exterior only with interior. */
	void setPhotoConsent(Chain chain, Boolean interiorOrNull, boolean exterior) {
		assertEquals(1, jdbc.update("update brokerage_agreement_versions set photo_consent = ?,"
				+ " exterior_photo_consent = ? where agreement_id = ?", interiorOrNull, exterior, chain.agreementId()));
	}

	// ==================== photos written by SQL ====================

	/** Photos of {@link #PHOTO} in the revision, recorded now one after another, a bedroom each; their ids in order. */
	List<String> insertPhotos(String listingId, int revisionNo, String uploaderId, String status, int count) {
		boolean received = "RECEIVED".equals(status);
		Instant now = now();
		List<String> photoIds = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			String id = ids.generateId();
			Instant at = now.plus(i, ChronoUnit.MICROS);
			jdbc.update("insert into listing_photos (id, listing_id, uploaded_by, upload_key, photographer_id, captured_on,"
					+ " space_label, taken_at_unit, unit_unoccupied, taken_while_permitted, size_bytes, content_sha256,"
					+ " status, created_at, upload_deadline, received_at, quarantine_key)"
					+ " values (?, ?, ?, ?, ?, ?, 'BEDROOM', true, true, true, ?, ?, ?, ?, ?, ?, ?)", id, listingId,
					uploaderId, newKey(), uploaderId, Date.valueOf(today()), PHOTO.length, sha256(PHOTO), status,
					Timestamp.from(at), Timestamp.from(at.plus(60, ChronoUnit.MINUTES)),
					received ? Timestamp.from(at) : null, received ? id + "/" + newKey() : null);
			jdbc.update("insert into listing_revision_photos (listing_id, revision_no, photo_id, added_at)"
					+ " values (?, ?, ?, ?)", listingId, revisionNo, id, Timestamp.from(at));
			photoIds.add(id);
		}
		return photoIds;
	}

	/**
	 * {@link #insertPhotos} of one photo whose processing ended now with the status; its id. The time to start its upload
	 * is over, so only its bytes keep it in the revision.
	 */
	String finishedPhoto(String listingId, String status, String reasonOrNull) {
		String photoId = insertPhotos(listingId, 1, sale.userId(), "RECEIVED", 1).getFirst();
		assertEquals(1, jdbc.update("update listing_photos set status = ?, rejection_reason = ?, finished_at = ?"
				+ " where id = ?", status, reasonOrNull, Timestamp.from(now()), photoId));
		expire(photoId);
		return photoId;
	}

	/** {@link #finishedPhoto} READY with its three stored variants, {@link #variantBytes} each, and their rows; its id. */
	String readyPhoto(String listingId) throws IOException {
		String photoId = finishedPhoto(listingId, "READY", null);
		for (VariantKind kind : VariantKind.values()) {
			byte[] bytes = variantBytes(photoId, kind);
			Path object = FOLDER.resolve("store").resolve("media-bucket").resolve(PhotoObjectKeys.variant(photoId, 1, kind));
			Files.createDirectories(object.getParent());
			Files.write(object, bytes, StandardOpenOption.CREATE_NEW);
			jdbc.update("insert into listing_photo_variants (photo_id, variant, attempt, sha256, size_bytes, width, height,"
					+ " processor_version, created_at) values (?, ?, 1, ?, ?, 40, 30, 'fixture-1', ?)", photoId, kind.name(),
					sha256(bytes), bytes.length, Timestamp.from(now()));
		}
		return photoId;
	}

	/** What {@link #readyPhoto} stores of the photo as that variant: other bytes for each photo and each variant. */
	static byte[] variantBytes(String photoId, VariantKind kind) {
		return bytes(3_000 - 1_000 * kind.ordinal(), (photoId + kind).hashCode());
	}

	/** The photo becomes the only cover of the revision, as an arrangement would leave it. */
	void chooseCover(String listingId, int revisionNo, String photoId) {
		jdbc.update("update listing_revision_photos set is_cover = false where listing_id = ? and revision_no = ?"
				+ " and is_cover and removed_at is null", listingId, revisionNo);
		assertEquals(1, jdbc.update("update listing_revision_photos set is_cover = true where listing_id = ?"
				+ " and revision_no = ? and photo_id = ? and removed_at is null", listingId, revisionNo, photoId));
	}

	/** The user marked the photo a minute ago: it may not be used again (listing-publish BR-5). */
	void bar(String photoId, String userId) {
		setPhoto(photoId, "barred_at = ?, barred_by = ?", Timestamp.from(now().minusSeconds(60)), userId);
	}

	/** The photo's bytes arrived at that time. */
	void setReceivedAt(String photoId, Instant at) {
		setPhoto(photoId, "received_at = ?", Timestamp.from(at));
	}

	/** The time to start the photo's upload ended a minute ago. */
	void expire(String photoId) {
		setPhoto(photoId, "upload_deadline = ?", Timestamp.from(now().minusSeconds(60)));
	}

	/** A content upload holds the photo until that time. */
	void claim(String photoId, Instant until) {
		setPhoto(photoId, "claim_token = ?, claimed_until = ?", newKey(), Timestamp.from(until));
	}

	/** The claim the photo has ended a second ago; its token stays. */
	void endClaim(String photoId) {
		setPhoto(photoId, "claimed_until = ?", Timestamp.from(now().minusSeconds(1)));
	}

	void setUploader(String photoId, String userId) {
		setPhoto(photoId, "uploaded_by = ?", userId);
	}

	void setCapturedOn(String photoId, LocalDate date) {
		setPhoto(photoId, "captured_on = ?", Date.valueOf(date));
	}

	void setCaption(String photoId, String caption) {
		setPhoto(photoId, "caption = ?", caption);
	}

	void setCreatedAt(String photoId, Instant createdAt) {
		setPhoto(photoId, "created_at = ?", Timestamp.from(createdAt));
	}

	private void setPhoto(String photoId, String assignments, Object... values) {
		List<Object> arguments = new ArrayList<>(List.of(values));
		arguments.add(photoId);
		assertEquals(1, jdbc.update("update listing_photos set " + assignments + " where id = ?", arguments.toArray()));
	}

	// ==================== what a call wrote ====================

	Map<String, Object> photoRow(String photoId) {
		return jdbc.queryForMap("select * from listing_photos where id = ?", photoId);
	}

	Map<String, Object> membershipRow(String photoId) {
		return jdbc.queryForMap("select * from listing_revision_photos where photo_id = ?", photoId);
	}

	int photoCount(String listingId) {
		return count("select count(*) from listing_photos where listing_id = ?", listingId);
	}

	/** The photo waits for its bytes and nothing holds it. */
	void assertAwaitingUnclaimed(String photoId) {
		Map<String, Object> row = photoRow(photoId);
		assertEquals("AWAITING_CONTENT", row.get("status"));
		assertEquals(null, row.get("claim_token"));
		assertEquals(null, row.get("claimed_until"));
	}

	/** The listing's photo history as "action revision actor", oldest first. */
	List<String> photoHistory(String listingId) {
		return jdbc.queryForList("select action || ' ' || revision_no || ' ' || actor_user_id from listing_history"
				+ " where listing_id = ? and action like 'PHOTO%' order by occurred_at, id", String.class, listingId);
	}

	/** The keys of the photo's objects under the root of the listing's own store. */
	static List<String> storedKeys(String photoId) {
		return files(FOLDER.resolve("store")).stream().filter(file -> file.contains(photoId)).toList();
	}

	static byte[] storedBytes(String quarantineKey) throws IOException {
		return Files.readAllBytes(FOLDER.resolve("store").resolve("quarantine-bucket").resolve(quarantineKey));
	}

	/** The bodies left in the spool. */
	static List<String> spooledBodies() {
		return files(FOLDER.resolve("spool")).stream().filter(file -> file.endsWith(".part")).toList();
	}

	private static List<String> files(Path root) {
		if (!Files.isDirectory(root)) {
			return List.of();
		}
		try (Stream<Path> files = Files.walk(root)) {
			return files.filter(Files::isRegularFile).map(Path::toString).toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	/** Beside the survey test store, which is emptied at the start of each test JVM. */
	private static Path folder() {
		try {
			return Files.createTempDirectory(Files.createDirectories(MediaTestStoreReset.root()), "listing-photos-");
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	// ==================== the photo store behind its double (plan E06S11-P5) ====================

	@TestConfiguration(proxyBeanMethods = false)
	static class StoreDouble {

		@Bean
		@Primary
		GatedPhotoStore gatedPhotoStore(@Qualifier("listingPhotoStorePort") ListingPhotoStorePort real) {
			return new GatedPhotoStore(real);
		}
	}

	/**
	 * The listing's real store, whose puts a test may hold after their object is written, or fail before it, and whose
	 * opened images it may hold before their first byte, or fail to open. It records for each put whether a transaction was
	 * active on its thread, and for each image what was bound to the thread that opened it and that read its first byte.
	 */
	static final class GatedPhotoStore implements ListingPhotoStorePort {

		private final ListingPhotoStorePort real;
		private final Queue<PutGate> free = new ConcurrentLinkedQueue<>();
		private final List<PutGate> gates = new CopyOnWriteArrayList<>();
		private final List<Boolean> transactions = new CopyOnWriteArrayList<>();
		private final AtomicBoolean failNext = new AtomicBoolean();
		private final Queue<ReadGate> freeReads = new ConcurrentLinkedQueue<>();
		private final List<ReadGate> readGates = new CopyOnWriteArrayList<>();
		private final List<BoundToThread> imageReads = new CopyOnWriteArrayList<>();
		private final AtomicBoolean failNextOpen = new AtomicBoolean();

		private GatedPhotoStore(ListingPhotoStorePort real) {
			this.real = real;
		}

		/** The gate of the next put no gate holds yet. */
		PutGate holdNextPut() {
			PutGate gate = new PutGate();
			gates.add(gate);
			free.add(gate);
			return gate;
		}

		/** The next put fails as a store that is down does, nothing written. */
		void failNextPut() {
			failNext.set(true);
		}

		/** Per put since the last reset, whether a transaction was active. */
		List<Boolean> transactionActivePerPut() {
			return List.copyOf(transactions);
		}

		/** The gate of the next images opened, so many of them: each waits there before its first byte. */
		ReadGate holdNextReads(int count) {
			ReadGate gate = new ReadGate(count);
			readGates.add(gate);
			for (int number = 0; number < count; number++) {
				freeReads.add(gate);
			}
			return gate;
		}

		/** The next image does not open, as from a store that is down. */
		void failNextOpen() {
			failNextOpen.set(true);
		}

		/** Per image since the last reset, what its thread had bound at the open and at the first byte. */
		List<BoundToThread> imageReads() {
			return List.copyOf(imageReads);
		}

		void reset() {
			free.clear();
			gates.forEach(PutGate::release);
			gates.clear();
			failNext.set(false);
			transactions.clear();
			freeReads.clear();
			readGates.forEach(ReadGate::release);
			readGates.clear();
			failNextOpen.set(false);
			imageReads.clear();
		}

		@Override
		public String put(String photoId, String claimToken, InputStream content, long length) {
			transactions.add(TransactionSynchronizationManager.isActualTransactionActive());
			if (failNext.getAndSet(false)) {
				throw new PhotoStoreUnavailableException(null);
			}
			String key = real.put(photoId, claimToken, content, length);
			PutGate gate = free.poll();
			if (gate != null) {
				gate.hold();
			}
			return key;
		}

		@Override
		public void delete(String key) {
			real.delete(key);
		}

		@Override
		public Optional<OpenedPhotoVariant> openVariant(String key) {
			imageReads.add(BoundToThread.now("open"));
			if (failNextOpen.getAndSet(false)) {
				throw new PhotoStoreUnavailableException(null);
			}
			return real.openVariant(key).map(image -> new OpenedPhotoVariant(
					new WatchedStream(image.content(), freeReads.poll()), image.length(), image.abort()));
		}

		/** Records the first byte's thread, and waits for the gate before it when there is one. */
		private final class WatchedStream extends FilterInputStream {

			private final ReadGate gateOrNull;
			private boolean started;

			private WatchedStream(InputStream content, ReadGate gateOrNull) {
				super(content);
				this.gateOrNull = gateOrNull;
			}

			@Override
			public int read() throws IOException {
				start();
				return super.read();
			}

			@Override
			public int read(byte[] buffer, int offset, int length) throws IOException {
				start();
				return super.read(buffer, offset, length);
			}

			private void start() {
				if (started) {
					return;
				}
				started = true;
				imageReads.add(BoundToThread.now("first byte"));
				if (gateOrNull != null) {
					gateOrNull.hold();
				}
			}
		}
	}

	/** Whether the thread had a transaction or an entity manager bound at that moment of an image's read. */
	record BoundToThread(String at, boolean transaction, boolean entityManager) {

		private static BoundToThread now(String at) {
			return new BoundToThread(at, TransactionSynchronizationManager.isActualTransactionActive(),
					TransactionSynchronizationManager.getResourceMap().values().stream()
							.anyMatch(EntityManagerHolder.class::isInstance));
		}
	}

	/** Holds opened images before their first byte. */
	static final class ReadGate {

		private final CountDownLatch held;
		private final CountDownLatch released = new CountDownLatch(1);

		private ReadGate(int count) {
			this.held = new CountDownLatch(count);
		}

		private void hold() {
			held.countDown();
			try {
				released.await(120, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}

		/** Until every image of the gate waits in it. */
		void awaitAllHeld() throws InterruptedException {
			assertTrue(held.await(20, TimeUnit.SECONDS), "not every image reached the gate");
		}

		void release() {
			released.countDown();
		}
	}

	/** Holds one put between its object and its commit. */
	static final class PutGate {

		private final CountDownLatch held = new CountDownLatch(1);
		private final CountDownLatch released = new CountDownLatch(1);

		private void hold() {
			held.countDown();
			try {
				released.await(120, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}

		void awaitHeld() throws InterruptedException {
			assertTrue(held.await(20, TimeUnit.SECONDS), "no put reached the gate");
		}

		void release() {
			released.countDown();
		}
	}
}
