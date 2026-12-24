package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.MountableFile;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.PostgresContainerConfig.PostgresTestDatabase;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;

/**
 * The counts of the runbook (section C3) that are read before the migrations of the landlord record (SV-353), run as
 * written with psql. Other tests share the database, so a count is compared between two runs. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class LandlordSchemaPreflightScriptPostgresTest {

	private static final Path SCRIPT = Path.of("..", "scripts", "ops", "landlord-schema-preflight.sql");
	private static final Path RUNBOOK = Path.of("..", "scripts", "ops", "README.md");
	private static final List<String> CHECKS = List.of("properties", "property_ownerships", "inventory_owner_proofs",
			"inventory_access_logs", "unvalidated_constraints", "invalid_indexes", "owner_rows_disagree",
			"staff_without_phone");
	private static final AtomicInteger SEQUENCE = new AtomicInteger(1);

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PostgresTestDatabase database;

	private final List<String> accounts = new ArrayList<>();
	private final List<String> properties = new ArrayList<>();

	@AfterEach
	void removeRows() {
		for (String id : properties) {
			jdbc.update("DELETE FROM property_ownerships WHERE property_id = ?", id);
			jdbc.update("DELETE FROM properties WHERE id = ?", id);
		}
		for (String id : accounts) {
			jdbc.update("DELETE FROM users WHERE id = ?", id);
		}
	}

	@Test
	void script_anyDatabase_printsTheEightChecksInOrder() throws Exception {
		Map<String, Integer> counts = countsOf(run());

		assertEquals(CHECKS, List.copyOf(counts.keySet()));
		assertEquals(0, counts.get("unvalidated_constraints"));
		assertEquals(0, counts.get("invalid_indexes"));
	}

	/** Section 7 of the runbook times the read of staff phones, so both halves name the roles that the read asks for. */
	@Test
	void staffPhoneReadOfTheRunbook_namesEveryStaffRole() throws Exception {
		String runbook = Files.readString(RUNBOOK);
		String fromEntry = runbook.substring(runbook.indexOf("- **The staff phone read"));
		String entry = fromEntry.substring(0, fromEntry.indexOf("\n- **"));
		List<Set<String>> roles = Pattern.compile("r\\.name IN \\(([^)]*)\\)").matcher(entry).results()
				.map(list -> Set.of(list.group(1).replaceAll("[\\s']", "").split(","))).toList();

		Set<String> staff = RoleName.STAFF.stream().map(RoleName::name).collect(Collectors.toSet());
		assertEquals(List.of(staff, staff), roles);
	}

	@Test
	void script_disagreementAndStaffWithoutPhone_areCounted() throws Exception {
		Map<String, Integer> before = countsOf(run());
		String agreeing = property("01PREFLIGHTOWNER0000000001");
		ownerRow(agreeing, "01PREFLIGHTOWNER0000000001");
		String disagreeing = property("01PREFLIGHTOWNER0000000002");
		ownerRow(disagreeing, "01PREFLIGHTOWNER0000000003");
		for (RoleName role : RoleName.STAFF) {
			account(role, false);
		}
		account(RoleName.TENANT, false);
		account(RoleName.SALE, true);

		String output = run();

		Map<String, Integer> after = countsOf(output);
		assertEquals(before.get("properties") + 2, after.get("properties"));
		assertEquals(before.get("property_ownerships") + 2, after.get("property_ownerships"));
		assertEquals(before.get("owner_rows_disagree") + 1, after.get("owner_rows_disagree"));
		assertEquals(before.get("staff_without_phone") + RoleName.STAFF.size(), after.get("staff_without_phone"));
		for (String id : accounts) {
			assertFalse(output.contains(id), "the output shows an account");
		}
		for (String id : properties) {
			assertFalse(output.contains(id), "the output shows a property");
		}
		assertFalse(output.contains("01PREFLIGHT"), "the output shows an owner");
	}

	private String run() throws Exception {
		assertTrue(Files.isRegularFile(SCRIPT), "script missing: " + SCRIPT.toAbsolutePath().normalize());
		String inContainer = "/tmp/" + SCRIPT.getFileName();
		database.container().copyFileToContainer(MountableFile.forHostPath(SCRIPT), inContainer);
		ExecResult result = database.container().execInContainer("psql", "-X", "-U", database.container().getUsername(),
				"-d", database.name(), "-f", inContainer);
		assertEquals(0, result.getExitCode(), result.getStderr());
		return result.getStdout();
	}

	/** The value of each check, in the order printed; each line is check, value and what is expected. */
	private static Map<String, Integer> countsOf(String output) {
		Map<String, Integer> counts = new LinkedHashMap<>();
		for (String line : output.lines().toList()) {
			String[] fields = line.split("\\|", -1);
			assertEquals(3, fields.length, line);
			assertFalse(fields[2].isBlank(), line);
			counts.put(fields[0], Integer.valueOf(fields[1]));
		}
		return counts;
	}

	private String property(String owner) {
		String id = String.format("preflight-%04d", SEQUENCE.getAndIncrement());
		Timestamp now = Timestamp.from(Instant.now());
		properties.add(id);
		jdbc.update("INSERT INTO properties (id, property_code, title, description, street, ward, district, city,"
				+ " property_type, bedrooms, bathrooms, square_meters, monthly_price, deposit_price, min_rent_months,"
				+ " status, owner_id, created_at, updated_at, created_by, updated_by, version)"
				+ " VALUES (?, ?, 'Preflight', 'Preflight', '1 Preflight', 'Preflight', 'Preflight', 'Da Nang',"
				+ " 'STUDIO', 1, 1, 30, 5000000, 5000000, 6, 'AVAILABLE', ?, ?, ?, 'test', 'test', 0)", id, id, owner,
				now, now);
		return id;
	}

	private void ownerRow(String property, String user) {
		jdbc.update("INSERT INTO property_ownerships (id, property_id, user_id, relation_type, verification_state,"
				+ " valid_from, created_at) VALUES (?, ?, ?, 'OWNER', 'UNVERIFIED', ?, ?)",
				String.format("01PREFLIGHTROW%012d", SEQUENCE.getAndIncrement()), property, user,
				LocalDate.of(2026, 1, 1), Timestamp.from(Instant.now()));
	}

	private void account(RoleName role, boolean deleted) {
		String id = String.format("01PREFLIGHTUSER%011d", SEQUENCE.getAndIncrement());
		Timestamp now = Timestamp.from(Instant.now());
		accounts.add(id);
		jdbc.update("INSERT INTO users (id, full_name, password, kyc_status, user_status, created_date, last_update,"
				+ " deleted_at) VALUES (?, 'Made-up person', 'hashed', 'UNVERIFIED', 'ACTIVE', ?, ?, ?)", id, now, now,
				deleted ? now : null);
		assertEquals(1, jdbc.update("INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?",
				id, role.name()), "no role " + role);
	}
}
