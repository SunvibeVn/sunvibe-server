package vn.sunvibe.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.shared.outbox.UnitAdvertisingChangedEvent;

/**
 * The runbook scripts of the outbox (E05-S5b spec 4.9, S5b-D10, S5b-AC-12), each run as written with psql in the shared
 * container against this context's database. Needs Docker.
 */
class OutboxRunbookScriptPostgresTest extends OutboxPostgresTestBase {

	private static final Path LIST = Path.of("..", "scripts", "ops", "outbox-dead-list.sql");
	private static final Path REQUEUE_ROW = Path.of("..", "scripts", "ops", "outbox-requeue-dead-row.sql");
	private static final Path REQUEUE_CONSUMER = Path.of("..", "scripts", "ops", "outbox-requeue-dead-consumer.sql");
	private static final Path RETRYING = Path.of("..", "scripts", "ops", "outbox-retrying-list.sql");
	private static final Path END_ROW = Path.of("..", "scripts", "ops", "listing-page-end-row.sql");

	@Autowired
	private PostgresTestDatabase database;

	@Test
	void requeueDeadRow_onlyThatRow() throws Exception {
		long target = insertRow("x", "DEAD", "CONSUMER_ERROR", 10);
		long otherDead = insertRow("x", "DEAD", "DELIVERY_TIMEOUT", 10);
		long pending = insertRow("x", "PENDING", "CONSUMER_ERROR", 3);

		ExecResult result = psql(REQUEUE_ROW, "row_id=" + target);

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		Map<String, Object> requeued = row(target);
		assertThat(requeued.get("status")).isEqualTo("PENDING");
		assertThat(requeued.get("attempts")).isEqualTo(0);
		assertThat(requeued.get("lease_token")).isNull();
		assertThat(requeued.get("last_error_code")).isNull();
		assertThat(requeued.get("next_attempt_at")).isNotNull();
		assertThat(row(otherDead).get("status")).isEqualTo("DEAD");
		assertThat(row(otherDead).get("last_error_code")).isEqualTo("DELIVERY_TIMEOUT");
		assertThat(row(pending).get("attempts")).isEqualTo(3);
		assertThat(row(pending).get("last_error_code")).isEqualTo("CONSUMER_ERROR");
	}

	@Test
	void requeueDeadConsumer_onlyThatConsumersDeadRows() throws Exception {
		long deadX1 = insertRow("x", "DEAD", "CONSUMER_ERROR", 10);
		long deadX2 = insertRow("x", "DEAD", "DELIVERY_TIMEOUT", 10);
		long deadY = insertRow("y", "DEAD", "CONSUMER_ERROR", 10);
		long pendingX = insertRow("x", "PENDING", "CONSUMER_ERROR", 4);

		ExecResult result = psql(REQUEUE_CONSUMER, "consumer=x");

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		for (long id : List.of(deadX1, deadX2)) {
			Map<String, Object> requeued = row(id);
			assertThat(requeued.get("status")).isEqualTo("PENDING");
			assertThat(requeued.get("attempts")).isEqualTo(0);
			assertThat(requeued.get("last_error_code")).isNull();
		}
		assertThat(row(deadY).get("status")).isEqualTo("DEAD");
		assertThat(row(pendingX).get("attempts")).isEqualTo(4);
		assertThat(row(pendingX).get("last_error_code")).isEqualTo("CONSUMER_ERROR");
	}

	@Test
	void listDead_noPayload() throws Exception {
		long dead = insertRow("x", "DEAD", "CONSUMER_ERROR", 10);
		insertRow("x", "PENDING", null, 0);

		ExecResult result = psql(LIST, null);

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		assertThat(result.getStdout()).contains(String.valueOf(dead), "CONSUMER_ERROR")
				.doesNotContain("payload").doesNotContain("aggregate_id").doesNotContain(UNIT_ID)
				.contains("(1 row)");
	}

	/** listing-detail E07-S4 spec E07S4-D16: what still retries, of every consumer; a row that waits for its time does not. */
	@Test
	void listRetrying_onlyFailedPendingRows_noPayload() throws Exception {
		long failing = insertRow("listing-page", "PENDING", "CONSUMER_ERROR", 7);
		long failingOther = insertRow("x", "PENDING", "DELIVERY_TIMEOUT", 2);
		long waiting = insertRow("listing-page", "PENDING", null, 0);
		long dead = insertRow("x", "DEAD", "CONSUMER_ERROR", 10);

		ExecResult result = psql(RETRYING, null);

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		assertThat(result.getStdout()).contains(String.valueOf(failing), "listing-page", "CONSUMER_ERROR",
				String.valueOf(failingOther), "DELIVERY_TIMEOUT", UnitAdvertisingChangedEvent.TYPE, "(2 rows)")
				.doesNotContain(String.valueOf(waiting)).doesNotContain(String.valueOf(dead))
				.doesNotContain("payload").doesNotContain("aggregate_id").doesNotContain(UNIT_ID);
		assertThat(count()).as("read-only").isEqualTo(4);
	}

	@Test
	void endListingPageRow_onlyThatRow() throws Exception {
		long target = insertRow("listing-page", "PENDING", "CONSUMER_ERROR", 37);
		long alsoFailing = insertRow("listing-page", "PENDING", "CONSUMER_ERROR", 3);

		ExecResult result = psql(END_ROW, "row_id=" + target);

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		assertThat(result.getStdout()).contains(String.valueOf(target), UnitAdvertisingChangedEvent.TYPE, "37",
				"CONSUMER_ERROR").doesNotContain(UNIT_ID);
		assertThat(jdbc.queryForList("SELECT id FROM outbox_events", Long.class)).containsExactly(alsoFailing);
	}

	/** Nothing but a page signal that failed and is still tried may go; what else is named stays, with an error. */
	@Test
	void endListingPageRow_otherConsumerDeadOrNeverFailed_errorAndNothingDeleted() throws Exception {
		long otherConsumer = insertRow("listing-unit-advertising", "PENDING", "CONSUMER_ERROR", 3);
		long dead = insertRow("listing-page", "DEAD", "NO_CONSUMER", 0);
		long neverFailed = insertRow("listing-page", "PENDING", null, 0);

		for (String variable : new String[] { "row_id=" + otherConsumer, "row_id=" + dead, "row_id=" + neverFailed,
				"row_id=1", null }) {
			ExecResult result = psql(END_ROW, variable);

			assertThat(result.getExitCode()).as("psql's exit code for " + variable).isEqualTo(3);
			assertThat(result.getStderr()).contains("refused:").contains("nothing was deleted");
			assertThat(count()).as("rows after " + variable).isEqualTo(3);
		}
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

	private long insertRow(String consumer, String status, String lastErrorCode, int attempts) {
		long id = snowflake.generateId();
		OffsetDateTime at = OffsetDateTime.ofInstant(START.minus(Duration.ofDays(1)), ZoneOffset.UTC);
		jdbc.update("INSERT INTO outbox_events (id, event_id, event_type, event_version, consumer, source_module,"
				+ " aggregate_type, aggregate_id, payload, occurred_at, status, attempts, next_attempt_at, last_error_code)"
				+ " VALUES (?, ?, ?, 1, ?, 'brokerage', 'unit', ?, CAST(? AS jsonb), ?, ?, ?, ?, ?)",
				id, id, UnitAdvertisingChangedEvent.TYPE, consumer, UNIT_ID, "{\"unitId\":\"" + UNIT_ID + "\"}", at,
				status, attempts, at, lastErrorCode);
		return id;
	}

	private Map<String, Object> row(long id) {
		return jdbc.queryForMap("SELECT * FROM outbox_events WHERE id = ?", id);
	}
}
