package vn.sunvibe.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;

/**
 * The first-administrator script of the runbook (SV-142; auth-email-access hardening spec HO-7), run as written with psql:
 * a first run only shows the account, a second one with its id grants {@code SUPER_ADMIN} and writes the audit event, and
 * nothing is granted once an account holds the role.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class GrantFirstSuperAdminScriptPostgresTest {

	private static final Path SCRIPT = Path.of("..", "scripts", "ops", "grant-first-super-admin.sql");
	private static final AtomicInteger SEQUENCE = new AtomicInteger(1);

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PostgresTestDatabase database;

	@Autowired
	private TransactionTemplate transaction;

	private final List<String> created = new ArrayList<>();

	@BeforeEach
	void noSuperAdminYet() {
		jdbc.update("DELETE FROM user_roles WHERE role_id = (SELECT id FROM roles WHERE name = 'SUPER_ADMIN')");
	}

	@AfterEach
	void removeAccounts() {
		for (String id : created) {
			jdbc.update("DELETE FROM auth_audit_events WHERE user_id = ?", id);
			jdbc.update("DELETE FROM users WHERE id = ?", id);
		}
	}

	@Test
	void withoutConfirm_showsTheAccount_grantsNothing() throws Exception {
		String id = user("first.look@example.com", "ACTIVE", true);

		ExecResult result = psql("email= First.Look@Example.com ");

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		assertThat(result.getStdout()).contains(id).doesNotContainIgnoringCase("first.look");
		assertThat(result.getStderr()).contains("nothing was granted");
		assertThat(roles(id)).isEmpty();
	}

	@Test
	void withConfirm_grantsTheRoleAndWritesTheAuditEvent() throws Exception {
		String id = user("the.owner@example.com", "ACTIVE", true);

		ExecResult result = psql("email=the.owner@example.com", "confirm=" + id);

		assertThat(result.getExitCode()).as(result.getStderr()).isZero();
		assertThat(roles(id)).containsExactly("SUPER_ADMIN");
		Map<String, Object> event = jdbc.queryForMap("SELECT * FROM auth_audit_events WHERE user_id = ?", id);
		assertThat(event.get("event_type")).isEqualTo("ROLE_GRANTED");
		assertThat((String) event.get("details")).startsWith("role=SUPER_ADMIN;").doesNotContain("the.owner");
		assertThat((Long) event.get("id")).as("no id the application generates").isNegative();
	}

	@Test
	void aSuperAdminExists_refusedForEveryAccount() throws Exception {
		String first = user("holder@example.com", "ACTIVE", true);
		String other = user("other@example.com", "ACTIVE", true);
		assertThat(psql("email=holder@example.com", "confirm=" + first).getExitCode()).isZero();

		ExecResult result = psql("email=other@example.com", "confirm=" + other);

		assertThat(result.getExitCode()).isEqualTo(3);
		assertThat(result.getStderr()).contains("already holds SUPER_ADMIN");
		assertThat(roles(other)).isEmpty();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_audit_events WHERE user_id IN (?, ?)", Integer.class,
				first, other)).isEqualTo(1);
	}

	@Test
	void accountThatMayNotGetIt_refused() throws Exception {
		String locked = user("locked@example.com", "LOCK", true);
		String unverified = user("unverified@example.com", "ACTIVE", false);

		for (String[] variables : new String[][] {
				{ "email=locked@example.com", "confirm=" + locked },
				{ "email=unverified@example.com", "confirm=" + unverified },
				{ "email=nobody@example.com" },
				{ "email=" },
				{ "email=x' OR '1'='1" },
				{} }) {
			ExecResult result = psql(variables);
			assertThat(result.getExitCode()).as(String.join(" ", variables)).isEqualTo(3);
		}
		assertThat(roles(locked)).isEmpty();
		assertThat(roles(unverified)).isEmpty();
	}

	@Test
	void confirmOfAnotherAccount_refused() throws Exception {
		String asked = user("asked@example.com", "ACTIVE", true);
		String other = user("confirmed@example.com", "ACTIVE", true);

		ExecResult result = psql("email=asked@example.com", "confirm=" + other);

		assertThat(result.getExitCode()).isEqualTo(3);
		assertThat(result.getStderr()).contains("not the id of this account");
		assertThat(roles(asked)).isEmpty();
		assertThat(roles(other)).isEmpty();
	}

	/** The table lock comes before the check: a run beside an unfinished grant never decides on what it cannot see. */
	@Test
	void anotherGrantNotCommittedYet_waitsThenGivesUp() {
		String first = user("racer.one@example.com", "ACTIVE", true);
		String second = user("racer.two@example.com", "ACTIVE", true);

		ExecResult result = transaction.execute(status -> {
			jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = 'SUPER_ADMIN'", first);
			try {
				return psql("email=racer.two@example.com", "confirm=" + second);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});

		assertThat(result.getExitCode()).isEqualTo(3);
		assertThat(result.getStderr()).contains("lock timeout");
		assertThat(roles(second)).isEmpty();
	}

	@Test
	void roleRowMissing_refusedWithoutAuditEvent() throws Exception {
		String id = user("no.role@example.com", "ACTIVE", true);
		jdbc.update("UPDATE roles SET name = 'SUPER_ADMIN_AWAY' WHERE name = 'SUPER_ADMIN'");
		try {
			ExecResult result = psql("email=no.role@example.com", "confirm=" + id);

			assertThat(result.getExitCode()).isEqualTo(3);
			assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_audit_events WHERE user_id = ?", Integer.class, id))
					.isZero();
		} finally {
			jdbc.update("UPDATE roles SET name = 'SUPER_ADMIN' WHERE name = 'SUPER_ADMIN_AWAY'");
		}
	}

	private ExecResult psql(String... variables) throws Exception {
		assertThat(Files.isRegularFile(SCRIPT)).as("script missing: " + SCRIPT.toAbsolutePath().normalize()).isTrue();
		String inContainer = "/tmp/" + SCRIPT.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(SCRIPT), inContainer);
		List<String> command = new ArrayList<>(List.of("psql", "-X", "-U", database.container().getUsername(), "-d",
				database.name()));
		for (String variable : variables) {
			command.addAll(List.of("-v", variable));
		}
		command.addAll(List.of("-f", inContainer));
		return database.container().execInContainer(command.toArray(String[]::new));
	}

	private String user(String email, String status, boolean verified) {
		String id = String.format("01FIRSTADMIN%014d", SEQUENCE.getAndIncrement());
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.update("INSERT INTO users (id, full_name, email, email_key, email_verified_at, password, kyc_status, user_status,"
				+ " created_date, last_update) VALUES (?, 'Made-up person', ?, ?, ?, 'hashed', 'UNVERIFIED', ?, ?, ?)", id, email,
				email, verified ? now : null, status, now, now);
		created.add(id);
		return id;
	}

	private List<String> roles(String userId) {
		return jdbc.queryForList("SELECT r.name FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = ?",
				String.class, userId);
	}
}
