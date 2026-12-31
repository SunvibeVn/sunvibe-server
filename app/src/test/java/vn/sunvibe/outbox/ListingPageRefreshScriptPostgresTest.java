package vn.sunvibe.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.integration.ListingPageSignalAdapter;
import vn.sunvibe.integration.WebListingPagesAdapter;
import vn.sunvibe.listing.core.application.usecase.ListingPageFacts;
import vn.sunvibe.listing.core.application.usecase.ListingPageSignalUseCase;
import vn.sunvibe.shared.outbox.ListingChangedEvent;
import vn.sunvibe.shared.outbox.ListingPagesRefreshEvent;
import vn.sunvibe.shared.outbox.OutboxEvent;

/**
 * The two operator scripts that make the web app drop stored listing pages (listing-detail E07-S4 spec E07S4-D10,
 * E07S4-P8), each run as written with psql in the shared container against this context's database: the row a script writes
 * is the row the application appends for the same event, and an unknown listing is an error that writes nothing. The
 * listing's row is this class's own. Needs Docker.
 */
class ListingPageRefreshScriptPostgresTest extends OutboxPostgresTestBase {

	private static final Path ONE = Path.of("..", "scripts", "ops", "listing-page-refresh-one.sql");
	private static final Path ALL = Path.of("..", "scripts", "ops", "listing-page-refresh-all.sql");
	private static final String LISTING_ID = "01J000000000000000000RFSH1";
	private static final String CODE = "TD-RFSH-2222";
	private static final String CONSUMER = "listing-page";

	/** What two rows of one event may differ in. */
	private static final List<String> OWN_TO_A_ROW = List.of("id", "event_id", "occurred_at", "next_attempt_at");

	@Autowired
	private PostgresTestDatabase database;

	@BeforeEach
	void insertListing() {
		deleteListing();
		Timestamp at = Timestamp.from(Instant.now().truncatedTo(ChronoUnit.MICROS));
		jdbc.update("INSERT INTO listings (id, code, unit_id, transaction_type, agreement_id, state, created_by,"
				+ " created_at, updated_at) VALUES (?, ?, ?, 'LONG_TERM_RENT', ?, 'PUBLISHED', ?, ?, ?)", LISTING_ID, CODE,
				"01J000000000000000000RFSH2", "01J000000000000000000RFSH3", "01J000000000000000000RFSH4", at, at);
	}

	@AfterEach
	void deleteListing() {
		jdbc.update("DELETE FROM listings WHERE id = ?", LISTING_ID);
	}

	@Test
	void refreshOne_knownCode_rowEqualsTheAppendedOne() throws Exception {
		assertWritesTheAppendedRow(ONE, "code=" + CODE, ListingChangedEvent.now(LISTING_ID));
	}

	@Test
	void refreshAll_rowEqualsTheAppendedOne() throws Exception {
		assertWritesTheAppendedRow(ALL, null, ListingPagesRefreshEvent.now());
	}

	/** The address of a page holds the code in lower case, so an operator may copy it from there. */
	@Test
	void refreshOne_lowerCaseCode_sameRow() throws Exception {
		assertWritesTheAppendedRow(ONE, "code=" + CODE.toLowerCase(java.util.Locale.ROOT),
				ListingChangedEvent.now(LISTING_ID));
	}

	@Test
	void refreshOne_unknownOrMissingCode_errorAndNothingWritten() throws Exception {
		for (String variable : new String[] { "code=TD-RFSH-3333", "code=", "code=x' OR code <> '", null }) {
			ExecResult result = psql(ONE, variable);

			assertThat(result.getExitCode()).as("psql's exit code for " + variable).isEqualTo(3);
			assertThat(result.getStderr()).contains("refused: no listing has this code; nothing was written");
			assertThat(count()).as("rows after " + variable).isZero();
		}
	}

	/**
	 * The running application takes both rows: its subscription list knows them, its worker claims them as due and its
	 * consumer accepts their shape, which it checks before anything else and also while the signal is off, as here.
	 */
	@Test
	void refreshedRows_claimedByTheRunningConsumer() throws Exception {
		assertThat(psql(ONE, "code=" + CODE).getExitCode()).isZero();
		assertThat(psql(ALL, null).getExitCode()).isZero();
		clock.set(Instant.now().plus(Duration.ofMinutes(10)));
		OutboxScheduling scheduling = new OutboxScheduling(List.of(CONSUMER));
		try {
			worker(OutboxSubscriptions.production(), scheduling, limits(Duration.ofSeconds(10)),
					new ListingPageSignalAdapter(new NeverAsked(), WebListingPagesAdapter.off())).deliverConsumer(CONSUMER);
		} finally {
			scheduling.destroy();
		}

		assertThat(jdbc.queryForList("SELECT event_type, status, attempts, last_error_code FROM outbox_events"
				+ " ORDER BY event_type")).extracting(row -> row.get("event_type") + " " + row.get("status") + " "
						+ row.get("attempts") + " " + row.get("last_error_code"))
				.containsExactly("listing.listing-changed DONE 1 null", "listing.pages-refresh DONE 1 null");
	}

	private void assertWritesTheAppendedRow(Path script, String variable, OutboxEvent event) throws Exception {
		Instant before = databaseTime();
		ExecResult result = psql(script, variable);
		Instant after = databaseTime();

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		Map<String, Object> written = jdbc.queryForMap("SELECT * FROM outbox_events");
		assertThat((Long) written.get("id")).as("the application's ids are positive").isNegative();
		assertThat((Long) written.get("event_id")).isNegative();
		assertThat(result.getStdout()).as("the row's id is printed").contains(String.valueOf(written.get("id")));
		Instant due = ((Timestamp) written.get("next_attempt_at")).toInstant();
		assertThat(due).isBetween(before, after);
		assertThat(((Timestamp) written.get("occurred_at")).toInstant()).isEqualTo(due);

		jdbc.update("DELETE FROM outbox_events");
		inTransaction(status -> adapter(OutboxSubscriptions.production()).append(event));
		// the application writes a row for each consumer of the event, the script the one of the web app's pages
		Map<String, Object> appended = jdbc.queryForMap("SELECT * FROM outbox_events WHERE consumer = ?", CONSUMER);
		OWN_TO_A_ROW.forEach(column -> {
			assertThat(written.remove(column)).as(column).isNotNull();
			appended.remove(column);
		});
		assertThat(written).isEqualTo(appended).containsEntry("consumer", CONSUMER);
	}

	private Instant databaseTime() {
		return jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
	}

	private int count() {
		return jdbc.queryForObject("SELECT count(*) FROM outbox_events", Integer.class);
	}

	private ExecResult psql(Path script, String variable) throws Exception {
		assertThat(Files.isRegularFile(script)).as("script missing: " + script.toAbsolutePath().normalize()).isTrue();
		String inContainer = "/tmp/" + script.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(script), inContainer);
		List<String> command = new ArrayList<>(List.of("psql", "-v", "ON_ERROR_STOP=1", "-U",
				database.container().getUsername(), "-d", database.name()));
		if (variable != null) {
			command.addAll(List.of("-v", variable));
		}
		command.addAll(List.of("-f", inContainer));
		return database.container().execInContainer(command.toArray(String[]::new));
	}

	/** While the signal is off no listing is read. */
	private static final class NeverAsked implements ListingPageSignalUseCase {

		@Override
		public Optional<String> pageCode(String listingId) {
			throw new AssertionError("read while the signal is off");
		}

		@Override
		public ListingPageFacts pageFacts(String listingId) {
			throw new AssertionError("read while the signal is off");
		}
	}
}
