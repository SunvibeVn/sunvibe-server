package vn.sunvibe.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Date;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.integration.ListingPhotoCopyAdapter;
import vn.sunvibe.listing.core.domain.model.photo.PhotoCopy;
import vn.sunvibe.shared.outbox.ListingChangedEvent;

/**
 * The three operator scripts of the public photo copies and what the runbook says of them (listing-publish E06-S14 spec
 * 5.11, E06S14-D16), each run as written with psql in the shared container against this context's database. The retry
 * script takes a failure away and writes the row the application appends for the same event, for the consumer of the copies
 * alone; the other two only read. The listings, photos, copies and failures are this class's own; the counts of the status
 * script are compared before and after, because the database is shared. Needs Docker.
 */
class ListingPhotoCopyScriptPostgresTest extends OutboxPostgresTestBase {

	private static final Path STATUS = Path.of("..", "scripts", "ops", "listing-photo-copies-status.sql");
	private static final Path RETRY = Path.of("..", "scripts", "ops", "listing-photo-copies-retry.sql");
	private static final Path ADDRESSES = Path.of("..", "scripts", "ops", "listing-image-addresses.sql");
	private static final Path RUNBOOK = Path.of("..", "scripts", "ops", "README.md");
	private static final String CODE = "TD-CSCR-2222";
	private static final String OTHER_CODE = "TD-CSCR-3333";
	private static final String IDS = "01J000000000C0PYSCR";
	/** Causes only this class records, so that a retry by cause meets no photo of another class. */
	private static final String CAUSE = "SCRIPT_TEST_CAUSE";
	private static final String OTHER_CAUSE = "SCRIPT_TEST_OTHER_CAUSE";
	/** Older than any copy another class may have left. */
	private static final Instant LONG_AGO = Instant.parse("2020-02-03T04:05:06Z");

	/** What two rows of one event may differ in. */
	private static final List<String> OWN_TO_A_ROW = List.of("id", "event_id", "occurred_at", "next_attempt_at");

	/** Every ERROR line of the slice (spec 5.13). */
	private static final List<String> ERROR_LINES = List.of("LISTING_PHOTO_COPIES_FAILED",
			"LISTING_PHOTO_COPY_REMOVAL_FAILED", "LISTING_PUBLIC_PHOTO_SWEEP_UNRECORDED",
			"LISTING_PUBLIC_PHOTO_SWEEP_FOREIGN_KEYS", "LISTING_PUBLIC_PHOTO_SWEEP_STILL_PUBLIC",
			"LISTING_PUBLIC_PHOTO_SWEEP_FAILED", "LISTING_PUBLIC_PHOTO_SWEEP_LISTINGS_BUSY",
			"LISTING_PUBLIC_PHOTO_SWEEP_OVERDUE");

	@Autowired
	private PostgresTestDatabase database;

	@Autowired
	private DataSource dataSource;

	private final Timestamp now = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
	private int sequence;
	private String listing;
	private String otherListing;

	@BeforeEach
	void insertListings() {
		deleteOwnRows();
		listing = insertListing(CODE);
		otherListing = insertListing(OTHER_CODE);
	}

	@AfterEach
	void deleteOwnRows() {
		jdbc.update("DELETE FROM listing_photo_copies WHERE listing_id LIKE ?", IDS + "%");
		jdbc.update("DELETE FROM listings WHERE id LIKE ?", IDS + "%");
	}

	/** The oldest copy that is not gone is named with its state; an older one that is gone is not. */
	@Test
	void statusScript_eachState_countsOldestAndFailures() throws Exception {
		Map<String, String> before = status();
		insertCopy(insertPhoto(listing), listing, 'a', "COPYING", now.toInstant());
		insertCopy(insertPhoto(listing), listing, 'b', "LIVE", now.toInstant());
		insertCopy(insertPhoto(listing), listing, 'c', "LIVE", now.toInstant());
		insertCopy(insertPhoto(listing), listing, 'd', "REMOVING", LONG_AGO);
		insertCopy(insertPhoto(listing), listing, 'e', "GONE", LONG_AGO.minusSeconds(3600));
		insertFailure(insertPhoto(listing), listing, CAUSE);
		insertFailure(insertPhoto(otherListing), otherListing, CAUSE);
		insertFailure(insertPhoto(listing), listing, OTHER_CAUSE);

		Map<String, String> after = status();

		assertThat(Stream.of("copies_copying", "copies_live", "copies_removing", "copies_gone", "copies_not_gone",
				"failed_photos").map(check -> check + " +" + (number(after, check) - number(before, check))))
				.containsExactly("copies_copying +1", "copies_live +2", "copies_removing +1", "copies_gone +1",
						"copies_not_gone +4", "failed_photos +3");
		assertThat(after.get("oldest_not_gone")).startsWith("2020-02-03 ").endsWith(" REMOVING");
		assertThat(after).containsEntry("failed_photos_" + CAUSE, "2").containsEntry("failed_photos_" + OTHER_CAUSE, "1");
		assertThat(before).doesNotContainKey("failed_photos_" + CAUSE);
	}

	/**
	 * One photo: its failure is gone and another one of the same listing stays. The row is the one the application appends
	 * for the listing's event, for the consumer of the copies alone, and that consumer takes it.
	 */
	@Test
	void retryScript_onePhoto_failureGoneOneRowForTheConsumer() throws Exception {
		String photo = insertPhoto(listing);
		String stays = insertPhoto(listing);
		insertFailure(photo, listing, CAUSE);
		insertFailure(stays, listing, CAUSE);

		Instant before = databaseTime();
		ExecResult result = psql(RETRY, "photo=" + photo);
		Instant after = databaseTime();

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		assertThat(failedPhotos()).containsExactly(stays);
		Map<String, Object> written = jdbc.queryForMap("SELECT * FROM outbox_events");
		assertThat((Long) written.get("id")).as("the application's ids are positive").isNegative();
		assertThat((Long) written.get("event_id")).isNegative();
		Instant due = ((Timestamp) written.get("next_attempt_at")).toInstant();
		assertThat(due).isBetween(before, after);
		assertThat(((Timestamp) written.get("occurred_at")).toInstant()).isEqualTo(due);
		assertThat(deliveredToTheCopies()).containsExactly(listing);
		assertThat(jdbc.queryForList("SELECT status FROM outbox_events", String.class)).containsExactly("DONE");

		assertThat(withoutItsOwn(written)).isEqualTo(withoutItsOwn(appendedRow()))
				.containsEntry("consumer", ListingPhotoCopyAdapter.NAME);
	}

	/** By cause: every photo of it, one row for each listing and not for each photo. */
	@Test
	void retryScript_cause_everyPhotoOfIt() throws Exception {
		insertFailure(insertPhoto(listing), listing, CAUSE);
		insertFailure(insertPhoto(listing), listing, CAUSE);
		insertFailure(insertPhoto(otherListing), otherListing, CAUSE);
		String ofAnotherCause = insertPhoto(listing);
		insertFailure(ofAnotherCause, listing, OTHER_CAUSE);

		ExecResult result = psql(RETRY, "cause=" + CAUSE);

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		assertThat(failedPhotos()).containsExactly(ofAnotherCause);
		List<Map<String, Object>> rows = jdbc.queryForList(
				"SELECT id, event_id, consumer, aggregate_id, payload ->> 'listingId' AS about FROM outbox_events"
						+ " ORDER BY aggregate_id");
		assertThat(rows).extracting(row -> row.get("aggregate_id")).containsExactly(listing, otherListing);
		assertThat(rows).extracting(row -> row.get("about")).containsExactly(listing, otherListing);
		assertThat(rows).extracting(row -> row.get("consumer")).containsOnly(ListingPhotoCopyAdapter.NAME);
		assertThat(rows).extracting(row -> (Long) row.get("id")).doesNotHaveDuplicates().allMatch(id -> id < 0);
		assertThat(rows).extracting(row -> (Long) row.get("event_id")).doesNotHaveDuplicates().allMatch(id -> id < 0);
		assertThat(deliveredToTheCopies()).containsExactlyInAnyOrder(listing, otherListing);
	}

	@Test
	void retryScript_noMatchOrBothOrNoValue_errorNothingWritten() throws Exception {
		String photo = insertPhoto(listing);
		insertFailure(photo, listing, CAUSE);
		String withoutFailure = insertPhoto(listing);
		for (List<String> variables : List.of(List.of("photo=" + withoutFailure), List.of("cause=SCRIPT_TEST_NO_CAUSE"),
				List.of("photo=" + photo, "cause=" + CAUSE), List.<String>of(), List.of("photo="),
				List.of("photo=", "cause="), List.of("cause=x' OR code <> '"))) {
			ExecResult result = psql(RETRY, variables.toArray(String[]::new));

			assertThat(result.getExitCode()).as("psql's exit code for " + variables).isEqualTo(3);
			assertThat(result.getStderr()).as("the refusal for " + variables).contains("refused: ", "nothing was written");
			assertThat(failedPhotos()).as("failures after " + variables).containsExactly(photo);
			assertThat(eventRows()).as("rows after " + variables).isZero();
		}
	}

	/**
	 * The limits of a command (SV-472): a failure that another transaction holds ends the script after 3 s, well before
	 * its 10 s for a statement, with an error and nothing written, not even for the listing whose failure it could take.
	 */
	@Test
	void retryScript_rowHeld_errorNothingWritten() throws Exception {
		String free = insertPhoto(listing);
		String held = insertPhoto(otherListing);
		insertFailure(free, listing, CAUSE);
		insertFailure(held, otherListing, CAUSE);
		ExecResult result;
		long elapsed;
		try (Connection other = dataSource.getConnection(); Statement statement = other.createStatement()) {
			other.setAutoCommit(false);
			statement.execute("SELECT 1 FROM listing_photo_copy_failures WHERE photo_id = '" + held + "' FOR UPDATE");
			long start = System.nanoTime();
			result = psql(RETRY, "cause=" + CAUSE);
			elapsed = System.nanoTime() - start;
			other.rollback();
		}

		assertThat(result.getExitCode()).isEqualTo(3);
		assertThat(result.getStderr()).contains("lock timeout");
		assertThat(Duration.ofNanos(elapsed)).isLessThan(Duration.ofSeconds(9));
		assertThat(failedPhotos()).containsExactlyInAnyOrder(free, held);
		assertThat(eventRows()).isZero();
	}

	/** Both keys of every copy that may still answer, whatever its state; none of a copy that is gone or of another listing. */
	@Test
	void addressesScript_code_keysOfEveryCopyNotGone() throws Exception {
		insertCopy(insertPhoto(listing), listing, 'a', "COPYING", now.toInstant());
		insertCopy(insertPhoto(listing), listing, 'b', "LIVE", now.toInstant());
		insertCopy(insertPhoto(listing), listing, 'c', "REMOVING", now.toInstant());
		insertCopy(insertPhoto(listing), listing, 'd', "GONE", now.toInstant());
		insertCopy(insertPhoto(otherListing), otherListing, 'e', "LIVE", now.toInstant());
		List<String> expected = Stream.of('a', 'b', 'c').flatMap(letter -> PhotoCopy.keysOf(imageId(letter)).stream())
				.toList();

		for (String code : List.of(CODE, CODE.toLowerCase(Locale.ROOT))) {
			ExecResult result = psql(ADDRESSES, "code=" + code);

			assertThat(result.getExitCode()).as(result.getStderr()).isZero();
			assertThat(result.getStdout().lines()).as("keys for " + code).containsExactlyInAnyOrderElementsOf(expected);
		}
	}

	/** An empty answer would say that nothing is public, so a code nobody has is an error. */
	@Test
	void addressesScript_unknownOrMissingCode_error() throws Exception {
		for (String[] variables : new String[][] { { "code=TD-CSCR-4444" }, { "code=" }, {} }) {
			ExecResult result = psql(ADDRESSES, variables);

			assertThat(result.getExitCode()).as("psql's exit code for " + Arrays.toString(variables)).isEqualTo(3);
			assertThat(result.getStderr()).contains("refused: no listing has this code");
			assertThat(result.getStdout()).isBlank();
		}
	}

	/** Both run in a session that may only read, where PostgreSQL refuses every write, and leave each table as it was. */
	@Test
	void readScripts_writeNothing() throws Exception {
		insertCopy(insertPhoto(listing), listing, 'a', "LIVE", now.toInstant());
		insertFailure(insertPhoto(listing), listing, CAUSE);
		List<String> before = ownRows();

		ExecResult status = psqlReadOnly(STATUS);
		ExecResult addresses = psqlReadOnly(ADDRESSES, "code=" + CODE);

		assertThat(status.getExitCode()).as(status.getStderr()).isZero();
		assertThat(addresses.getExitCode()).as(addresses.getStderr()).isZero();
		assertThat(ownRows()).isEqualTo(before);
		assertThat(eventRows()).isZero();
	}

	/** The runbook names the three scripts, and its section on the public copies says what each ERROR line asks for. */
	@Test
	void readme_namesEveryScriptAndErrorLine() throws Exception {
		String runbook = Files.readString(RUNBOOK, StandardCharsets.UTF_8);
		for (Path script : List.of(STATUS, RETRY, ADDRESSES)) {
			assertThat(runbook).contains(script.getFileName().toString());
		}
		int start = runbook.indexOf("\n### E2. ");
		assertThat(start).as("the section E2 of the runbook").isNotNegative();
		String section = runbook.substring(start, runbook.indexOf("\n## ", start));
		assertThat(section).contains(ERROR_LINES);
	}

	/** The checks of the deploy and before a rollback (section 7), run as written there. */
	@Test
	void readme_deployAndRollbackStatements_answerAsTheEntriesSay() throws Exception {
		List<String> deploy = statementsOf("- **The deploy of the public photo copies ");
		List<String> rollback = statementsOf("- **Public photo copies before a rollback below E06-S14**");
		assertThat(deploy).hasSize(2);
		assertThat(rollback).hasSize(1);

		assertThat(jdbc.queryForObject(deploy.getFirst(), String.class)).matches("20\\d{10}");
		assertThat(jdbc.queryForMap(deploy.getLast())).containsEntry("files", 4L).containsEntry("not_validated", 0L)
				.containsEntry("active_index", 1L).hasSize(3);
		long before = jdbc.queryForObject(rollback.getFirst(), Long.class);
		insertCopy(insertPhoto(listing), listing, 'a', "COPYING", now.toInstant());
		insertCopy(insertPhoto(listing), listing, 'b', "LIVE", now.toInstant());
		insertCopy(insertPhoto(listing), listing, 'c', "REMOVING", now.toInstant());
		insertCopy(insertPhoto(listing), listing, 'd', "GONE", now.toInstant());
		assertThat(jdbc.queryForObject(rollback.getFirst(), Long.class)).isEqualTo(before + 3);
	}

	/** The statements of the runbook's entry under its heading, up to the next entry (whitespace as one space). */
	private static List<String> statementsOf(String heading) throws Exception {
		String runbook = Files.readString(RUNBOOK, StandardCharsets.UTF_8).replaceAll("\\s+", " ");
		int start = runbook.indexOf(heading);
		assertThat(start).as("the runbook's entry " + heading).isNotNegative();
		return Pattern.compile("psql \"\\$DATABASE_URL\" -v ON_ERROR_STOP=1 -c \"([^\"]+)\"")
				.matcher(runbook.substring(start, runbook.indexOf(" - **", start))).results().map(match -> match.group(1))
				.toList();
	}

	/** The rows for the consumer of the copies, delivered by the application's own worker; the listings it was asked about. */
	private List<String> deliveredToTheCopies() {
		List<String> asked = new ArrayList<>();
		clock.set(Instant.now().plus(Duration.ofMinutes(10)));
		OutboxScheduling scheduling = new OutboxScheduling(List.of(ListingPhotoCopyAdapter.NAME));
		try {
			worker(OutboxSubscriptions.production(), scheduling, limits(Duration.ofSeconds(10)),
					new ListingPhotoCopyAdapter(asked::add)).deliverConsumer(ListingPhotoCopyAdapter.NAME);
		} finally {
			scheduling.destroy();
		}
		return asked;
	}

	/** The row the application appends for this consumer when the listing changes. */
	private Map<String, Object> appendedRow() {
		jdbc.update("DELETE FROM outbox_events");
		inTransaction(status -> adapter(OutboxSubscriptions.production()).append(ListingChangedEvent.now(listing)));
		return jdbc.queryForMap("SELECT * FROM outbox_events WHERE consumer = ?", ListingPhotoCopyAdapter.NAME);
	}

	private static Map<String, Object> withoutItsOwn(Map<String, Object> row) {
		OWN_TO_A_ROW.forEach(column -> assertThat(row.remove(column)).as(column).isNotNull());
		return row;
	}

	private Instant databaseTime() {
		return jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
	}

	private int eventRows() {
		return jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class);
	}

	private List<String> failedPhotos() {
		return jdbc.queryForList("SELECT photo_id FROM listing_photo_copy_failures WHERE listing_id LIKE ? ORDER BY photo_id",
				String.class, IDS + "%");
	}

	private List<String> ownRows() {
		return jdbc.queryForList("SELECT c::text FROM listing_photo_copies c WHERE listing_id LIKE ?"
				+ " UNION ALL SELECT f::text FROM listing_photo_copy_failures f WHERE listing_id LIKE ?"
				+ " UNION ALL SELECT l::text FROM listings l WHERE id LIKE ? ORDER BY 1", String.class, IDS + "%", IDS + "%",
				IDS + "%");
	}

	/** What the status script printed, by check: each line is check, value and what to expect. */
	private Map<String, String> status() throws Exception {
		ExecResult result = psql(STATUS);
		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		return result.getStdout().lines().map(line -> line.split("\\|", -1)).peek(parts -> assertThat(parts).hasSize(3))
				.collect(Collectors.toMap(parts -> parts[0], parts -> parts[1]));
	}

	private static int number(Map<String, String> status, String check) {
		return Integer.parseInt(status.get(check));
	}

	private String insertListing(String code) {
		String id = id();
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'PUBLISHED', ?, ?, ?)", id, code, id(),
				id(), id(), now, now);
		return id;
	}

	private String insertPhoto(String ofListing) {
		String photo = id();
		jdbc.update("INSERT INTO listing_photos (id, listing_id, uploaded_by, upload_key, photographer_id, captured_on,"
				+ " space_label, taken_at_unit, unit_unoccupied, taken_while_permitted, size_bytes, content_sha256, status,"
				+ " created_at, upload_deadline, received_at, quarantine_key, finished_at) VALUES (?, ?, ?, ?, ?, ?,"
				+ " 'BEDROOM', true, true, true, 1, ?, 'READY', ?, ?, ?, ?, ?)", photo, ofListing, id(), id(), id(),
				Date.valueOf(LocalDate.of(2026, 12, 21)), "a".repeat(64), now, now, now, photo, now);
		return photo;
	}

	/** One copy of a photo in that state, with the times the table asks for in it. */
	private void insertCopy(String photo, String ofListing, char letter, String state, Instant createdAt) {
		Timestamp live = state.equals("LIVE") ? now : null;
		Timestamp removing = state.equals("REMOVING") || state.equals("GONE") ? now : null;
		jdbc.update("INSERT INTO listing_photo_copies (image_id, photo_id, listing_id, state, attempt_no, due_at,"
				+ " lease_token, lease_until, live_at, removing_at, pass_due_at, gone_at, created_at)"
				+ " VALUES (?, ?, ?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?)", imageId(letter), photo, ofListing, state, now,
				live == null ? null : id(), live, live, removing, state.equals("REMOVING") ? now : null,
				state.equals("GONE") ? now : null, Timestamp.from(createdAt));
	}

	private void insertFailure(String photo, String ofListing, String code) {
		jdbc.update("INSERT INTO listing_photo_copy_failures (photo_id, listing_id, code, attempts, failed_at)"
				+ " VALUES (?, ?, ?, 6, ?)", photo, ofListing, code, now);
	}

	/** An image id only this class uses: 31 times 5 and one letter. */
	private static String imageId(char letter) {
		return "5".repeat(31) + letter;
	}

	/** A ULID-shaped id of this class. */
	private String id() {
		return IDS + String.format(Locale.ROOT, "%07d", ++sequence);
	}

	private ExecResult psql(Path script, String... variables) throws Exception {
		return run(List.of(), script, variables);
	}

	private ExecResult psqlReadOnly(Path script, String... variables) throws Exception {
		return run(List.of("env", "PGOPTIONS=-c default_transaction_read_only=on"), script, variables);
	}

	private ExecResult run(List<String> prefix, Path script, String... variables) throws Exception {
		assertThat(Files.isRegularFile(script)).as("script missing: " + script.toAbsolutePath().normalize()).isTrue();
		String inContainer = "/tmp/" + script.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(script), inContainer);
		List<String> command = new ArrayList<>(prefix);
		command.addAll(List.of("psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", database.container().getUsername(), "-d",
				database.name()));
		for (String variable : variables) {
			command.addAll(List.of("-v", variable));
		}
		command.addAll(List.of("-f", inContainer));
		return database.container().execInContainer(command.toArray(String[]::new));
	}
}
