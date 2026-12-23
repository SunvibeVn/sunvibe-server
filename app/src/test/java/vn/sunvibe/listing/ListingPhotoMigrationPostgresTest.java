package vn.sunvibe.listing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import vn.sunvibe.PostgresContainerConfig;

/**
 * The two photo tables of listing-publish E06-S11 (spec 5.4, E06S11-D11) on PostgreSQL, migrated by Flyway to the latest
 * version: columns, each CHECK, UNIQUE and foreign key refusing its row by name, the indexes, the cascades, every
 * constraint validated, and the bounded lock wait. The annotations are those of {@link ListingReviewPersistencePostgresTest},
 * so this class shares its context and database; its listings go after each test, their photos by the cascade.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ListingPhotoMigrationPostgresTest {

	private static final List<String> MIGRATIONS = List.of("V202612211000__create_listing_photos.sql",
			"V202612211001__create_listing_revision_photos.sql");
	private static final String CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([^\"]+)\"");
	private static final String SALE = "01PHOMIGSALE00000000000001";
	private static final Timestamp AT = Timestamp.from(Instant.parse("2026-12-21T03:00:00Z"));
	private static final Timestamp DEADLINE = Timestamp.from(Instant.parse("2026-12-21T04:00:00Z"));

	@Autowired
	private JdbcTemplate jdbc;

	private final AtomicInteger sequence = new AtomicInteger(1);
	private final List<String> created = new ArrayList<>();

	@AfterEach
	void deleteRows() {
		for (String listing : created) {
			jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", listing);
			jdbc.update("DELETE FROM listings WHERE id = ?", listing);
		}
		created.clear();
	}

	@Test
	void photoTables_columnsTypesNullability() {
		assertEquals(List.of(
						"id character varying 26 NO", "listing_id character varying 26 NO",
						"uploaded_by character varying 26 NO", "upload_key character 26 NO",
						"photographer_id character varying 26 NO", "captured_on date - NO",
						"space_label character varying 20 NO", "caption character varying 100 YES",
						"taken_at_unit boolean - NO", "unit_unoccupied boolean - NO", "taken_while_permitted boolean - NO",
						"size_bytes bigint - NO", "content_sha256 character 64 NO", "status character varying 20 NO",
						"created_at timestamp with time zone - NO", "upload_deadline timestamp with time zone - NO",
						"claim_token character 26 YES", "claimed_until timestamp with time zone - YES",
						"received_at timestamp with time zone - YES", "quarantine_key character varying 80 YES",
						"rejection_reason character varying 40 YES", "finished_at timestamp with time zone - YES",
						"barred_at timestamp with time zone - YES", "barred_by character varying 26 YES"),
				columnsOf("listing_photos"));
		assertEquals(List.of(
						"listing_id character varying 26 NO", "revision_no integer - NO", "photo_id character varying 26 NO",
						"added_at timestamp with time zone - NO", "removed_at timestamp with time zone - YES",
						"removed_by character varying 26 YES", "position integer - YES", "is_cover boolean - NO",
						"not_accepted boolean - NO"),
				columnsOf("listing_revision_photos"));
	}

	/** Spec 5.4: each CHECK refuses the row that breaks it, by its name; the two UNIQUEs and the two indexes exist. */
	@Test
	void listingPhotos_checksUniquesAndIndexes() {
		String listing = insertListing();
		refused("ck_listing_photos_space_label", photo(listing), Map.of("space_label", "GARAGE"));
		refused("ck_listing_photos_caption", photo(listing), Map.of("caption", ""));
		refused("ck_listing_photos_taken_at_unit", photo(listing), Map.of("taken_at_unit", false));
		refused("ck_listing_photos_unit_unoccupied", photo(listing), Map.of("unit_unoccupied", false));
		refused("ck_listing_photos_taken_while_permitted", photo(listing), Map.of("taken_while_permitted", false));
		refused("ck_listing_photos_size", photo(listing), Map.of("size_bytes", 0L));
		refused("ck_listing_photos_size", photo(listing), Map.of("size_bytes", 20_971_521L));
		refused("ck_listing_photos_content_sha256", photo(listing), Map.of("content_sha256", "A".repeat(64)));
		refused("ck_listing_photos_status", photo(listing), Map.of("status", "PROCESSED", "received_at", AT,
				"quarantine_key", "k"));
		refused("ck_listing_photos_claim_pair", photo(listing), Map.of("claim_token", "C".repeat(26)));
		refused("ck_listing_photos_claim_pair", photo(listing), Map.of("claimed_until", DEADLINE));
		refused("ck_listing_photos_received_at", photo(listing), Map.of("status", "RECEIVED"));
		refused("ck_listing_photos_received_at", photo(listing), Map.of("received_at", AT, "quarantine_key", "k"));
		refused("ck_listing_photos_quarantine_key", photo(listing), Map.of("status", "RECEIVED", "received_at", AT));
		refused("ck_listing_photos_received_unclaimed", photo(listing), Map.of("status", "RECEIVED", "received_at", AT,
				"quarantine_key", "k", "claim_token", "C".repeat(26), "claimed_until", DEADLINE));

		Map<String, Object> first = photo(listing);
		assertNull(nameOf(() -> insert("listing_photos", first)), "the unbroken row is taken");
		assertNull(nameOf(() -> insert("listing_photos", with(photo(listing), Map.of("status", "RECEIVED", "received_at",
				AT, "quarantine_key", "k", "size_bytes", 20_971_520L)))));
		assertNull(nameOf(() -> insert("listing_photos", with(photo(listing), Map.of("claim_token", "C".repeat(26),
				"claimed_until", DEADLINE)))));

		refused("uq_listing_photos_upload_key", photo(listing), Map.of("upload_key", first.get("upload_key")));
		assertNull(nameOf(() -> insert("listing_photos", with(photo(listing),
				Map.of("upload_key", first.get("upload_key"), "uploaded_by", "01PHOMIGSALE00000000000002")))));
		refused("fk_listing_photos_listing", photo("01PHOMIGNOLISTING000000001"), Map.of());

		assertEquals(List.of(
						"idx_listing_photos_content_sha256 (content_sha256) false",
						"idx_listing_photos_listing (listing_id) false",
						"idx_listing_photos_received_waiting (received_at) WHERE ((status)::text = 'RECEIVED'::text) false",
						"idx_listing_photos_uploader (uploaded_by, created_at) false",
						"listing_photos_pkey (id) true",
						"uq_listing_photos_listing (id, listing_id) true",
						"uq_listing_photos_upload_key (uploaded_by, upload_key) true"),
				indexesOf("listing_photos"));
	}

	/** Spec 5.4: a photo joins only a revision of its own listing, and a removal has its time and its remover. */
	@Test
	void listingRevisionPhotos_foreignKeysAndCheck() {
		String listing = insertListing();
		String other = insertListing();
		String photo = insertPhoto(listing);
		String othersPhoto = insertPhoto(other);

		refused("fk_listing_revision_photos_photo", member(listing, 1, othersPhoto), Map.of());
		refused("fk_listing_revision_photos_revision", member(listing, 2, photo), Map.of());
		refused("ck_listing_revision_photos_removed", member(listing, 1, photo), Map.of("removed_at", AT));
		refused("ck_listing_revision_photos_removed", member(listing, 1, photo), Map.of("removed_by", SALE));

		assertNull(nameOf(() -> insert("listing_revision_photos", member(listing, 1, photo))));
		refused("listing_revision_photos_pkey", member(listing, 1, photo), Map.of("removed_at", AT, "removed_by", SALE));
		assertEquals(List.of(
						"idx_listing_revision_photos_photo (photo_id) false",
						"listing_revision_photos_pkey (listing_id, revision_no, photo_id) true",
						"uq_listing_revision_photos_cover (listing_id, revision_no)"
								+ " WHERE (is_cover AND (removed_at IS NULL)) true"),
				indexesOf("listing_revision_photos"));
	}

	/** E06S11-D11: a deleted listing takes its photos and memberships, a deleted revision its memberships only. */
	@Test
	void cascade_listingOrRevisionDeleted_rowsGone() {
		String listing = insertListing();
		String photo = insertPhoto(listing);
		insert("listing_revision_photos", member(listing, 1, photo));

		jdbc.update("DELETE FROM listing_revisions WHERE listing_id = ?", listing);
		assertEquals(0, count("listing_revision_photos", listing));
		assertEquals(1, count("listing_photos", listing));

		jdbc.update("DELETE FROM listings WHERE id = ?", listing);
		assertEquals(0, count("listing_photos", listing));

		String second = insertListing();
		insert("listing_revision_photos", member(second, 1, insertPhoto(second)));
		jdbc.update("DELETE FROM listing_photos WHERE listing_id = ?", second);
		assertEquals(0, count("listing_revision_photos", second));
	}

	@Test
	void constraints_allValidIndexesValid() {
		assertEquals(20 + 5,jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE contype <> 'n' AND conrelid IN"
				+ " ('listing_photos'::regclass, 'listing_revision_photos'::regclass)", Integer.class));
		assertEquals(List.of(), jdbc.queryForList("SELECT conname FROM pg_constraint WHERE NOT convalidated AND conrelid IN"
				+ " ('listing_photos'::regclass, 'listing_revision_photos'::regclass)", String.class));
		assertEquals(List.of(), jdbc.queryForList("SELECT indexrelid::regclass::text FROM pg_index WHERE"
				+ " NOT (indisvalid AND indisready) AND indrelid IN"
				+ " ('listing_photos'::regclass, 'listing_revision_photos'::regclass)", String.class));
	}

	/** flyway.md, E06S11-P6: both files take their foreign keys' locks on populated tables under a bounded wait. */
	@Test
	void migrations_firstStatement_setsLocalLockTimeout() throws IOException {
		for (String migration : MIGRATIONS) {
			try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/" + migration)) {
				assertNotNull(in, migration);
				assertEquals("SET LOCAL lock_timeout = '5s';", new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
						.map(String::strip)
						.filter(line -> !line.isEmpty() && !line.startsWith("--"))
						.findFirst()
						.orElse(""), migration);
			}
		}
	}

	private List<String> columnsOf(String table) {
		return jdbc.queryForList("SELECT column_name || ' ' || data_type || ' '"
				+ " || coalesce(character_maximum_length::text, '-') || ' ' || is_nullable"
				+ " FROM information_schema.columns WHERE table_schema = current_schema()"
				+ " AND table_name = ? ORDER BY ordinal_position", String.class, table);
	}

	private List<String> indexesOf(String table) {
		return jdbc.queryForList("SELECT c.relname || ' ' || substring(pg_get_indexdef(c.oid) from '\\(.*\\)$') || ' '"
				+ " || i.indisunique FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid"
				+ " WHERE i.indrelid = ?::regclass ORDER BY c.relname", String.class, table);
	}

	private int count(String table, String listing) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE listing_id = ?", Integer.class, listing);
	}

	private void refused(String constraint, Map<String, Object> row, Map<String, Object> broken) {
		String table = row.containsKey("photo_id") ? "listing_revision_photos" : "listing_photos";
		assertEquals(constraint, nameOf(() -> insert(table, with(row, broken))), broken.toString());
	}

	/** The name of the constraint that refused the write, or null when it was accepted. */
	private static String nameOf(Runnable write) {
		try {
			write.run();
			return null;
		} catch (DataAccessException e) {
			Matcher name = CONSTRAINT_NAME.matcher(String.valueOf(e.getMostSpecificCause().getMessage()));
			return name.find() ? name.group(1) : e.getMostSpecificCause().getMessage();
		}
	}

	private void insert(String table, Map<String, Object> row) {
		jdbc.update("INSERT INTO " + table + " (" + String.join(", ", row.keySet()) + ") VALUES ("
				+ String.join(", ", row.keySet().stream().map(column -> "?").toList()) + ")", row.values().toArray());
	}

	private static Map<String, Object> with(Map<String, Object> row, Map<String, Object> changes) {
		Map<String, Object> changed = new LinkedHashMap<>(row);
		changed.putAll(changes);
		return changed;
	}

	private Map<String, Object> photo(String listing) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("id", id());
		row.put("listing_id", listing);
		row.put("uploaded_by", SALE);
		row.put("upload_key", id());
		row.put("photographer_id", SALE);
		row.put("captured_on", Date.valueOf(LocalDate.of(2026, 12, 20)));
		row.put("space_label", "BEDROOM");
		row.put("taken_at_unit", true);
		row.put("unit_unoccupied", true);
		row.put("taken_while_permitted", true);
		row.put("size_bytes", 1L);
		row.put("content_sha256", "a".repeat(64));
		row.put("status", "AWAITING_CONTENT");
		row.put("created_at", AT);
		row.put("upload_deadline", DEADLINE);
		return row;
	}

	private Map<String, Object> member(String listing, int revisionNo, String photo) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("listing_id", listing);
		row.put("revision_no", revisionNo);
		row.put("photo_id", photo);
		row.put("added_at", AT);
		return row;
	}

	private String insertPhoto(String listing) {
		Map<String, Object> row = photo(listing);
		insert("listing_photos", row);
		return (String) row.get("id");
	}

	/** A listing with its revision 1, a Draft. */
	private String insertListing() {
		String listing = id();
		created.add(listing);
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'UNPUBLISHED', ?, ?, ?)", listing, code(),
				id(), id(), SALE, AT, AT);
		jdbc.update("INSERT INTO listing_revisions (id, listing_id, revision_no, status, created_by, created_at, updated_at)"
				+ " VALUES (?, ?, 1, 'DRAFT', ?, ?, ?)", id(), listing, SALE, AT, AT);
		return listing;
	}

	private String id() {
		return String.format("01PHOMIG%018d", sequence.getAndIncrement());
	}

	/** A listing code no other row of this database holds: TD-PHTM- and four letters of the sequence. */
	private String code() {
		int n = sequence.getAndIncrement();
		StringBuilder suffix = new StringBuilder();
		for (int digit = 0; digit < 4; digit++) {
			suffix.insert(0, CODE_ALPHABET.charAt(n % CODE_ALPHABET.length()));
			n /= CODE_ALPHABET.length();
		}
		return "TD-PHTM-" + suffix;
	}
}
