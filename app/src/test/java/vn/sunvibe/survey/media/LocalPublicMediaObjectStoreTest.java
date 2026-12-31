package vn.sunvibe.survey.media;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import vn.sunvibe.media.store.LocalPublicMediaObjectStore;
import vn.sunvibe.media.store.PublicMediaObjectStore.KeyPage;
import vn.sunvibe.media.store.PublicMediaObjectStore.PutOutcome;

/**
 * The public store of dev, test and lan (listing-publish E06-S14 spec 5.8): files under a root, and an HTTP server that
 * answers the two addresses of a copy and nothing else.
 */
class LocalPublicMediaObjectStoreTest {

	private static final Duration TIME = Duration.ofSeconds(10);
	private static final String ID = "a".repeat(32);

	@TempDir
	private Path folder;
	private Path root;
	private URI baseUrl;
	private LocalPublicMediaObjectStore store;
	private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

	@BeforeEach
	void open() throws IOException {
		root = folder.resolve("public");
		baseUrl = URI.create("http://127.0.0.1:" + freePort());
		store = LocalPublicMediaObjectStore.open(root, baseUrl);
	}

	@AfterEach
	void close() {
		store.close();
		http.close();
	}

	@Test
	void put_newKey_twoHeadersNoOtherMetadata() throws Exception {
		assertEquals(PutOutcome.CREATED, store.putCreateOnly(ID + "/1600.jpg", bytes("first"), TIME));

		HttpResponse<byte[]> answer = ask("GET", "/" + ID + "/1600.jpg");
		assertEquals(200, answer.statusCode());
		assertEquals(Optional.of("image/jpeg"), answer.headers().firstValue("Content-Type"));
		assertEquals(Optional.of("public, max-age=31536000, immutable"), answer.headers().firstValue("Cache-Control"));
		assertArrayEquals(bytes("first"), answer.body());
	}

	@Test
	void put_existingKey_existsBytesStay() throws Exception {
		store.putCreateOnly(ID + "/400.jpg", bytes("first"), TIME);

		assertEquals(PutOutcome.EXISTS, store.putCreateOnly(ID + "/400.jpg", bytes("second"), TIME));

		assertArrayEquals(bytes("first"), ask("GET", "/" + ID + "/400.jpg").body());
	}

	@Test
	void put_anotherKeyForm_refused() {
		for (String key : List.of("a.jpg", "A".repeat(32) + "/1600.jpg", ID + "/800.jpg", ID + "/400.jpg/x")) {
			assertThrows(IllegalArgumentException.class, () -> store.putCreateOnly(key, bytes("x"), TIME), key);
		}
		assertEquals(List.of(), store.list(null, 10, TIME).keys());
	}

	@Test
	void listAndDelete_keysOfAnyForm() throws Exception {
		List<String> keys = List.of("1/400.jpg", "2", "x y/ä.png");
		for (String key : keys) {
			stored(key);
		}

		KeyPage first = store.list(null, 2, TIME);
		assertEquals(keys.subList(0, 2), first.keys());
		assertTrue(first.truncated());
		KeyPage second = store.list(first.keys().getLast(), 2, TIME);
		assertEquals(keys.subList(2, 3), second.keys());
		assertEquals(false, second.truncated());

		store.delete(keys, TIME);

		assertEquals(List.of(), store.list(null, 10, TIME).keys());
		assertDoesNotThrow(() -> store.delete(List.of("2"), TIME), "a missing key is no error");
	}

	@Test
	void serve_onlyTheTwoForms_restIs404NoStore() throws Exception {
		store.putCreateOnly(ID + "/1600.jpg", bytes("large"), TIME);
		stored("foreign.txt");
		stored(ID + "/800.jpg");
		Files.write(folder.resolve("x"), bytes("outside"));

		for (String method : List.of("GET", "HEAD")) {
			HttpResponse<byte[]> answer = ask(method, "/" + ID + "/1600.jpg");
			assertEquals(200, answer.statusCode(), method);
			assertEquals(Optional.of("image/jpeg"), answer.headers().firstValue("Content-Type"), method);
			assertEquals(Optional.of("public, max-age=31536000, immutable"),
					answer.headers().firstValue("Cache-Control"), method);
			assertEquals(Optional.of("nosniff"), answer.headers().firstValue("X-Content-Type-Options"), method);
			assertEquals(Optional.of("5"), answer.headers().firstValue("Content-Length"), method);
			assertArrayEquals("GET".equals(method) ? bytes("large") : new byte[0], answer.body(), method);
		}
		for (String path : List.of("/", "/../x", "/%2e%2e/x", "/" + ID + "/800.jpg", "/foreign.txt",
				"/" + ID + "/400.jpg", "/" + ID + "/1600.jpg/")) {
			assertNotFound(ask("GET", path), path);
		}
		assertNotFound(ask("POST", "/" + ID + "/1600.jpg"), "POST");
	}

	@Test
	void delete_keyLeavingTheRoot_refused() throws Exception {
		Path outside = Files.write(folder.resolve("x"), bytes("outside"));

		assertThrows(IllegalArgumentException.class, () -> store.delete(List.of(".." + "/x"), TIME));
		assertThrows(IllegalArgumentException.class, () -> store.delete(List.of(outside.toAbsolutePath().toString()), TIME));

		assertTrue(Files.exists(outside));
	}

	@Test
	void list_fileBeingWritten_notNamed() throws Exception {
		store.putCreateOnly(ID + "/1600.jpg", bytes("large"), TIME);
		// The name a put writes to before it links its key
		stored(ID + "/.tmp-01J00000000000000000000001");

		assertEquals(List.of(ID + "/1600.jpg"), store.list(null, 10, TIME).keys());
	}

	private static void assertNotFound(HttpResponse<byte[]> answer, String what) {
		assertEquals(404, answer.statusCode(), what);
		assertEquals(Optional.of("no-store"), answer.headers().firstValue("Cache-Control"), what);
	}

	private void stored(String key) throws IOException {
		Path file = root.resolve(key);
		Files.createDirectories(file.getParent());
		Files.write(file, bytes("x"));
	}

	private HttpResponse<byte[]> ask(String method, String path) throws IOException, InterruptedException {
		return http.send(HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(TIME)
				.method(method, HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	private static int freePort() throws IOException {
		try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
			return socket.getLocalPort();
		}
	}

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}
}
