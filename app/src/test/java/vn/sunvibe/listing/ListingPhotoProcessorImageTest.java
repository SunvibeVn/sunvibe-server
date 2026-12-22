package vn.sunvibe.listing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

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
import vn.sunvibe.media.common.VariantKind;
import vn.sunvibe.media.processor.IsolatedProcessorClient;
import vn.sunvibe.media.scan.StubMalwareScanner;
import vn.sunvibe.media.store.LocalMediaObjectStore;
import vn.sunvibe.media.store.MediaObjectStore.Bucket;
import vn.sunvibe.media.store.MediaObjectStore.StoredObject;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.survey.MediaTestStoreReset;
import vn.sunvibe.survey.media.ProcessorImage;

/**
 * The listing's processor instance (listing-publish E06-S12 spec 5.6, 5.11, S12-AC-6, S12-AC-16; ADR-013 decision 2):
 * the real image, started with the arguments of the listing's service in compose.yaml, takes a photo with a GPS position
 * through the whole run and leaves three copies without metadata; its two run slots have uids of their own range; a base
 * outside the allowed range starts nothing. The annotations are those of {@link ListingPhotoPersistencePostgresTest}, so
 * this class shares its context. Needs Docker; the image is the one ProcessorIsolationProbeTest builds.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPhotoProcessorImageTest {

	/** What survey's ProcessorCorpusTest looks for in a processed copy: the marks of EXIF (GPS), XMP, ICC, IPTC and texts. */
	private static final List<String> METADATA = List.of("Exif", "http://ns.adobe.com/xap", "ICC_PROFILE", "Photoshop",
			"secret", "SunvibeTestCam", "MPF", "JFXX");
	private static GenericContainer<?> processor;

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
	private LocalMediaObjectStore store;
	private String listing;

	@BeforeEach
	void prepare() throws IOException {
		Path root = Files.createTempDirectory(Files.createDirectories(MediaTestStoreReset.root()), "listing-processor-");
		store = new LocalMediaObjectStore(root);
		listing = insertListing();
	}

	@AfterEach
	void deleteRows() {
		jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", listing);
		jdbc.update("DELETE FROM listings WHERE id = ?", listing);
	}

	@BeforeAll
	static void startProcessor() {
		processor = ProcessorImage.hardened(List.of("--listen", "tcp:0.0.0.0:" + ProcessorImage.PORT,
						"--slot-uid-base", "10200", "--max-runs", "2"))
				.withExposedPorts(ProcessorImage.PORT)
				.waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(15)));
		processor.start();
	}

	@AfterAll
	static void stopProcessor() {
		processor.stop();
	}

	@Test
	void run_photoWithGps_threeVariantsWithoutMetadata() throws Exception {
		byte[] withGps = fixture("still.jpg");
		assertThat(text(withGps)).contains("Exif", "SunvibeTestCam", "http://ns.adobe.com/xap");
		String photo = receivedWithSource(withGps);

		assertTrue(run().processNext());

		assertEquals("READY", jdbc.queryForObject("SELECT status FROM listing_photos WHERE id = ?", String.class, photo));
		Map<String, String> images = Map.of(
				PhotoObjectKeys.variant(photo, 1, VariantKind.FULL), "JPEG 1200x900",
				PhotoObjectKeys.variant(photo, 1, VariantKind.PREVIEW), "JPEG 1200x900",
				PhotoObjectKeys.variant(photo, 1, VariantKind.THUMBNAIL), "JPEG 400x300");
		assertEquals(images.keySet(), keys(Bucket.MEDIA));
		for (Map.Entry<String, String> image : images.entrySet()) {
			byte[] copy = stored(image.getKey());
			assertEquals(image.getValue(), image(copy), image.getKey());
			assertThat(text(copy)).as(image.getKey()).doesNotContain(METADATA);
		}
		assertEquals(Set.of(), keys(Bucket.QUARANTINE));
	}

	@Test
	void slots_base10200_twoRunsUnderTheirOwnUids() throws Exception {
		ExecResult owners = processor.execInContainer("python3", "-I", "-c",
				"import os,stat\nfor name in sorted(os.listdir('/work')):\n s=os.lstat('/work/'+name)\n"
						+ " if name.startswith('slot-'):\n"
						+ "  print(name, s.st_uid, s.st_gid, oct(stat.S_IMODE(s.st_mode)))");

		assertEquals("slot-1 10201 10201 0o700\nslot-2 10202 10202 0o700", owners.getStdout().trim(), owners.getStderr());
	}

	/**
	 * 10001 is the image's own account; above 60000 the usual range of accounts ends. The second supervisor runs beside
	 * the first in its container, on a port and in a work area of its own, for at most 20 seconds: one that starts and
	 * listens ends as 124, one that refuses its arguments as 2. A container of its own would ask Docker whether it has
	 * ended, and Docker Desktop at times goes on answering "running" for one that ended right after its start.
	 */
	@Test
	void supervisor_baseOutsideTheRange_refusesToStart() throws Exception {
		assertEquals(0, processor.execInContainer("mkdir", "-p", "/work/refused").getExitCode());
		for (int base : List.of(10001, 60001)) {
			ExecResult refused = processor.execInContainer("timeout", "20", "python3", "-I", "/opt/sv/supervisor.py",
					"--listen", "tcp:127.0.0.1:7399", "--work", "/work/refused", "--slot-uid-base", String.valueOf(base));

			assertEquals(2, refused.getExitCode(), "base " + base + ": " + refused.getStderr());
			assertThat(refused.getStderr()).as("base " + base).contains("argument --slot-uid-base",
					"from 10100 to 60000");
		}
	}

	private ListingPhotoProcessingService run() {
		ListingPhotoClients clients = new ListingPhotoClients(store, new StubMalwareScanner(AppClock::currentUTC),
				new IsolatedProcessorClient(processor.getHost(), processor.getMappedPort(ProcessorImage.PORT),
						"dev-8.16.1", Duration.ofSeconds(30), Duration.ofSeconds(130)));
		PhotoHealthProbes probes = new PhotoHealthProbes(clients, new PhotoProcessingReadiness(clients), health, readCounts,
				jobs, transactions);
		return new ListingPhotoProcessingService(photos, jobs, clients, new PhotoProcessingReadiness(clients), probes, ids,
				transactions, Instant::now);
	}

	/** A photo received a moment ago with its source stored, whose job is the only one that is due in this database. */
	private String receivedWithSource(byte[] source) throws Exception {
		String uploader = ids.generateId();
		ListingPhoto photo = ListingPhoto.create(ids.generateId(), listing, uploader, ids.generateId(), uploader,
				LocalDate.of(2026, 12, 20), SpaceLabel.KITCHEN, null, true, true, true, source.length, sha256(source), now);
		String token = ids.generateId();
		photo.claim(token, now);
		photo.receive(token, now, PhotoObjectKeys.source(photo.id(), token));
		store.putCreateOnly(Bucket.QUARANTINE, photo.quarantineKeyOrNull(), new ByteArrayInputStream(source),
				source.length);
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

	private Set<String> keys(Bucket bucket) {
		return store.list(bucket, "", null, 1_000).objects().stream().map(object -> object.key())
				.collect(Collectors.toSet());
	}

	private byte[] stored(String key) throws IOException {
		try (StoredObject object = store.get(Bucket.MEDIA, key)) {
			return object.content().readAllBytes();
		}
	}

	/** The format and the size, as the JDK reads them. */
	private static String image(byte[] bytes) throws IOException {
		try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
			ImageReader reader = ImageIO.getImageReaders(in).next();
			try {
				reader.setInput(in);
				return reader.getFormatName() + " " + reader.getWidth(0) + "x" + reader.getHeight(0);
			} finally {
				reader.dispose();
			}
		}
	}

	private static String text(byte[] bytes) {
		return new String(bytes, StandardCharsets.ISO_8859_1);
	}

	private static String sha256(byte[] bytes) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
	}

	private static byte[] fixture(String file) throws IOException {
		try (InputStream in = ListingPhotoProcessorImageTest.class.getResourceAsStream("/media/fixtures/" + file)) {
			return in.readAllBytes();
		}
	}
}
