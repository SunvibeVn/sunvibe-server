package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.listing.core.application.shared.external.media.ListingPhotoStorePort;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.StoreObjectNotFoundException;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.MediaTestStoreReset;

/**
 * The listing's photo store beside survey's in one application (listing-publish E06-S11 spec 5.6; S11-AC-12, E06S11-D12;
 * ADR-013 decision 2; plan E06S11-P5): with both on local folders a listing photo is written under the listing's root
 * only, survey's store finds no such key, and the one {@link MediaObjectStore} bean is survey's. The configuration is
 * that of {@link ListingReviewPersistencePostgresTest} with both stores and without survey's background jobs. Needs
 * Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoStoreSeparationTest {

	private static final byte[] PHOTO = {1, 2, 3, 4, 5};
	private static final Path FOLDER = folder();
	private static final Path LISTING_ROOT = FOLDER.resolve("listing-store");
	private static final Path SURVEY_ROOT = FOLDER.resolve("survey-store");

	@Autowired
	private ListingPhotoStorePort listingStore;

	@Autowired
	private MediaObjectStore surveyStore;

	@Autowired
	private ApplicationContext context;

	@Autowired
	private IdGenerator<String> ids;

	@DynamicPropertySource
	static void bothStores(DynamicPropertyRegistry registry) {
		registry.add("app.listing.media.store", () -> "local");
		registry.add("app.listing.media.local.root", LISTING_ROOT::toString);
		registry.add("app.listing.media.spool-dir", () -> FOLDER.resolve("listing-spool").toString());
		registry.add("app.survey.media.store", () -> "local");
		registry.add("app.survey.media.local.root", SURVEY_ROOT::toString);
		registry.add("app.survey.media.spool-dir", () -> FOLDER.resolve("survey-spool").toString());
		for (String job : List.of("sweep-start-delay", "sweep-interval", "probe-poll", "deletion-poll", "listing-poll")) {
			registry.add("app.survey.media.housekeeping." + job, () -> "24h");
		}
	}

	@Test
	void put_bothStoresLocal_onlyListingRoot() throws IOException {
		String photoId = ids.generateId();

		String key = stored(photoId);

		assertEquals(List.of(key), keysUnder(LISTING_ROOT, photoId));
		assertArrayEquals(PHOTO, Files.readAllBytes(LISTING_ROOT.resolve("quarantine-bucket").resolve(key)));
		assertEquals(List.of(), keysUnder(SURVEY_ROOT, photoId));
	}

	@Test
	void surveyStore_listingKey_notFound() {
		String key = stored(ids.generateId());

		for (Bucket bucket : Bucket.values()) {
			assertThrows(StoreObjectNotFoundException.class, () -> surveyStore.get(bucket, key), bucket.name());
		}
	}

	/** Survey injects its store by type, so a second bean of the type would take its place or stop the start-up. */
	@Test
	void context_oneMediaObjectStoreBean_surveys() {
		assertEquals(1, context.getBeanNamesForType(MediaObjectStore.class).length);
		String key = "quarantine/" + ids.generateId() + "/1";

		surveyStore.putCreateOnly(Bucket.QUARANTINE, key, new ByteArrayInputStream(PHOTO), PHOTO.length);

		assertEquals(List.of(key), keysUnder(SURVEY_ROOT, key));
		assertEquals(List.of(), keysUnder(LISTING_ROOT, key));
	}

	/** A photo's object written through the listing's port; its key. */
	private String stored(String photoId) {
		return listingStore.put(photoId, ids.generateId(), new ByteArrayInputStream(PHOTO), PHOTO.length);
	}

	/** The keys of a store's quarantine folder that hold the text. */
	private static List<String> keysUnder(Path root, String text) {
		Path quarantine = root.resolve("quarantine-bucket");
		if (!Files.isDirectory(quarantine)) {
			return List.of();
		}
		try (Stream<Path> files = Files.walk(quarantine)) {
			return files.filter(Files::isRegularFile)
					.map(file -> quarantine.relativize(file).toString().replace('\\', '/'))
					.filter(key -> key.contains(text))
					.toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** Both roots and spools of this class; survey's store answers "no such key" only when its root exists. */
	private static Path folder() {
		try {
			Path folder = Files.createTempDirectory(Files.createDirectories(MediaTestStoreReset.root()),
					"listing-separation-");
			Files.createDirectories(folder.resolve("survey-store"));
			return folder;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
