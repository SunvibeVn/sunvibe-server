package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import vn.sunvibe.PostgresContainerConfig;

/**
 * The schema of a landlord who signs on paper only (property-create paper-owner spec 8, PS-38) on a PostgreSQL of its
 * own. The set-up migrates to the version before the first file and then file by file; before the first and after each
 * one it writes what the server of before these files writes, because a deploy may stop after any of them. The tests
 * then run on the last version: what 4.2 to 4.10 of the spec store is accepted, and everything else is refused by the
 * constraint the case names. Without Spring; needs Docker, like {@code FlywayPostgresMigrationTest}.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LandlordPartySchemaPostgresTest {

	/** The files of spec 8.3 in their order, by Flyway description, because their versions may still change. */
	private static final List<String> FILES = List.of(
			"create landlord parties",
			"create landlord party history",
			"create inventory owner withdrawals",
			"add party to inventory owner proofs",
			"validate inventory owner proofs party",
			"index inventory owner proofs party id",
			"index inventory owner proofs recorded by user id",
			"index inventory owner proofs file reference",
			"index inventory owner proofs typed recorded at",
			"add party to property ownerships",
			"validate property ownerships party",
			"index property ownerships party id",
			"allow null properties owner id",
			"validate properties owner present",
			"create inventory case owner answers",
			"add party to inventory access logs",
			"index inventory access logs landlord lead",
			"index inventory access logs landlord user");
	/** The rules about the end of a record and of a proof, a later deploy: no other file comes between these three. */
	private static final List<String> END_FILES = List.of(
			"add landlord parties forgotten check",
			"add inventory owner proofs end checks",
			"validate landlord end checks");

	/** What a landlord answers about old confirmations: a later deploy again. */
	private static final List<String> ANSWER_FILES = List.of("create inventory old confirmation answers");

	// The columns the server of before these files writes: constants, because its entities change with a later slice.
	private static final List<String> OLD_PROOF_COLUMNS = List.of("id", "intake_id", "request_id", "lead_id",
			"intent_cycle", "checklist_id", "user_id", "scope_hash", "statement_version", "confirmed_at",
			"withdrawn_at", "voided_at", "owner_check", "sign_in_losses", "phrase_hash", "phrase_expires_at",
			"phrase_failed_attempts", "owner_check_by_user_id", "owner_check_basis", "owner_check_at");
	private static final List<String> OLD_PROPERTY_COLUMNS = List.of("id", "property_code", "title", "description",
			"street", "ward", "district", "city", "postal_code", "latitude", "longitude", "property_type", "bedrooms",
			"bathrooms", "square_meters", "monthly_price", "deposit_price", "min_rent_months", "status", "owner_id",
			"asset_type", "rental_layout", "intake_id", "ward_code", "address_norm", "created_at", "updated_at",
			"created_by", "updated_by", "version");
	private static final List<String> OLD_OWNERSHIP_COLUMNS = List.of("id", "property_id", "user_id", "relation_type",
			"verification_state", "valid_from", "valid_to", "created_at");
	private static final List<String> OLD_ACCESS_LOG_COLUMNS = List.of("user_id", "lead_id", "intake_id", "case_id",
			"action", "accessed_at");

	private static final List<String> NEW_PROOF_COLUMNS = List.of("party_id", "party_stops", "document_type",
			"document_date", "file_reference", "name_on_document", "typed_phone", "recorded_by_user_id", "recorded_at",
			"check_method", "numbers_used", "lead_sent_by", "refusal_reason", "corrected_at", "cancelled_at",
			"cancelled_by_user_id", "cancel_basis", "typed_cleared_at");
	private static final List<String> PARTY_COLUMNS = List.of("id", "full_name", "phone", "state", "stops",
			"checked_at", "recheck_since", "pending_name", "pending_phone", "created_by_user_id", "name_by_user_id",
			"phone_by_user_id", "pending_name_by_user_id", "pending_phone_by_user_id", "discarded_at", "forgotten_at",
			"version", "created_at", "updated_at");
	private static final List<String> HISTORY_TYPES = List.of("CREATED", "NAME_OR_PHONE_CORRECTED", "ACCEPTED",
			"ACCEPTANCE_CANCELLED", "EVIDENCE_CORRECTED", "CONTACT_CHANGED", "PHONE_RELEASED", "CONTACT_ACCEPTED",
			"CONTACT_KEPT", "STOPPED", "LEAD_PHONE_DROPPED", "LEAD_PHONE_RESTORED", "LEAD_SENT_BY_STAFF", "DISCARDED",
			"FORGOTTEN");
	private static final Set<String> CHECK_TYPES = Set.of("ACCEPTED", "CONTACT_ACCEPTED", "CONTACT_KEPT");
	private static final List<String> NUMBERS_USED = List.of("LEAD_PHONE", "LANDLORD_PHONE", "ORIGINAL_DOCUMENT_PHONE",
			"LEAD_PHONE,LANDLORD_PHONE", "LEAD_PHONE,ORIGINAL_DOCUMENT_PHONE", "LANDLORD_PHONE,ORIGINAL_DOCUMENT_PHONE",
			"LEAD_PHONE,LANDLORD_PHONE,ORIGINAL_DOCUMENT_PHONE");

	private static final OffsetDateTime T0 = OffsetDateTime.of(2026, 12, 1, 9, 0, 0, 0, ZoneOffset.UTC);
	private static final LocalDate DAY = LocalDate.of(2026, 12, 1);
	private static final String HASH = "a".repeat(64);
	private static final String SALE = "01LPSSALE00000000000000001";
	private static final String MANAGER = "01LPSMNGR00000000000000001";
	private static final String OWNER = "01LPSOWNR00000000000000001";

	private static final String ACCEPTED = "accepted";
	private static final String PROOF_CHECK = "chk_inventory_owner_proofs_owner";
	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([^\"]+)\"");
	private static final Pattern COLUMN_NAME = Pattern.compile("null value in column \"([^\"]+)\"");

	/** A row and what the database answers: "accepted", the constraint that refuses it, or "not null" and a column. */
	private record Case(String name, Map<String, Object> row, String expected) {
	}

	private final PostgreSQLContainer postgres = new PostgreSQLContainer(PostgresContainerConfig.IMAGE);
	private final AtomicInteger sequence = new AtomicInteger(1000);
	private final Map<String, MigrationInfo> migrations = new LinkedHashMap<>();
	private final List<String> steps = new ArrayList<>();
	private final List<String> findings = new ArrayList<>();
	private JdbcTemplate jdbc;
	private MigrationVersion beforeEndFiles;
	private MigrationVersion beforeAnswerFiles;
	private List<Map<String, Object>> proofsBefore;
	private List<Map<String, Object>> ownersBefore;
	private List<Map<String, Object>> ownershipsBefore;

	@BeforeAll
	void migrateFileByFile() {
		postgres.start();
		DriverManagerDataSource dataSource = dataSourceOf(postgres.getDatabaseName());
		jdbc = new JdbcTemplate(dataSource);
		MigrationVersion before = readMigrations(dataSource);

		migrate(dataSource, before);
		oldServerWrites("before");
		proofsBefore = jdbc.queryForList("SELECT * FROM inventory_owner_proofs ORDER BY id");
		ownersBefore = jdbc.queryForList("SELECT id, owner_id FROM properties ORDER BY id");
		ownershipsBefore = jdbc.queryForList("SELECT id, user_id FROM property_ownerships ORDER BY id");
		for (String file : FILES) {
			int applied = migrate(dataSource, migrations.get(file).getVersion());
			if (applied != 1) {
				findings.add(file + ": migrate: " + applied + " files ran instead of one");
			}
			steps.add(file);
			oldServerWrites(file);
		}
		migrate(dataSource, MigrationVersion.LATEST);
	}

	@AfterAll
	void stop() {
		postgres.stop();
	}

	// ==================== a deploy that stops after any file (spec 8.3) ====================

	@Test
	void oldServer_everyPrefix_writesAsBefore() {
		assertEquals(FILES, steps);
		assertEquals(List.of(), findings);
	}

	/** Paper-owner spec 8.3: a blocked lock fails the start instead of stalling the queries behind it. */
	@Test
	void files_thatLockAnExistingTable_setTheLockTimeout() {
		for (String file : FILES.subList(1, FILES.size())) {
			assertEquals("SET LOCAL lock_timeout = '5s'", firstStatementOf(file), file);
		}
		Stream.concat(END_FILES.stream(), ANSWER_FILES.stream())
				.forEach(file -> assertEquals("SET LOCAL lock_timeout = '5s'", firstStatementOf(file), file));
	}

	/** Review focus 5: the file gives up on a busy table, leaves nothing behind and runs again later. */
	@Test
	void file_onABusyTable_failsAndRunsAgain() throws Exception {
		jdbc.execute("CREATE DATABASE busy_table");
		DriverManagerDataSource dataSource = dataSourceOf("busy_table");
		JdbcTemplate busy = new JdbcTemplate(dataSource);
		MigrationVersion file = migrations.get("allow null properties owner id").getVersion();
		migrate(dataSource, migrations.get("index property ownerships party id").getVersion());
		Map<String, Object> property = legacyProperty();
		insert(busy, "properties", property);

		ExecutorService runner = Executors.newSingleThreadExecutor();
		try (Connection holder = dataSource.getConnection()) {
			holder.setAutoCommit(false);
			try (Statement read = holder.createStatement()) {
				read.executeQuery("SELECT count(*) FROM properties").close();
			}
			ExecutionException failure = assertThrows(ExecutionException.class,
					() -> runner.submit(() -> migrate(dataSource, file)).get(20, TimeUnit.SECONDS));

			assertEquals("55P03", sqlStateIn(failure));
			assertEquals(0, historyRows(busy, file));
			assertEquals(1, busy.update("UPDATE properties SET title = 'still writable' WHERE id = ?",
					property.get("id")));
			holder.rollback();
		} finally {
			runner.shutdownNow();
		}

		assertEquals(1, migrate(dataSource, file));
		assertEquals(1, historyRows(busy, file));
	}

	@Test
	void migrate_rowsOfToday_keptWithoutPaperValues() {
		assertFalse(proofsBefore.isEmpty());
		for (Map<String, Object> before : proofsBefore) {
			Map<String, Object> expected = new LinkedHashMap<>(before);
			NEW_PROOF_COLUMNS.forEach(column -> expected.put(column, null));

			assertEquals(expected, jdbc.queryForMap("SELECT * FROM inventory_owner_proofs WHERE id = ?",
					before.get("id")));
		}
	}

	@Test
	void migrate_rowsOfToday_keepTheirOwner() {
		assertFalse(ownersBefore.isEmpty());
		assertFalse(ownershipsBefore.isEmpty());
		for (Map<String, Object> before : ownersBefore) {
			assertEquals(before, jdbc.queryForMap("SELECT id, owner_id FROM properties WHERE id = ?",
					before.get("id")));
		}
		for (Map<String, Object> before : ownershipsBefore) {
			assertEquals(with(before, "party_id", null), jdbc.queryForMap(
					"SELECT id, user_id, party_id FROM property_ownerships WHERE id = ?", before.get("id")));
		}
	}

	@Test
	void schema_everyNewObject_isValid() {
		assertEquals(List.of(), jdbc.queryForList("SELECT conrelid::regclass::text || '.' || conname FROM pg_constraint"
				+ " WHERE NOT convalidated", String.class));
		assertEquals(List.of(), jdbc.queryForList("SELECT indexrelid::regclass::text FROM pg_index"
				+ " WHERE NOT (indisvalid AND indisready)", String.class));
		assertEquals(List.of(), jdbc.queryForList("SELECT c.conrelid::regclass::text || '.' || c.conname"
				+ " FROM pg_constraint c WHERE c.contype = 'f' AND c.conrelid IN ('landlord_parties'::regclass,"
				+ " 'landlord_party_history'::regclass, 'inventory_owner_withdrawals'::regclass,"
				+ " 'inventory_case_owner_answers'::regclass, 'inventory_owner_proofs'::regclass,"
				+ " 'inventory_old_confirmation_answers'::regclass,"
				+ " 'property_ownerships'::regclass) AND NOT EXISTS (SELECT 1 FROM pg_index i"
				+ " WHERE i.indrelid = c.conrelid AND i.indkey[0] = c.conkey[1])", String.class));
	}

	/** Every index the files create, as PostgreSQL reads it back, against the text of spec 8.3. */
	@Test
	void schema_everyNewIndex_hasItsColumnsAndPredicate() {
		String tried = " WHERE action IN (LANDLORD_EVIDENCE_TRIED, LANDLORD_CONTACT_TRIED, LANDLORD_PHONE_REFUSED,"
				+ " PAPER_CHECK_DENIED)";
		Map<String, String> expected = new TreeMap<>(Map.ofEntries(
				Map.entry("uq_landlord_parties_phone", "(phone) WHERE (discarded_at IS NULL)"),
				Map.entry("uq_landlord_parties_pending_phone", "(pending_phone) WHERE (pending_phone IS NOT NULL)"),
				Map.entry("idx_landlord_parties_to_forget", "(discarded_at) WHERE ((discarded_at IS NOT NULL)"
						+ " AND ((full_name IS NOT NULL) OR (phone IS NOT NULL)))"),
				Map.entry("idx_landlord_parties_discarded_phone", "(phone) WHERE (discarded_at IS NOT NULL)"),
				Map.entry("idx_landlord_parties_unchecked",
						"(id) WHERE ((checked_at IS NULL) AND (discarded_at IS NULL))"),
				Map.entry("idx_landlord_party_history_party_id", "(party_id)"),
				Map.entry("idx_landlord_party_history_lead_id", "(lead_id)"),
				Map.entry("idx_inventory_owner_withdrawals_intake_id", "(intake_id)"),
				Map.entry("idx_inventory_owner_withdrawals_lead_recorded", "(lead_id, recorded_at)"),
				Map.entry("idx_inventory_owner_proofs_party_id", "(party_id)"),
				Map.entry("idx_inventory_owner_proofs_recorded_by_user_id", "(recorded_by_user_id)"),
				Map.entry("idx_inventory_owner_proofs_file_reference", "(file_reference)"),
				Map.entry("idx_inventory_owner_proofs_typed_recorded_at",
						"(recorded_at) WHERE (typed_phone IS NOT NULL)"),
				Map.entry("idx_property_ownerships_party_id", "(party_id)"),
				Map.entry("idx_inventory_case_owner_answers_case_id", "(case_id)"),
				Map.entry("idx_inventory_case_owner_answers_waiting_proof_id", "(waiting_proof_id)"),
				Map.entry("idx_inventory_case_owner_answers_waiting_party_id", "(waiting_party_id)"),
				Map.entry("idx_inventory_case_owner_answers_other_party_id", "(other_party_id)"),
				Map.entry("idx_inventory_case_owner_answers_target_party_id", "(target_party_id)"),
				Map.entry("idx_inventory_access_logs_landlord_lead", "(lead_id, accessed_at)" + tried),
				Map.entry("idx_inventory_access_logs_landlord_user", "(user_id, accessed_at)" + tried)));

		Map<String, String> actual = new TreeMap<>();
		Pattern created = Pattern.compile("CREATE (?:UNIQUE )?INDEX (\\w+)");
		for (String file : FILES) {
			Matcher index = created.matcher(sqlOf(file));
			while (index.find()) {
				actual.put(index.group(1), definitionOf(index.group(1)));
			}
		}
		assertEquals(expected, actual);
	}

	// ==================== the record (spec 4.2, 8.4; file 1) ====================

	@Test
	void landlordParty_statesOf42_accepted() {
		assertOutcomes("landlord_parties", statesOf42());
	}

	@Test
	void landlordParty_forbiddenStates_refused() {
		assertOutcomes("landlord_parties", List.of(
				new Case("another state", with(party(), "state", "PAUSED"), "chk_landlord_parties_state"),
				new Case("a phone in another form", with(party(), "phone", "0901234567"), "chk_landlord_parties_phone"),
				new Case("a pending phone in another form", with(inRecheck(), "pending_phone", "0901234567"),
						"chk_landlord_parties_pending_phone"),
				new Case("a pending name without the mark", with(verified(), "pending_name", "Tran Thi B",
						"pending_name_by_user_id", SALE), "chk_landlord_parties_pending_recheck"),
				new Case("verified, no phone, no mark", with(verified(), "phone", null, "phone_by_user_id", null),
						"chk_landlord_parties_phone_present"),
				new Case("no name, not forgotten", with(party(), "full_name", null, "name_by_user_id", null),
						"chk_landlord_parties_name_present"),
				new Case("discarded and verified", with(verified(), "discarded_at", T0),
						"chk_landlord_parties_discarded_unchecked"),
				new Case("discarded in recheck", with(party(), "discarded_at", T0, "recheck_since", T0),
						"chk_landlord_parties_discarded_unchecked"),
				new Case("a name nobody typed", with(party(), "name_by_user_id", null), "chk_landlord_parties_typers"),
				new Case("a phone nobody typed", with(party(), "phone_by_user_id", null),
						"chk_landlord_parties_typers"),
				new Case("a pending name nobody typed", with(inRecheck(), "pending_name_by_user_id", null),
						"chk_landlord_parties_typers"),
				new Case("a pending phone nobody typed", with(inRecheck(), "pending_phone_by_user_id", null),
						"chk_landlord_parties_typers")));
	}

	/** Review focus 3: the phone of a discarded record is free. */
	@Test
	void landlordParty_phone_oneLiveHolderOnly() {
		Map<String, Object> first = party();
		Map<String, Object> second = with(party(), "phone", first.get("phone"));
		insert("landlord_parties", first);
		assertEquals("uq_landlord_parties_phone", outcomeOf(() -> insert("landlord_parties", second)));

		jdbc.update("UPDATE landlord_parties SET discarded_at = ? WHERE id = ?", T0, first.get("id"));

		assertEquals(ACCEPTED, outcomeOf(() -> insert("landlord_parties", second)));
	}

	@Test
	void landlordParty_pendingPhone_onePerNumber() {
		Map<String, Object> first = inRecheck();
		insert("landlord_parties", first);

		assertEquals("uq_landlord_parties_pending_phone", outcomeOf(() -> insert("landlord_parties",
				with(inRecheck(), "pending_phone", first.get("pending_phone")))));
	}

	// ==================== the insert-only rows (spec 4.2, 4.7, 8.1, 8.4; files 2 and 3) ====================

	@Test
	void history_eachType_needsItsFacts() {
		List<Case> cases = new ArrayList<>();
		for (String type : HISTORY_TYPES) {
			for (Map<String, Object> facts : factsOf(type)) {
				cases.add(new Case(type + " " + facts.keySet(), history(type, facts), ACCEPTED));
				for (String fact : facts.keySet()) {
					cases.add(new Case(type + " without " + fact, with(history(type, facts), fact, null),
							"chk_landlord_party_history_" + ruleOf(type, fact)));
				}
			}
		}
		for (String type : CHECK_TYPES) {
			cases.add(new Case(type + " in person with numbers", with(history(type, factsOf(type).getLast()),
					"numbers_used", "LEAD_PHONE"), "chk_landlord_party_history_check"));
		}
		assertOutcomes("landlord_party_history", cases);
	}

	@Test
	void withdrawal_withoutOneOfItsFacts_refused() {
		List<Case> cases = withdrawal().keySet().stream()
				.map(column -> new Case("without " + column, with(withdrawal(), column, null), "not null " + column))
				.toList();

		assertEquals(8, cases.size());
		assertOutcomes("inventory_owner_withdrawals", cases);
	}

	@Test
	void insertOnlyRows_valuesOutsideTheirLists_refused() {
		assertOutcomes("landlord_party_history", List.of(
				new Case("type", with(created(), "type", "RENAMED"), "chk_landlord_party_history_type"),
				new Case("check_method", with(created(), "check_method", "EMAIL"),
						"chk_landlord_party_history_check_method"),
				new Case("a number nobody knows", with(created(), "numbers_used", "FAX"),
						"chk_landlord_party_history_numbers_used"),
				new Case("numbers in another order", with(created(), "numbers_used", "LANDLORD_PHONE,LEAD_PHONE"),
						"chk_landlord_party_history_numbers_used"),
				new Case("no number as an empty text", with(created(), "numbers_used", ""),
						"chk_landlord_party_history_numbers_used"),
				new Case("lead_sent_by", with(created(), "lead_sent_by", "NOBODY"),
						"chk_landlord_party_history_lead_sent_by"),
				new Case("channel", with(created(), "channel", "FAX"), "chk_landlord_party_history_channel"),
				new Case("informant", with(created(), "informant", "NOBODY"),
						"chk_landlord_party_history_informant")));
		assertOutcomes("inventory_owner_withdrawals", List.of(
				new Case("channel", with(withdrawal(), "channel", "FAX"), "chk_inventory_owner_withdrawals_channel"),
				new Case("informant", with(withdrawal(), "informant", "NOBODY"),
						"chk_inventory_owner_withdrawals_informant")));
	}

	/** A CHECK that forgot a value of the spec would refuse a command of a later slice. */
	@Test
	void everyListedValue_accepted() {
		List<String> channels = List.of("PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER");
		List<String> informants = List.of("LANDLORD", "OTHER_PERSON");
		List<Case> history = new ArrayList<>();
		HISTORY_TYPES.forEach(type -> history.add(new Case(type, history(type, factsOf(type).getFirst()), ACCEPTED)));
		addValues(history, this::created, "check_method", List.of("CALL", "IN_PERSON"));
		addValues(history, this::created, "numbers_used", NUMBERS_USED);
		addValues(history, this::created, "lead_sent_by", List.of("LANDLORD", "OTHER_NOT_STAFF", "STAFF"));
		addValues(history, this::created, "channel", channels);
		addValues(history, this::created, "informant", informants);
		assertOutcomes("landlord_party_history", history);

		List<Case> withdrawals = new ArrayList<>();
		addValues(withdrawals, this::withdrawal, "channel", channels);
		addValues(withdrawals, this::withdrawal, "informant", informants);
		assertOutcomes("inventory_owner_withdrawals", withdrawals);

		List<Case> proofs = new ArrayList<>();
		addValues(proofs, this::waiting, "document_type", List.of("TITLE_CERTIFICATE", "SALE_CONTRACT",
				"AUTHORIZATION"));
		proofs.add(new Case("check_method CALL", accepted(), ACCEPTED));
		proofs.add(new Case("check_method IN_PERSON", acceptedInPerson(), ACCEPTED));
		addValues(proofs, this::accepted, "numbers_used", NUMBERS_USED);
		addValues(proofs, this::accepted, "lead_sent_by", List.of("LANDLORD", "OTHER_NOT_STAFF", "STAFF"));
		proofs.add(new Case("lead_sent_by NOT_ASKED", refused(), ACCEPTED));
		addValues(proofs, this::refused, "refusal_reason", List.of("DOCUMENT_MISMATCH", "LANDLORD_DENIED",
				"OTHER_PERSON", "OTHER", "DOCUMENT_MISSING", "OUT_OF_SCOPE", "PHONE_OUTDATED"));
		assertOutcomes("inventory_owner_proofs", proofs);
	}

	// ==================== evidence on paper (spec 4.4, 8.4; files 4 to 9) ====================

	@Test
	void paperProof_statesOf44_accepted() {
		assertOutcomes("inventory_owner_proofs", statesOf44());
	}

	@Test
	void paperProof_forbiddenStates_refused() {
		assertOutcomes("inventory_owner_proofs", List.of(
				new Case("waiting with a user", with(waiting(), "user_id", OWNER), PROOF_CHECK),
				new Case("waiting with a phrase", with(waiting(), "phrase_hash", HASH), PROOF_CHECK),
				new Case("waiting without a typed phone", with(waiting(), "typed_phone", null), PROOF_CHECK),
				new Case("waiting without a recorder", with(waiting(), "recorded_by_user_id", null), PROOF_CHECK),
				new Case("waiting without a counter", with(waiting(), "party_stops", null), PROOF_CHECK),
				new Case("waiting with a checker", with(waiting(), "owner_check_by_user_id", MANAGER, "owner_check_at",
						T0, "owner_check_basis", "asked about the home"), PROOF_CHECK),
				new Case("waiting with a method", with(waiting(), "check_method", "CALL"), PROOF_CHECK),
				new Case("waiting, corrected", with(waiting(), "corrected_at", T0, "voided_at", T0), PROOF_CHECK),
				new Case("waiting, cancelled", cancelled(waiting()), PROOF_CHECK),
				new Case("accepted on a letter of authority", with(accepted(), "document_type", "AUTHORIZATION"),
						PROOF_CHECK),
				new Case("accepted by call without numbers", with(accepted(), "numbers_used", null), PROOF_CHECK),
				new Case("accepted in person with numbers", with(acceptedInPerson(), "numbers_used", "LEAD_PHONE"),
						PROOF_CHECK),
				new Case("accepted by its recorder", with(accepted(), "owner_check_by_user_id", SALE), PROOF_CHECK),
				new Case("accepted with a typed phone", with(accepted(), "typed_phone", phone()), PROOF_CHECK),
				new Case("accepted, sender not asked", with(accepted(), "lead_sent_by", "NOT_ASKED"), PROOF_CHECK),
				new Case("accepted without a basis", with(accepted(), "owner_check_basis", null), PROOF_CHECK),
				new Case("accepted without a time", with(accepted(), "confirmed_at", null), PROOF_CHECK),
				new Case("accepted with a refusal", with(accepted(), "refusal_reason", "OTHER"), PROOF_CHECK),
				new Case("cancelled, not voided", with(cancelled(accepted()), "voided_at", null), PROOF_CHECK),
				new Case("cancelled without a basis", with(cancelled(accepted()), "cancel_basis", null), PROOF_CHECK),
				new Case("refused, not voided", with(refused(), "voided_at", null), PROOF_CHECK),
				new Case("refused without a reason", with(refused(), "refusal_reason", null), PROOF_CHECK)));
	}

	@Test
	void accountProof_withAPaperColumn_refused() {
		assertOutcomes("inventory_owner_proofs", List.of(
				new Case("with a typed phone", with(accountProof(), "typed_phone", phone()), PROOF_CHECK),
				new Case("without its user", with(accountProof(), "user_id", null), PROOF_CHECK)));
	}

	/** PostgreSQL checks constraints in the order of their names, so in each row only the value is wrong. */
	@Test
	void paperProof_valuesOutsideTheirLists_refused() {
		assertOutcomes("inventory_owner_proofs", List.of(
				new Case("document_type", with(waiting(), "document_type", "PASSPORT"),
						"chk_inventory_owner_proofs_document_type"),
				new Case("check_method", with(acceptedInPerson(), "check_method", "EMAIL"),
						"chk_inventory_owner_proofs_check_method"),
				new Case("lead_sent_by", with(accepted(), "lead_sent_by", "NOBODY"),
						"chk_inventory_owner_proofs_lead_sent_by"),
				new Case("refusal_reason", with(refused(), "refusal_reason", "LATE"),
						"chk_inventory_owner_proofs_refusal_reason"),
				new Case("file_reference", with(waiting(), "file_reference", "HS-26-1"),
						"chk_inventory_owner_proofs_file_reference"),
				new Case("typed_phone", with(waiting(), "typed_phone", "0901234567"),
						"chk_inventory_owner_proofs_typed_phone"),
				new Case("numbers_used", with(accepted(), "numbers_used", "LANDLORD_PHONE,LEAD_PHONE"),
						"chk_inventory_owner_proofs_numbers_used")));
	}

	/** I-3 holds for both kinds together. */
	@Test
	void proof_accountAndPaperInForce_refused() {
		Map<String, Object> account = accountProof();
		insert("inventory_owner_proofs", account);

		assertEquals("uq_inventory_owner_proofs_in_force", outcomeOf(() -> insert("inventory_owner_proofs",
				with(waiting(), "intake_id", account.get("intake_id")))));
	}

	// ==================== the end of a record and of a proof (spec 4.2, 4.4) ====================

	@Test
	void forgotten_withAnyValue_refused() {
		String rule = "chk_landlord_parties_forgotten_empty";
		Map<String, Object> forgotten = forgotten(verified());
		assertOutcomes("landlord_parties", List.of(
				new Case("a name", with(forgotten, "full_name", "Nguyen Van A", "name_by_user_id", SALE), rule),
				new Case("a phone", with(forgotten, "phone", phone(), "phone_by_user_id", SALE), rule),
				new Case("a pending name", with(forgotten, "recheck_since", T0, "pending_name", "Nguyen Van B",
						"pending_name_by_user_id", SALE), rule),
				new Case("a pending phone", with(forgotten, "recheck_since", T0, "pending_phone", phone(),
						"pending_phone_by_user_id", SALE), rule)));
	}

	@Test
	void corrected_notVoided_refused() {
		String rule = "chk_inventory_owner_proofs_corrected_voided";
		assertOutcomes("inventory_owner_proofs", List.of(
				new Case("in force", with(accepted(), "corrected_at", T0), rule),
				new Case("withdrawn", with(accepted(), "corrected_at", T0, "withdrawn_at", T0), rule)));
	}

	/** On evidence that waits in force the older constraint answers, so these rows are out of force. */
	@Test
	void typedValues_oneAlone_refused() {
		String rule = "chk_inventory_owner_proofs_typed_pair";
		Map<String, Object> voided = with(waiting(), "voided_at", T0);
		assertOutcomes("inventory_owner_proofs", List.of(
				new Case("refused, the name alone", with(refused(), "typed_phone", null), rule),
				new Case("refused, the phone alone", with(refused(), "name_on_document", null), rule),
				new Case("voided, the name alone", with(voided, "typed_phone", null), rule),
				new Case("voided, the phone alone", with(voided, "name_on_document", null), rule)));
	}

	/**
	 * What a server without the three constraints may write, stored before the first file and again after each one: every
	 * state of an account's proof, of a record and of evidence on paper, those included that no command reaches yet.
	 */
	@Test
	void endState_oldServersRows_pass() {
		assertOldServersRowsPass("end_state", beforeEndFiles, END_FILES);
	}

	/** Stored before the first of these files, which come one after the other, and again after each one. */
	private void assertOldServersRowsPass(String database, MigrationVersion before, List<String> files) {
		jdbc.execute("CREATE DATABASE " + database);
		DriverManagerDataSource dataSource = dataSourceOf(database);
		List<String> written = new ArrayList<>();
		migrate(dataSource, before);
		writesInto(dataSource, () -> serverBeforeTheEndFilesWrites("before", written));

		for (String file : files) {
			assertEquals(1, migrate(dataSource, migrations.get(file).getVersion()), file);
			writesInto(dataSource, () -> serverBeforeTheEndFilesWrites(file, written));
		}

		assertEquals(List.of(), written.stream().filter(line -> !line.endsWith(": " + ACCEPTED)).toList());
		assertEquals((files.size() + 1) * (accountProofStates().size() + statesOf42().size() + statesOf44().size()),
				written.size());
	}

	@Test
	void endState_validated() {
		assertEquals(List.of("chk_inventory_owner_proofs_corrected_voided true",
						"chk_inventory_owner_proofs_typed_pair true", "chk_landlord_parties_forgotten_empty true"),
				jdbc.queryForList("SELECT conname || ' ' || convalidated FROM pg_constraint WHERE conname IN"
						+ " ('chk_landlord_parties_forgotten_empty', 'chk_inventory_owner_proofs_corrected_voided',"
						+ " 'chk_inventory_owner_proofs_typed_pair') ORDER BY conname", String.class));
	}

	// ==================== what a landlord answers about old confirmations (spec 4.7, 8.1) ====================

	/** A server that does not know the table goes on writing records and evidence as it did. */
	@Test
	void oldConfirmationAnswers_oldServersRows_pass() {
		assertOldServersRowsPass("old_answers", beforeAnswerFiles, ANSWER_FILES);
	}

	@Test
	void oldConfirmationAnswers_indexes_haveTheirColumns() {
		assertEquals("(lead_id, recorded_at)", definitionOf("idx_inventory_old_confirmation_answers_lead_recorded"));
		assertEquals("(proof_id)", definitionOf("idx_inventory_old_confirmation_answers_proof_id"));
	}

	@Test
	void oldConfirmationAnswers_eachConstraint() {
		List<Case> cases = new ArrayList<>(List.of(
				new Case("agreed in a call", agreed(), ACCEPTED),
				new Case("agreed in person", inPerson(agreed()), ACCEPTED),
				new Case("asked before it was stored", with(agreed(), "contacted_at", T0.minusHours(1)), ACCEPTED),
				new Case("in doubt", inDoubt(), ACCEPTED),
				new Case("in doubt, sent by staff", with(inDoubt(), "lead_sent_by", "STAFF"), ACCEPTED),
				new Case("not agreed, sender not asked", with(notAgreed(), "lead_sent_by", "NOT_ASKED"), ACCEPTED)));
		addValues(cases, this::agreed, "lead_sent_by", List.of("LANDLORD", "OTHER_NOT_STAFF", "STAFF"));
		addValues(cases, this::agreed, "confirmed_by", List.of("LANDLORD", "SOMEBODY_ELSE", "NOT_KNOWN"));
		addValues(cases, this::notAgreed, "numbers_used", NUMBERS_USED);
		addValues(cases, this::agreed, "numbers_used", NUMBERS_USED.stream()
				.filter(numbers -> !"LANDLORD_PHONE".equals(numbers)).toList());

		refusedBy(cases, "agreed", "agreed, only the number of the record", with(agreed(), "numbers_used", "LANDLORD_PHONE"));
		refusedBy(cases, "agreed", "agreed, sender not asked", with(agreed(), "lead_sent_by", "NOT_ASKED"));
		refusedBy(cases, "agreed", "agreed in person, sender not asked", with(inPerson(agreed()), "lead_sent_by", "NOT_ASKED"));
		refusedBy(cases, "answer", "another answer", with(agreed(), "answer", "MAYBE"));
		refusedBy(cases, "call", "a call without numbers", with(notAgreed(), "numbers_used", null));
		refusedBy(cases, "call", "in person with numbers", with(notAgreed(), "check_method", "IN_PERSON"));
		refusedBy(cases, "call", "in doubt with numbers", with(inDoubt(), "numbers_used", "LEAD_PHONE"));
		refusedBy(cases, "check_method", "another way", with(inPerson(notAgreed()), "check_method", "EMAIL"));
		refusedBy(cases, "confirmed_by", "another holder", with(agreed(), "confirmed_by", "NOBODY"));
		refusedBy(cases, "contact", "agreed without a call", without(agreed()));
		refusedBy(cases, "contact", "not agreed without a call", without(notAgreed()));
		refusedBy(cases, "contact", "a time without a way", with(without(notAgreed()), "contacted_at", T0));
		refusedBy(cases, "contact", "in doubt with a call", with(agreed(), "answer", "IN_DOUBT", "lead_sent_by", "STAFF"));
		refusedBy(cases, "contact", "in doubt with a time", with(inDoubt(), "contacted_at", T0));
		refusedBy(cases, "in_doubt", "in doubt, sent by the landlord", with(inDoubt(), "lead_sent_by", "LANDLORD"));
		refusedBy(cases, "in_doubt", "in doubt, sent by somebody else", with(inDoubt(), "lead_sent_by", "OTHER_NOT_STAFF"));
		refusedBy(cases, "lead_sent_by", "another sender", with(agreed(), "lead_sent_by", "NOBODY"));
		refusedBy(cases, "numbers_used", "a number nobody knows", with(agreed(), "numbers_used", "FAX"));
		refusedBy(cases, "numbers_used", "numbers in another order", with(agreed(), "numbers_used", "LANDLORD_PHONE,LEAD_PHONE"));
		refusedBy(cases, "numbers_used", "no number as an empty text", with(agreed(), "numbers_used", ""));
		refusedBy(cases, "times", "asked after it was stored", with(agreed(), "contacted_at", T0.plusSeconds(1)));
		cases.add(new Case("evidence nobody knows", with(agreed(), "proof_id", id("GONE")),
				"fk_inventory_old_confirmation_answers_proof_id"));
		for (String column : List.of("id", "lead_id", "proof_id", "answer", "confirmed_by", "lead_sent_by", "question_version",
				"basis", "recorded_by_user_id", "recorded_at")) {
			cases.add(new Case("without " + column, with(agreed(), column, null), "not null " + column));
		}

		assertOutcomes("inventory_old_confirmation_answers", cases);
	}

	private static void refusedBy(List<Case> cases, String rule, String name, Map<String, Object> row) {
		cases.add(new Case(name, row, "chk_inventory_old_confirmation_answers_" + rule));
	}

	// ==================== the owner of a property (spec 4.3, 8.2; files 10 to 14) ====================

	@Test
	void ownership_ofARecordOnly_accepted() {
		assertOutcomes("property_ownerships", List.of(new Case("a record",
				with(ownership(storedIntakeProperty()), "user_id", null, "party_id", storedParty()), ACCEPTED)));
	}

	@Test
	void ownership_ofAUserAndARecord_refused() {
		assertOutcomes("property_ownerships", List.of(new Case("both",
				with(ownership(storedIntakeProperty()), "party_id", storedParty()),
				"chk_property_ownerships_one_owner")));
	}

	@Test
	void ownership_ofNobody_refused() {
		assertOutcomes("property_ownerships", List.of(new Case("nobody",
				with(ownership(storedIntakeProperty()), "user_id", null), "chk_property_ownerships_one_owner")));
	}

	@Test
	void ownership_ofAnUnknownRecord_refused() {
		assertOutcomes("property_ownerships", List.of(new Case("a record nobody stored",
				with(ownership(storedIntakeProperty()), "user_id", null, "party_id", id("NONE")),
				"fk_property_ownerships_party_id")));
	}

	@Test
	void property_fromAnIntakeWithoutUser_accepted() {
		assertOutcomes("properties", List.of(new Case("from an intake", with(intakeProperty(), "owner_id", null),
				ACCEPTED)));
	}

	@Test
	void property_withoutIntakeAndUser_refused() {
		assertOutcomes("properties", List.of(new Case("without an intake", with(legacyProperty(), "owner_id", null),
				"chk_properties_owner_present")));
	}

	// ==================== the answers and the log (spec 4.10, 9.2; files 15 to 18) ====================

	@Test
	void answer_formsOf410_accepted() {
		Map<String, Object> bound = answer("SAME_PERSON");
		assertOutcomes("inventory_case_owner_answers", List.of(
				new Case("same person, two records", with(bound, "target_party_id", bound.get("other_party_id")),
						ACCEPTED),
				new Case("same person, a record and a user", againstAUser(answer("SAME_PERSON")), ACCEPTED),
				new Case("other person, two records", answer("OTHER_PERSON"), ACCEPTED)));
	}

	@Test
	void answer_forbiddenForms_refused() {
		String target = "chk_inventory_case_owner_answers_target";
		assertOutcomes("inventory_case_owner_answers", List.of(
				new Case("other person with a target", with(answer("OTHER_PERSON"), "target_party_id", storedParty()),
						target),
				new Case("a target beside a user", with(againstAUser(answer("SAME_PERSON")), "target_party_id",
						storedParty()), target),
				new Case("same person on two records without a target", answer("SAME_PERSON"), target),
				new Case("a user and a record on the other side", with(answer("OTHER_PERSON"), "other_user_id", OWNER),
						"chk_inventory_case_owner_answers_other_owner"),
				new Case("nobody on the waiting side", with(answer("OTHER_PERSON"), "waiting_party_id", null),
						"chk_inventory_case_owner_answers_waiting_owner"),
				new Case("another answer", with(answer("OTHER_PERSON"), "answer", "MAYBE"),
						"chk_inventory_case_owner_answers_answer")));
	}

	@Test
	void accessLog_withARecord_accepted() {
		String lead = id("LEAD");
		Map<String, Object> row = with(accessLog(), "lead_id", lead);

		insert("inventory_access_logs", with(row, "party_id", id("PRTY")));
		insert("inventory_access_logs", row);

		assertEquals(List.of(1, 0), jdbc.queryForList("SELECT num_nonnulls(party_id) FROM inventory_access_logs"
				+ " WHERE lead_id = ? ORDER BY id", Integer.class, lead));
	}

	// ==================== what the server of before these files writes ====================

	private void oldServerWrites(String step) {
		accountProofStates().forEach((state, values) -> tolerates(step, "account proof " + state,
				() -> insertAndUpdate("inventory_owner_proofs", OLD_PROOF_COLUMNS, with(accountProof(), values))));
		tolerates(step, "property of an intake", () -> {
			Map<String, Object> property = intakeProperty();
			insertAndUpdate("properties", OLD_PROPERTY_COLUMNS, property);
			insertAndUpdate("property_ownerships", OLD_OWNERSHIP_COLUMNS, ownership(property.get("id")));
		});
		tolerates(step, "property without an intake",
				() -> insertAndUpdate("properties", OLD_PROPERTY_COLUMNS, legacyProperty()));
		tolerates(step, "access log",
				() -> insert("inventory_access_logs", everyColumn(OLD_ACCESS_LOG_COLUMNS, accessLog())));

		for (String column : List.of("user_id", "request_id", "sign_in_losses", "confirmed_at", "statement_version")) {
			refuses(step, "account proof", column, "chk_inventory_owner_proofs_owner",
					() -> insert("inventory_owner_proofs",
							everyColumn(OLD_PROOF_COLUMNS, with(accountProof(), column, null))));
		}
		String property = storedIntakeProperty();
		refuses(step, "ownership", "user_id", "chk_property_ownerships_one_owner", () -> insert("property_ownerships",
				everyColumn(OLD_OWNERSHIP_COLUMNS, with(ownership(property), "user_id", null))));
		refuses(step, "property without an intake", "owner_id", "chk_properties_owner_present",
				() -> insert("properties",
						everyColumn(OLD_PROPERTY_COLUMNS, with(legacyProperty(), "owner_id", null))));
	}

	private void serverBeforeTheEndFilesWrites(String step, List<String> written) {
		List<String> proofColumns = Stream.concat(OLD_PROOF_COLUMNS.stream(), NEW_PROOF_COLUMNS.stream()).toList();
		accountProofStates().forEach((state, values) -> written.add(step + ": account proof " + state + ": "
				+ outcomeOf(() -> insertAndUpdate("inventory_owner_proofs", proofColumns, with(accountProof(), values)))));
		statesOf42().forEach(state -> written.add(step + ": record " + state.name() + ": "
				+ outcomeOf(() -> insertAndUpdate("landlord_parties", PARTY_COLUMNS, state.row()))));
		statesOf44().forEach(state -> written.add(step + ": evidence " + state.name() + ": "
				+ outcomeOf(() -> insertAndUpdate("inventory_owner_proofs", proofColumns, state.row()))));
	}

	/** The columns of each state beyond those of a new account proof (property-create intake spec 4.6). */
	private static Map<String, Map<String, Object>> accountProofStates() {
		Map<String, Object> checked = Map.of("owner_check_by_user_id", MANAGER, "owner_check_basis", "called the owner",
				"owner_check_at", T0);
		Map<String, Map<String, Object>> states = new LinkedHashMap<>();
		states.put("waiting", Map.of());
		states.put("phrase open", with(checked, "phrase_hash", HASH, "phrase_expires_at", T0,
				"phrase_failed_attempts", 1));
		states.put("done", with(checked, "owner_check", "DONE", "phrase_expires_at", T0));
		states.put("refused", with(checked, "owner_check", "REFUSED", "voided_at", T0, "phrase_expires_at", T0));
		states.put("withdrawn", with(checked, "owner_check", "DONE", "phrase_expires_at", T0, "withdrawn_at", T0));
		states.put("voided", Map.of("voided_at", T0));
		return states;
	}

	private void tolerates(String step, String what, Runnable write) {
		String outcome = outcomeOf(write);
		if (!ACCEPTED.equals(outcome)) {
			findings.add(step + ": " + what + ": " + outcome);
		}
	}

	/** Refused by the NOT NULL of today or by the CHECK that takes its place: a row that lost this column. */
	private void refuses(String step, String what, String column, String constraint, Runnable write) {
		String outcome = outcomeOf(write);
		if (!Set.of("not null " + column, constraint).contains(outcome)) {
			findings.add(step + ": " + what + " without " + column + ": " + outcome);
		}
	}

	/** Hibernate writes every mapped column, in the insert and in each update. */
	private void insertAndUpdate(String table, List<String> columns, Map<String, Object> row) {
		Map<String, Object> written = everyColumn(columns, row);
		insert(table, written);
		List<Object> values = new ArrayList<>(written.values());
		values.add(row.get("id"));
		assertEquals(1, jdbc.update("UPDATE " + table + " SET " + String.join(" = ?, ", columns) + " = ? WHERE id = ?",
				values.toArray()));
	}

	private static Map<String, Object> everyColumn(List<String> columns, Map<String, Object> row) {
		assertEquals(Set.of(), row.keySet().stream().filter(column -> !columns.contains(column))
				.collect(Collectors.toSet()), "columns the old server does not know");
		Map<String, Object> written = new LinkedHashMap<>();
		columns.forEach(column -> written.put(column, row.get(column)));
		return written;
	}

	// ==================== rows ====================

	private Map<String, Object> party() {
		return row("id", id("PRTY"), "full_name", "Nguyen Van A", "phone", phone(), "state", "ACTIVE", "stops", 0,
				"created_by_user_id", SALE, "name_by_user_id", SALE, "phone_by_user_id", SALE, "version", 0,
				"created_at", T0, "updated_at", T0);
	}

	private Map<String, Object> verified() {
		return with(party(), "checked_at", T0);
	}

	private Map<String, Object> inRecheck() {
		return with(verified(), "recheck_since", T0, "pending_name", "Nguyen Van B", "pending_name_by_user_id", MANAGER,
				"pending_phone", phone(), "pending_phone_by_user_id", MANAGER);
	}

	private static Map<String, Object> forgotten(Map<String, Object> party) {
		return with(party, "full_name", null, "name_by_user_id", null, "phone", null, "phone_by_user_id", null,
				"forgotten_at", T0);
	}

	/** Every state of a record that the spec knows, a fresh row each. */
	private List<Case> statesOf42() {
		return List.of(
				new Case("active, not verified", party(), ACCEPTED),
				new Case("stopped", with(verified(), "state", "STOPPED", "stops", 1), ACCEPTED),
				new Case("in recheck with a pending name and phone", inRecheck(), ACCEPTED),
				new Case("phone released", with(verified(), "phone", null, "phone_by_user_id", null,
						"recheck_since", T0), ACCEPTED),
				new Case("no phone, never verified", with(party(), "phone", null, "phone_by_user_id", null), ACCEPTED),
				new Case("discarded", with(party(), "discarded_at", T0), ACCEPTED),
				new Case("forgotten after a discard", with(forgotten(party()), "discarded_at", T0), ACCEPTED),
				new Case("forgotten after an acceptance", forgotten(verified()), ACCEPTED));
	}

	/** Every state of evidence on paper that the spec knows, a fresh row each. */
	private List<Case> statesOf44() {
		return List.of(
				new Case("waiting", waiting(), ACCEPTED),
				new Case("waiting, voided", with(waiting(), "voided_at", T0), ACCEPTED),
				new Case("waiting, withdrawn", with(waiting(), "withdrawn_at", T0), ACCEPTED),
				new Case("waiting, died with a stop and forgotten", typedCleared(waiting()), ACCEPTED),
				new Case("waiting, a letter of authority", with(waiting(), "document_type", "AUTHORIZATION"), ACCEPTED),
				new Case("accepted by call", accepted(), ACCEPTED),
				new Case("accepted in person", acceptedInPerson(), ACCEPTED),
				new Case("accepted, withdrawn", with(accepted(), "withdrawn_at", T0), ACCEPTED),
				new Case("accepted, voided", with(accepted(), "voided_at", T0), ACCEPTED),
				new Case("accepted, corrected", with(accepted(), "voided_at", T0, "corrected_at", T0), ACCEPTED),
				new Case("accepted, cancelled", cancelled(accepted()), ACCEPTED),
				new Case("accepted, withdrawn, cancelled", with(cancelled(accepted()), "withdrawn_at", T0), ACCEPTED),
				new Case("refused", refused(), ACCEPTED),
				new Case("refused, withdrawn", with(refused(), "withdrawn_at", T0), ACCEPTED),
				new Case("refused, sent by staff", with(refused(), "lead_sent_by", "STAFF"), ACCEPTED),
				new Case("refused, forgotten", typedCleared(refused()), ACCEPTED));
	}

	private String storedParty() {
		return stored("landlord_parties", party());
	}

	/** What spec 8.4 and P1-D10 ask of a type; a check is given once by call and once in person. */
	private static List<Map<String, Object>> factsOf(String type) {
		Map<String, Object> facts = new LinkedHashMap<>();
		if (!Set.of("DISCARDED", "FORGOTTEN").contains(type)) {
			facts.put("actor_user_id", MANAGER);
			facts.put("lead_id", "01LPSLEAD00000000000000001");
		}
		if (Set.of("ACCEPTED", "ACCEPTANCE_CANCELLED", "EVIDENCE_CORRECTED").contains(type)) {
			facts.put("proof_id", "01LPSPROF00000000000000001");
		}
		if (Set.of("ACCEPTANCE_CANCELLED", "PHONE_RELEASED", "LEAD_PHONE_RESTORED", "LEAD_SENT_BY_STAFF")
				.contains(type)) {
			facts.put("basis", "asked about the home");
		}
		if ("STOPPED".equals(type)) {
			return List.of(with(facts, "told_on", DAY, "channel", "PHONE_CALL", "informant", "LANDLORD"));
		}
		if (CHECK_TYPES.contains(type)) {
			Map<String, Object> inPerson = with(facts, "contacted_at", T0, "check_method", "IN_PERSON", "lead_sent_by",
					"LANDLORD", "question_version", "landlord-check-2026-12", "basis", "asked about the home");
			return List.of(with(inPerson, "check_method", "CALL", "numbers_used", "LEAD_PHONE"), inPerson);
		}
		return List.of(facts);
	}

	/** The end of the name of the constraint that asks this fact of this type. */
	private static String ruleOf(String type, String fact) {
		return switch (fact) {
			case "actor_user_id", "lead_id" -> "actor";
			case "proof_id" -> "proof";
			case "told_on", "channel", "informant" -> "stop";
			case "basis" -> CHECK_TYPES.contains(type) ? "check" : "basis";
			default -> "check";
		};
	}

	private Map<String, Object> history(String type, Map<String, Object> facts) {
		return with(row("id", (long) sequence.incrementAndGet(), "party_id", storedParty(), "type", type,
				"occurred_at", T0), facts);
	}

	private Map<String, Object> created() {
		return history("CREATED", factsOf("CREATED").getFirst());
	}

	private Map<String, Object> withdrawal() {
		return row("id", (long) sequence.incrementAndGet(), "intake_id", storedIntake(), "lead_id", id("LEAD"),
				"told_on", DAY, "channel", "PHONE_CALL", "informant", "LANDLORD", "recorded_by_user_id", SALE,
				"recorded_at", T0);
	}

	/** W of the plan: evidence that waits for its check. */
	private Map<String, Object> waiting() {
		return row("id", id("PROF"), "intake_id", storedIntake(), "lead_id", id("LEAD"), "intent_cycle", 1,
				"checklist_id", id("CHKL"), "scope_hash", HASH, "owner_check", "REQUIRED", "party_id", storedParty(),
				"party_stops", 0, "document_type", "TITLE_CERTIFICATE", "document_date", DAY, "file_reference",
				"HS-2026-00001", "name_on_document", "Nguyen Van A", "typed_phone", phone(), "recorded_by_user_id",
				SALE, "recorded_at", T0, "phrase_failed_attempts", 0);
	}

	/** A of the plan: W accepted by call. */
	private Map<String, Object> accepted() {
		return with(waiting(), "owner_check", "DONE", "name_on_document", null, "typed_phone", null, "confirmed_at", T0,
				"statement_version", "landlord-check-2026-12", "check_method", "CALL", "numbers_used",
				"LEAD_PHONE,LANDLORD_PHONE", "lead_sent_by", "LANDLORD", "owner_check_by_user_id", MANAGER,
				"owner_check_at", T0, "owner_check_basis", "asked about the home");
	}

	private Map<String, Object> acceptedInPerson() {
		return with(accepted(), "check_method", "IN_PERSON", "numbers_used", null);
	}

	/** R of the plan: W refused. */
	private Map<String, Object> refused() {
		return with(waiting(), "owner_check", "REFUSED", "voided_at", T0, "refusal_reason", "OTHER", "lead_sent_by",
				"NOT_ASKED", "owner_check_by_user_id", MANAGER, "owner_check_at", T0, "owner_check_basis",
				"asked about the home");
	}

	/** X of the plan. */
	private static Map<String, Object> cancelled(Map<String, Object> proof) {
		return with(proof, "voided_at", T0, "cancelled_at", T0, "cancelled_by_user_id", MANAGER, "cancel_basis",
				"the wrong person");
	}

	/** The landlord agreed in a call that the old confirmations have no say any more. */
	private Map<String, Object> agreed() {
		return row("id", (long) sequence.incrementAndGet(), "lead_id", id("LEAD"), "proof_id",
				stored("inventory_owner_proofs", accepted()), "answer", "AGREED", "confirmed_by", "LANDLORD", "contacted_at", T0,
				"check_method", "CALL", "numbers_used", "LEAD_PHONE", "lead_sent_by", "LANDLORD", "question_version",
				"old-confirmations-2026-12", "basis", "asked about the home", "recorded_by_user_id", MANAGER, "recorded_at", T0);
	}

	private Map<String, Object> notAgreed() {
		return with(agreed(), "answer", "NOT_AGREED");
	}

	/** The checker is not sure any more, and calls nobody. */
	private Map<String, Object> inDoubt() {
		return with(without(agreed()), "answer", "IN_DOUBT", "lead_sent_by", "NOT_ASKED");
	}

	private static Map<String, Object> inPerson(Map<String, Object> answer) {
		return with(answer, "check_method", "IN_PERSON", "numbers_used", null);
	}

	private static Map<String, Object> without(Map<String, Object> answer) {
		return with(answer, "contacted_at", null, "check_method", null, "numbers_used", null);
	}

	private static Map<String, Object> typedCleared(Map<String, Object> proof) {
		return with(proof, "name_on_document", null, "typed_phone", null, "typed_cleared_at", T0);
	}

	/** An answer about two records, without a target. */
	private Map<String, Object> answer(String answer) {
		String proof = stored("inventory_owner_proofs", accepted());
		String intake = jdbc.queryForObject("SELECT intake_id FROM inventory_owner_proofs WHERE id = ?", String.class,
				proof);
		String duplicateCase = stored("inventory_duplicate_cases", row("id", id("CASE"), "intake_id", intake,
				"candidate_property_id", id("PROP"), "pair_key", "P:" + id("PKEY"), "scope_hash", HASH, "signal",
				"ADDRESS", "status", "OPEN", "created_at", T0));
		return row("id", (long) sequence.incrementAndGet(), "case_id", duplicateCase, "waiting_proof_id", proof,
				"waiting_party_id", storedParty(), "other_party_id", storedParty(), "answer", answer, "basis",
				"asked about the home", "answered_by_user_id", MANAGER, "answered_at", T0);
	}

	private static Map<String, Object> againstAUser(Map<String, Object> answer) {
		return with(answer, "other_party_id", null, "other_user_id", OWNER);
	}

	private Map<String, Object> accountProof() {
		String intake = storedIntake();
		String request = stored("inventory_owner_requests", row("id", id("RQST"), "intake_id", intake, "code_hash",
				HASH, "expires_at", T0.plusDays(7), "created_by_user_id", SALE, "created_at", T0, "consumed_at", T0));
		return row("id", id("PROF"), "intake_id", intake, "request_id", request, "lead_id", id("LEAD"), "intent_cycle",
				1, "checklist_id", id("CHKL"), "user_id", OWNER, "scope_hash", HASH, "statement_version",
				"owner-link-2026-11", "confirmed_at", T0, "owner_check", "REQUIRED", "sign_in_losses", 0,
				"phrase_failed_attempts", 0);
	}

	private String storedIntake() {
		return stored("inventory_intakes", row("id", id("INTK"), "intake_no", 1, "lead_id", id("LEAD"), "intent_cycle",
				1, "status", "DRAFT", "source_checklist_id", id("CHKL"), "source_sha256", HASH, "rental_scope", "WHOLE",
				"asset_type", "HOUSE", "ward_code", "20242", "address_norm", "1 bach dang", "selection", "[]",
				"created_at", T0, "updated_at", T0));
	}

	private Map<String, Object> commonProperty() {
		LocalDateTime now = T0.toLocalDateTime();
		return row("id", id("PROP"), "property_code", String.format("WT-LPS-%06d", sequence.incrementAndGet()), "title",
				"Whole house, Hai Chau", "street", "1 Bach Dang", "ward", "Hai Chau", "city", "Da Nang", "owner_id",
				OWNER, "created_at", now, "updated_at", now, "created_by", SALE, "updated_by", SALE, "version", 0);
	}

	private Map<String, Object> intakeProperty() {
		return with(commonProperty(), "intake_id", storedIntake(), "asset_type", "HOUSE", "rental_layout", "WHOLE",
				"ward_code", "20242", "address_norm", "1 bach dang");
	}

	private Map<String, Object> legacyProperty() {
		return with(commonProperty(), "district", "Hai Chau", "property_type", "STUDIO", "bedrooms", 1, "bathrooms", 1,
				"square_meters", 30.0, "monthly_price", new BigDecimal("5000000"), "deposit_price",
				new BigDecimal("5000000"), "min_rent_months", 6, "status", "AVAILABLE");
	}

	private String storedIntakeProperty() {
		return stored("properties", intakeProperty());
	}

	private Map<String, Object> ownership(Object property) {
		return row("id", id("OWNS"), "property_id", property, "user_id", OWNER, "relation_type", "OWNER",
				"verification_state", "UNVERIFIED", "valid_from", DAY, "created_at", T0);
	}

	private Map<String, Object> accessLog() {
		return row("user_id", SALE, "lead_id", id("LEAD"), "action", "BLOCK_READ", "accessed_at", T0);
	}

	private static Map<String, Object> row(Object... columnsAndValues) {
		return with(Map.of(), columnsAndValues);
	}

	/** A copy of the row with these columns set, null included. */
	private static Map<String, Object> with(Map<String, Object> row, Object... columnsAndValues) {
		Map<String, Object> copy = new LinkedHashMap<>(row);
		for (int i = 0; i < columnsAndValues.length; i += 2) {
			copy.put((String) columnsAndValues[i], columnsAndValues[i + 1]);
		}
		return copy;
	}

	private static Map<String, Object> with(Map<String, Object> row, Map<String, Object> values) {
		Map<String, Object> copy = new LinkedHashMap<>(row);
		copy.putAll(values);
		return copy;
	}

	// ==================== helpers ====================

	private static void addValues(List<Case> cases, Supplier<Map<String, Object>> row, String column,
								  List<String> values) {
		values.forEach(value -> cases.add(new Case(column + " " + value, with(row.get(), column, value), ACCEPTED)));
	}

	/** Compares every case at once, so one red run names all the rows that went the wrong way. */
	private void assertOutcomes(String table, List<Case> cases) {
		assertEquals(cases.stream().map(row -> row.name() + ": " + row.expected()).collect(Collectors.joining("\n")),
				cases.stream().map(row -> row.name() + ": " + outcomeOf(() -> insert(table, row.row())))
						.collect(Collectors.joining("\n")));
	}

	/** "accepted", the constraint or unique index that refused the statement, or "not null" and the column. */
	private static String outcomeOf(Runnable statement) {
		try {
			statement.run();
			return ACCEPTED;
		} catch (DataAccessException e) {
			String message = String.valueOf(e.getMostSpecificCause().getMessage());
			Matcher constraint = CONSTRAINT_NAME.matcher(message);
			if (constraint.find()) {
				return constraint.group(1);
			}
			Matcher column = COLUMN_NAME.matcher(message);
			return column.find() ? "not null " + column.group(1) : message;
		}
	}

	private String stored(String table, Map<String, Object> row) {
		insert(table, row);
		return row.get("id").toString();
	}

	private void insert(String table, Map<String, Object> row) {
		insert(jdbc, table, row);
	}

	private static void insert(JdbcTemplate database, String table, Map<String, Object> row) {
		database.update("INSERT INTO " + table + " (" + String.join(", ", row.keySet()) + ") VALUES ("
				+ String.join(", ", Collections.nCopies(row.size(), "?")) + ")", row.values().toArray());
	}

	private DriverManagerDataSource dataSourceOf(String database) {
		String url = postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/" + database);
		return new DriverManagerDataSource(url, postgres.getUsername(), postgres.getPassword());
	}

	/** The rows of this class go to another database while the action runs. */
	private void writesInto(DriverManagerDataSource database, Runnable action) {
		JdbcTemplate main = jdbc;
		jdbc = new JdbcTemplate(database);
		try {
			action.run();
		} finally {
			jdbc = main;
		}
	}

	private static int migrate(DriverManagerDataSource dataSource, MigrationVersion target) {
		return Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").target(target).load()
				.migrate().migrationsExecuted;
	}

	/** Finds each file by its description and answers the version just before the first one. */
	private MigrationVersion readMigrations(DriverManagerDataSource dataSource) {
		List<MigrationInfo> versioned = Stream.of(Flyway.configure().dataSource(dataSource)
				.locations("classpath:db/migration").load().info().all())
				.filter(migration -> migration.getVersion() != null).toList();
		MigrationVersion previous = null;
		for (MigrationInfo migration : versioned) {
			if (migrations.isEmpty() && !FILES.contains(migration.getDescription())) {
				previous = migration.getVersion();
			}
			if (Stream.of(FILES, END_FILES, ANSWER_FILES).anyMatch(files -> files.contains(migration.getDescription()))) {
				migrations.put(migration.getDescription(), migration);
			}
			if (END_FILES.stream().noneMatch(migrations::containsKey)) {
				beforeEndFiles = migration.getVersion();
			}
			if (ANSWER_FILES.stream().noneMatch(migrations::containsKey)) {
				beforeAnswerFiles = migration.getVersion();
			}
		}
		Stream.of(FILES, END_FILES, ANSWER_FILES).flatMap(List::stream)
				.forEach(file -> assertNotNull(migrations.get(file), "no migration has the description " + file));
		return previous;
	}

	private String sqlOf(String file) {
		String script = migrations.get(file).getScript();
		try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/" + script)) {
			assertNotNull(in, script);
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private String firstStatementOf(String file) {
		String statements = sqlOf(file).lines().map(String::strip).filter(line -> !line.startsWith("--"))
				.collect(Collectors.joining("\n"));
		return statements.split(";")[0].strip();
	}

	private static int historyRows(JdbcTemplate database, MigrationVersion version) {
		return database.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE version = ?", Integer.class,
				version.getVersion());
	}

	/** The SQLSTATE of the first SQLException in the chain, or what the chain says without one. */
	private static String sqlStateIn(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql) {
				return sql.getSQLState();
			}
		}
		return failure.toString();
	}

	/** Columns and predicate; the list of an IN, which PostgreSQL rewrites, is read back as its values. */
	private String definitionOf(String index) {
		String definition = jdbc.queryForObject("SELECT pg_get_indexdef(?::regclass)", String.class, index);
		String columnsAndPredicate = definition.substring(definition.indexOf("USING btree ") + "USING btree ".length());
		int list = columnsAndPredicate.indexOf(" WHERE ((action)::text = ANY (");
		if (list < 0) {
			return columnsAndPredicate;
		}
		String values = Pattern.compile("'(\\w+)'").matcher(columnsAndPredicate).results().map(value -> value.group(1))
				.collect(Collectors.joining(", "));
		return columnsAndPredicate.substring(0, list) + " WHERE action IN (" + values + ")";
	}

	private String phone() {
		return String.format("+849%08d", sequence.incrementAndGet());
	}

	/** A fresh 26-character id with the marker. */
	private String id(String marker) {
		return String.format("01LPS%s%017d", marker, sequence.incrementAndGet());
	}
}
