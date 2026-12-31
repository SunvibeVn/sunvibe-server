package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.listing.core.application.shared.PhotoPublicationSettings;
import vn.sunvibe.listing.core.domain.repository.ListingPhotoCopyDomainRepository;
import vn.sunvibe.listing.core.infrastructure.config.ListingPublicPhotoScheduling;

/**
 * The whole application where Flyway does not run (listing-publish E06-S14 spec 5.10; E06S14-D23): Hibernate makes the
 * tables from the entities, and the copies have none, so the question of the start-up finds no table and no copy. The
 * annotations are those of {@code SunvibeServerApplicationTests}, whose context this class shares.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ListingPublicPhotoStartTest {

	@Autowired
	private ListingPhotoCopyDomainRepository copies;

	@Autowired
	private PhotoPublicationSettings settings;

	@Autowired
	private ListingPublicPhotoScheduling scheduling;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void start_withoutCopiesTable_noCopyOnRecord() {
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables"
				+ " WHERE lower(table_name) = 'listing_photo_copies'", Integer.class));
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables"
				+ " WHERE lower(table_name) = 'listing_photos'", Integer.class), "the tables of the entities are there");

		assertFalse(copies.anyNotGone());
		assertEquals(PhotoPublicationSettings.OFF, settings);
	}

	@Test
	void start_noStore_noLoopRegistered() {
		assertEquals(List.of(), scheduling.registeredTasks());
	}
}
