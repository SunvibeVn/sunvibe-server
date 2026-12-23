package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.listing.core.application.service.ListingPhotoProcessingService;
import vn.sunvibe.listing.core.application.shared.ListingPhotoClients;
import vn.sunvibe.listing.core.application.shared.PhotoHealthProbes;
import vn.sunvibe.listing.core.application.shared.PhotoObjectKeys;
import vn.sunvibe.listing.core.application.shared.PhotoProcessingReadiness;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoJobDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoReadCountDomainRepository;
import vn.sunvibe.listing.core.domain.repository.PhotoIntakeHealthDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.media.common.ProbeResult;
import vn.sunvibe.media.common.SourceFormat;
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.processor.ImageNormalizer;
import vn.sunvibe.media.scan.MalwareScanner;
import vn.sunvibe.media.store.MediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.MediaTestStoreReset;

/**
 * A listing photo's job cannot reach a survey bucket (listing-publish E06-S12 spec 5.6, S12-AC-10; ADR-013 decision 2;
 * E06S11-D12): even when the photo's row names an object that lies in survey's quarantine, the run looks in the listing's
 * own bucket only, finds nothing there and writes nothing on survey's side. The properties are those of
 * {@link ListingPhotoStoreSeparationTest}, with folders of its own. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoJobSeparationTest {

	private static final byte[] SURVEY_PHOTO = {9, 8, 7, 6, 5, 4};
	private static final Path FOLDER = folder();
	private static final Path LISTING_ROOT = FOLDER.resolve("listing-store");
	private static final Path SURVEY_ROOT = FOLDER.resolve("survey-store");

	@Autowired
	private MediaObjectStore surveyStore;

	@Autowired
	private ListingPhotoClients holder;

	@Autowired
	private ListingPhotoDomainRepository photos;

	@Autowired
	private ListingPhotoJobDomainRepository jobs;

	@Autowired
	private PhotoIntakeHealthDomainRepository health;

	@Autowired
	private ListingPhotoReadCountDomainRepository readCounts;

	@Autowired
	private TransactionTemplate transactions;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private IdGenerator<String> ids;

	private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private String listing;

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

	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", listing);
		jdbc.update("DELETE FROM listings WHERE id = ?", listing);
	}

	@Test
	void run_quarantineKeyOfSurveyObject_failedMissingSurveyUntouched() throws Exception {
		String surveyKey = "quarantine/" + ids.generateId() + "/1";
		surveyStore.putCreateOnly(Bucket.QUARANTINE, surveyKey, new ByteArrayInputStream(SURVEY_PHOTO),
				SURVEY_PHOTO.length);
		List<String> surveyFiles = filesUnder(SURVEY_ROOT);
		String photo = receivedWithJob();
		assertEquals(1, jdbc.update("UPDATE listing_photos SET quarantine_key = ?, content_sha256 = ?, size_bytes = ?"
				+ " WHERE id = ?", surveyKey, sha256(SURVEY_PHOTO), SURVEY_PHOTO.length, photo));

		assertTrue(run().processNext());

		assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM listing_photos WHERE id = ?", String.class, photo));
		Map<String, Object> job = jdbc.queryForMap("SELECT state, last_code FROM listing_photo_jobs WHERE photo_id = ?",
				photo);
		assertEquals(Map.of("state", "DONE", "last_code", "SOURCE_MISSING"), job);
		assertEquals(surveyFiles, filesUnder(SURVEY_ROOT));
		assertArrayEquals(SURVEY_PHOTO, surveyStore.get(Bucket.QUARANTINE, surveyKey).content().readAllBytes());
		assertEquals(List.of(), filesUnder(LISTING_ROOT));
	}

	/** The run over the application's own store holder and repositories; its scanner and processor accept every file. */
	private ListingPhotoProcessingService run() {
		MalwareScanner clean = new MalwareScanner() {
			@Override
			public ScanVerdict scan(InputStream content) {
				return ScanVerdict.CLEAN;
			}

			@Override
			public ProbeResult probe(Instant at) {
				return ProbeResult.PASSED;
			}
		};
		ImageNormalizer copies = new ImageNormalizer() {
			@Override
			public Optional<SourceFormat> detect(InputStream source, long length) {
				return Optional.of(SourceFormat.JPEG);
			}

			@Override
			public NormalizeResult normalize(InputStream source, long length) {
				return new NormalizeResult.Normalized(4000, 3000, List.of(
						new NormalizedVariant(VariantKind.FULL, 4000, 3000, new byte[] {1, 2, 3}),
						new NormalizedVariant(VariantKind.PREVIEW, 1600, 1200, new byte[] {4, 5}),
						new NormalizedVariant(VariantKind.THUMBNAIL, 400, 300, new byte[] {6})));
			}

			@Override
			public ProbeResult probe() {
				return ProbeResult.PASSED;
			}

			@Override
			public String processorVersion() {
				return "test-12";
			}
		};
		ListingPhotoClients clients = new ListingPhotoClients(holder.store(), clean, copies);
		PhotoHealthProbes probes = new PhotoHealthProbes(clients, new PhotoProcessingReadiness(clients), health, readCounts,
				jobs, transactions);
		return new ListingPhotoProcessingService(photos, jobs, clients, new PhotoProcessingReadiness(clients), probes, ids,
				transactions, Instant::now);
	}

	/** A photo received a moment ago, whose job is the only one that is due in this database. */
	private String receivedWithJob() {
		listing = insertListing();
		String uploader = ids.generateId();
		ListingPhoto photo = ListingPhoto.create(ids.generateId(), listing, uploader, ids.generateId(), uploader,
				LocalDate.of(2026, 12, 20), SpaceLabel.KITCHEN, null, true, true, true, 5L, "a".repeat(64), now);
		String token = ids.generateId();
		photo.claim(token, now);
		photo.receive(token, now, PhotoObjectKeys.source(photo.id(), token));
		transactions.executeWithoutResult(status -> {
			photos.insert(photo, RevisionPhotoEntry.added(listing, 1, photo.id(), now));
			jobs.enqueue(photo.id(), uploader, now);
		});
		return photo.id();
	}

	/** A listing with its revision 1, a Draft. */
	private String insertListing() {
		String id = ids.generateId();
		Timestamp at = Timestamp.from(now);
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
						+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)",
				id, ListingCode.draw(new SecureRandom()).value(), ids.generateId(), ids.generateId(), ids.generateId(), at,
				at);
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at)"
				+ " VALUES (?, ?, 1, 'DRAFT', ?, ?, ?)", ids.generateId(), id, ids.generateId(), at, at);
		return id;
	}

	/** Every file of a store, in both buckets. */
	private static List<String> filesUnder(Path root) {
		try (Stream<Path> files = Files.walk(root)) {
			return files.filter(Files::isRegularFile).map(file -> root.relativize(file).toString()).sorted().toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static String sha256(byte[] bytes) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
	}

	/** Both roots and spools of this class; a local store answers "no such key" only when its root exists. */
	private static Path folder() {
		try {
			Path folder = Files.createTempDirectory(Files.createDirectories(MediaTestStoreReset.root()),
					"listing-job-separation-");
			Files.createDirectories(folder.resolve("listing-store"));
			Files.createDirectories(folder.resolve("survey-store"));
			return folder;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
