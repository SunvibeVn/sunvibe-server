package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.SunvibeServerApplication;
import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.domain.model.photo.ListingPhoto;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopyState;
import vn.sunvibe.listing.core.domain.model.photo.SpaceLabel;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoDomainRepository;
import vn.sunvibe.listing.core.domain.repository.RevisionPhotoEntry;
import vn.sunvibe.listing.core.infrastructure.config.ListingPhotoConfig;
import vn.sunvibe.listing.core.infrastructure.config.ListingPublicPhotoConfig;
import vn.sunvibe.listing.core.infrastructure.persistence.adapter.ListingPhotoCopyRepositoryAdapter;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPhotoCopyRemovalJob;
import vn.sunvibe.listing.core.infrastructure.scheduling.ListingPublicPhotoSweepJob;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * A start without a public store on a database with photos (listing-publish E06-S14 spec 5.10, refusal 2; S14-AC-15,
 * AC-16): the application starts while no copy is on record, and is refused while one is not GONE, a copy that the start's
 * own Flyway run brings included. The starts run on the database of this class's context, whose annotations are those of
 * {@link ListingPhotoPersistencePostgresTest}. A photo and its copy stand there without a listing. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class ListingPublicPhotoStartPostgresTest {

	private static final String IMAGE = "0000000000000000000000000000000a";
	private static final String TOKEN = "01CPYSTARTT0KEN00000000002";

	@Autowired
	private PostgresTestDatabase database;

	@Autowired
	private ListingPhotoCopyDomainRepository copies;

	@Autowired
	private ListingPhotoDomainRepository photos;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private IdGenerator<String> ids;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private String listing;
	private String photo;

	@BeforeEach
	void storedPhotoWithoutCopy() {
		deleteCopies();
		listing = ids.generateId();
		photo = ids.generateId();
		String uploader = ids.generateId();
		withoutForeignKeys(() -> {
			photos.insert(ListingPhoto.create(photo, listing, uploader, ids.generateId(), uploader,
					LocalDate.of(2026, 12, 20), SpaceLabel.BEDROOM, null, true, true, true, 5L, "0".repeat(64), now),
					new RevisionPhotoEntry(listing, 1, photo, now, null, null, 1, true));
			return null;
		});
	}

	@AfterEach
	void deleteRows() {
		deleteCopies();
		jdbc.update("DELETE FROM listing_revision_photos WHERE listing_id = ?", listing);
		jdbc.update("DELETE FROM listing_photos WHERE id = ?", photo);
	}

	/** S14-AC-15: what every deployed instance has today, photos and no store. */
	@Test
	void wholeApplication_noStorePhotosStored_starts() {
		try (ConfigurableApplicationContext application = start(SunvibeServerApplication.class, WebApplicationType.SERVLET,
				"--server.port=0", "--spring.jpa.hibernate.ddl-auto=validate")) {
			assertEquals(1, application.getBean(JdbcTemplate.class).queryForObject(
					"SELECT COUNT(*) FROM listing_photos WHERE id = ?", Integer.class, photo), "the same database");
			assertEquals(PhotoPublicationSettings.OFF, application.getBean(PhotoPublicationSettings.class));
		}
	}

	@ParameterizedTest
	@EnumSource(value = PhotoCopyState.class, names = "GONE", mode = EnumSource.Mode.EXCLUDE)
	void smallContext_copyNotGone_refused(PhotoCopyState state) {
		recordCopy(state);

		assertRefused(assertThrows(RuntimeException.class, () -> start(SmallStart.class, WebApplicationType.NONE).close()));
	}

	@Test
	void smallContext_onlyGone_starts() {
		recordCopy(PhotoCopyState.GONE);

		try (ConfigurableApplicationContext context = start(SmallStart.class, WebApplicationType.NONE)) {
			assertFalse(context.getBean(PhotoPublicationSettings.class).storeConfigured());
			assertEquals(1, context.getBean(JdbcTemplate.class).queryForObject(
					"SELECT COUNT(*) FROM listing_photo_copies WHERE image_id = ?", Integer.class, IMAGE));
		}
	}

	/** Asked before Flyway had made the table, the question would let every start pass. */
	@Test
	void smallContext_copyFromItsOwnFlywayRun_refused() {
		assertRefused(assertThrows(RuntimeException.class, () -> run(SmallStartOnItsOwnDatabase.class, WebApplicationType.NONE,
				List.of("--spring.flyway.locations=classpath:db/migration,classpath:db/photo-copy-start")).close()));
	}

	private static void assertRefused(RuntimeException refused) {
		Throwable cause = refused;
		while (cause.getCause() != null) {
			cause = cause.getCause();
		}
		assertEquals(IllegalStateException.class, cause.getClass(), cause.toString());
		assertTrue(cause.getMessage().contains("app.listing.public-media.store (LISTING_PUBLIC_MEDIA_STORE)"),
				cause.getMessage());
	}

	/** A start on the database of this test's context, whose name and account it is given as an operator gives them. */
	private ConfigurableApplicationContext start(Class<?> application, WebApplicationType type, String... more) {
		List<String> arguments = new ArrayList<>(List.of("--spring.datasource.url=" + database.jdbcUrl(),
				"--spring.datasource.username=" + database.container().getUsername(),
				"--spring.datasource.password=" + database.container().getPassword(),
				"--spring.datasource.driver-class-name=org.postgresql.Driver"));
		arguments.addAll(Arrays.asList(more));
		return run(application, type, arguments);
	}

	private static ConfigurableApplicationContext run(Class<?> application, WebApplicationType type,
			List<String> arguments) {
		List<String> all = new ArrayList<>(arguments);
		all.add("--spring.flyway.enabled=true");
		return new SpringApplicationBuilder(application).web(type).profiles("test").registerShutdownHook(false)
				.run(all.toArray(String[]::new));
	}

	/** The photo's copy in the state given, through the steps that lead there. */
	private void recordCopy(PhotoCopyState state) {
		Instant until = now.plus(Duration.ofMinutes(2));
		withoutForeignKeys(() -> {
			copies.insertAttempt(IMAGE, photo, listing, 1, now, now);
			if (state != PhotoCopyState.COPYING) {
				assertEquals(IMAGE, copies.claimDue(TOKEN, now, until).orElseThrow().imageId());
				assertTrue(copies.putLive(IMAGE, TOKEN, now));
			}
			if (state == PhotoCopyState.REMOVING || state == PhotoCopyState.GONE) {
				assertTrue(copies.beginRemoval(copies.findByImageIds(List.of(IMAGE)).getFirst(), now, null));
			}
			if (state == PhotoCopyState.GONE) {
				assertEquals(1, copies.markGone(List.of(IMAGE), now));
			}
			return null;
		});
		assertEquals(state.name(), jdbc.queryForObject("SELECT state FROM listing_photo_copies WHERE image_id = ?",
				String.class, IMAGE));
	}

	private void deleteCopies() {
		jdbc.update("DELETE FROM listing_publication_photos");
		jdbc.update("DELETE FROM listing_photo_copies");
	}

	private <T> void withoutForeignKeys(Supplier<T> work) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			jdbc.execute("SET LOCAL session_replication_role = replica");
			work.get();
		});
	}

	/**
	 * What the question of the start-up needs, and Flyway beside it. Without {@code @Configuration}, or this class's own
	 * context would be made from it.
	 */
	@ImportAutoConfiguration({ DataSourceAutoConfiguration.class, JdbcTemplateAutoConfiguration.class,
			FlywayAutoConfiguration.class })
	@Import({ ListingPhotoConfig.class, ListingPublicPhotoConfig.class, ListingPhotoCopyRepositoryAdapter.class,
			UnusedJobs.class })
	static class SmallStart {
	}

	/** The jobs of the public store's loops, which are registered only with a store. */
	static class UnusedJobs {

		@Bean
		ListingPhotoCopyJob listingPhotoCopyJob() {
			return new ListingPhotoCopyJob(null);
		}

		@Bean
		ListingPhotoCopyRemovalJob listingPhotoCopyRemovalJob() {
			return new ListingPhotoCopyRemovalJob(null);
		}

		@Bean
		ListingPublicPhotoSweepJob listingPublicPhotoSweepJob() {
			return new ListingPublicPhotoSweepJob(null);
		}
	}

	/** The same on an empty database of its own, which its Flyway run migrates. */
	@Import({ SmallStart.class, PostgresContainerConfig.class })
	static class SmallStartOnItsOwnDatabase {
	}
}
