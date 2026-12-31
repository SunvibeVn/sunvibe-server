package vn.sunvibe.survey.media;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.MinIOContainer;
import org.testcontainers.utility.DockerImageName;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import vn.sunvibe.media.store.PublicMediaObjectStore.KeyPage;
import vn.sunvibe.media.store.PublicMediaObjectStore.PutOutcome;
import vn.sunvibe.media.store.S3ClientSettings;
import vn.sunvibe.media.store.S3PublicMediaObjectStore;

/**
 * The public store on the S3 API (listing-publish E06-S14 spec 5.8, S14-AC-2; E06S14-P7), on the MinIO image of
 * {@link MinioMediaObjectStoreTest}. Needs Docker.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MinioPublicMediaObjectStoreTest {

	private static final String BUCKET = "sv-public";
	private static final Duration TIME = Duration.ofSeconds(10);

	private final MinIOContainer minio = new MinIOContainer(DockerImageName.parse(
			"pgsty/silo:RELEASE.2026-12-16T00-00-00Z@sha256:e4c99e238f95c277084ff4ea3d1767cda5cd53739d1405d86f5bb6cfa5022d8f")
			.asCompatibleSubstituteFor("minio/minio"));
	private S3Client admin;
	private S3PublicMediaObjectStore store;

	@BeforeAll
	void startMinio() {
		minio.start();
		admin = S3Client.builder().endpointOverride(URI.create(minio.getS3URL()))
				.region(Region.US_EAST_1)
				.credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(minio.getUserName(),
						minio.getPassword())))
				.serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build()).build();
		admin.createBucket(b -> b.bucket(BUCKET));
		store = S3PublicMediaObjectStore.create(settings(null));
	}

	@AfterAll
	void stopMinio() {
		store.close();
		admin.close();
		minio.stop();
	}

	@Test
	void put_newKey_twoHeadersNoOtherMetadata() {
		String key = imageId('a') + "/1600.jpg";

		assertEquals(PutOutcome.CREATED, store.putCreateOnly(key, bytes("first"), TIME));

		HeadObjectResponse head = admin.headObject(request -> request.bucket(BUCKET).key(key));
		assertEquals("image/jpeg", head.contentType());
		assertEquals("public, max-age=31536000, immutable", head.cacheControl());
		assertEquals(Map.of(), head.metadata());
		assertArrayEquals(bytes("first"), stored(key));
	}

	@Test
	void put_existingKey_existsBytesStay() {
		String key = imageId('b') + "/400.jpg";
		store.putCreateOnly(key, bytes("first"), TIME);

		assertEquals(PutOutcome.EXISTS, store.putCreateOnly(key, bytes("second"), TIME));

		assertArrayEquals(bytes("first"), stored(key));
	}

	@Test
	void put_anotherKeyForm_refused() {
		for (String key : List.of("a.jpg", imageId('A') + "/1600.jpg", imageId('c') + "/800.jpg",
				imageId('c') + "/400.jpg/x")) {
			IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
					() -> store.putCreateOnly(key, bytes("x"), TIME), key);
			assertEquals(-1, refused.getMessage().indexOf(key), "the message names no key");
		}
	}

	@Test
	void listAndDelete_keysOfAnyForm() {
		// Sorted before every other key of this class
		List<String> keys = List.of("!1/400.jpg", "!2", "!3/x y/ä.png");
		keys.forEach(key -> admin.putObject(request -> request.bucket(BUCKET).key(key), RequestBody.fromString("x")));

		KeyPage first = store.list(null, 2, TIME);
		assertEquals(keys.subList(0, 2), first.keys());
		assertEquals(true, first.truncated());
		KeyPage second = store.list(first.keys().getLast(), 1, TIME);
		assertEquals(keys.subList(2, 3), second.keys());

		store.delete(keys, TIME);

		assertEquals(List.of(), store.list(null, 1000, TIME).keys().stream().filter(key -> key.startsWith("!")).toList());
		assertDoesNotThrow(() -> store.delete(List.of("!2"), TIME), "a missing key is no error");
	}

	@Test
	void create_privatePairHandedOver_refused() {
		assertThrows(IllegalArgumentException.class, () -> S3PublicMediaObjectStore.create(settings("sv-quarantine")));
	}

	private byte[] stored(String key) {
		return admin.getObjectAsBytes(request -> request.bucket(BUCKET).key(key)).asByteArray();
	}

	private S3ClientSettings settings(String quarantineBucketOrNull) {
		return new S3ClientSettings(URI.create(minio.getS3URL()), "us-east-1", quarantineBucketOrNull, BUCKET,
				minio.getUserName(), minio.getPassword(), 4, Duration.ofSeconds(2), Duration.ofSeconds(5));
	}

	private static String imageId(char digit) {
		return String.valueOf(digit).repeat(32);
	}

	private static byte[] bytes(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}
}
