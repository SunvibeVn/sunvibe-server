package vn.sunvibe.brokerage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementPeriod;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementVersion;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageAgreement;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.ChargeUnit;
import vn.sunvibe.brokerage.core.domain.model.agreement.DepositBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndRefund;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormula;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormulaType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeTier;
import vn.sunvibe.brokerage.core.domain.model.agreement.MandatoryFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.TermsDeposit;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.domain.repository.AgreementDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The landlord of a stored agreement on a real PostgreSQL (brokerage-agreement BR-4: one landlord, an account or a
 * landlord record; E05-S12 spec S12-D7, S12-D14; MG-1 to MG-4, RE-2): the CHECK, the row as the older server writes it,
 * an agreement of each kind through the store, and the check before a rollback. The annotations are those of
 * {@link AgreementEndPersistencePostgresTest}, so both share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class AgreementOwnerPartyPersistencePostgresTest {

	private static final String CHECK = "ck_brokerage_agreements_one_owner";
	private static final AgreementPeriod PERIOD =
			new AgreementPeriod(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31"));
	private static final BrokerageFee FEE_POLICY = new BrokerageFee(
			FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, List.of(new FeeTier(1, 50), new FeeTier(12, 100)), null, null),
			7, FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, List.of(new FeeTier(1, 30)), null, null),
			new EarlyLeaseEndRefund(EarlyLeaseEndType.PARTIAL_REFUND, 50, 3), 90);

	@Autowired
	private AgreementDomainRepository agreements;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private IdGenerator<String> ids;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private final List<String> created = new ArrayList<>();

	@AfterEach
	void deleteRows() {
		AgreementFixture.delete(jdbc, created);
		created.clear();
	}

	/**
	 * MG-1, S12-D7: both columns may be empty and have no default, the CHECK is validated and is the only constraint on
	 * the record's column (no foreign key: the record is a row of property-service), and no index holds that column.
	 */
	@Test
	void schema_checkValidatedNoIndexOnTheRecord() {
		assertEquals(List.of("owner_party_id|character varying|26|YES|none", "owner_user_id|character varying|26|YES|none"),
				jdbc.queryForList("SELECT column_name || '|' || data_type || '|' || character_maximum_length || '|' ||"
						+ " is_nullable || '|' || coalesce(column_default, 'none') FROM information_schema.columns"
						+ " WHERE table_schema = current_schema() AND table_name = 'brokerage_agreements'"
						+ " AND column_name IN ('owner_user_id', 'owner_party_id') ORDER BY column_name", String.class));
		assertEquals(List.of(CHECK + "|true|CHECK ((num_nonnulls(owner_user_id, owner_party_id) = 1))"),
				jdbc.queryForList("SELECT c.conname || '|' || c.convalidated || '|' || pg_get_constraintdef(c.oid)"
						+ " FROM pg_constraint c JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)"
						+ " WHERE c.conrelid = 'brokerage_agreements'::regclass AND a.attname = 'owner_party_id'",
						String.class));
		assertEquals(List.of(), jdbc.queryForList("SELECT i.indexrelid::regclass::text FROM pg_index i"
				+ " JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey)"
				+ " WHERE i.indrelid = 'brokerage_agreements'::regclass AND a.attname = 'owner_party_id'", String.class));
	}

	/** MG-2 (brokerage-agreement BR-4): a row names an account or a landlord record, never both and never neither. */
	@Test
	void check_bothOwnersOrNone_refused() {
		String account = ids.generateId();
		String record = ids.generateId();

		assertRefused(CHECK, "a row with both", () -> insert(account, record));
		assertRefused(CHECK, "a row with none", () -> insert(null, null));

		insert(account, null);
		insert(null, record);
		assertEquals(2, created.size());
	}

	/** MG-3 (flyway.md): during a deploy the older server writes its own columns and does not know the new one. */
	@Test
	void insert_asTheOlderServerWritesIt_accepted() {
		String agreementId = ids.generateId();
		String account = ids.generateId();
		Timestamp now = Timestamp.from(now());

		jdbc.update("INSERT INTO brokerage_agreements (id, unit_id, unit_code, property_id, transaction_type,"
				+ " owner_user_id, basis_lead_id, status, created_by_user_id, created_at, updated_at, version, ended_at,"
				+ " termination_type, termination_reported_on, termination_channel, termination_introduced,"
				+ " termination_note, interior_photos_withdrawn_on, exterior_photos_withdrawn_on)"
				+ " VALUES (?, ?, NULL, 'P-FIXTURE', 'LONG_TERM_RENT', ?, ?, 'DRAFTING', ?, ?, ?, 0, NULL, NULL, NULL,"
				+ " NULL, NULL, NULL, NULL, NULL)", agreementId, ids.generateId(), account, ids.generateId(),
				AgreementFixture.FIXTURE_USER, now, now);
		created.add(agreementId);

		assertOwnerColumns(agreementId, account, null);
	}

	/**
	 * MG-2, RE-2 (testing.md: the save of a loaded aggregate, its child rows seeded first): an agreement of an account and
	 * one of a landlord record, each with its version, fee and tier rows, are stored, loaded, saved again and loaded equal,
	 * and the row holds that landlord alone.
	 */
	@Test
	void agreementOfEach_storedAndLoadedAsThatLandlord() {
		String account = ids.generateId();
		String record = ids.generateId();

		assertStoredAndLoaded(OwnerRef.user(account), account, null);
		assertStoredAndLoaded(OwnerRef.party(record), null, record);
	}

	/**
	 * MG-4, S12-D14: the statement of the entry in scripts/ops/README.md, run as written: it counts the agreements of a
	 * landlord record, which code older than E05-S12 cannot load, and none of an account.
	 */
	@Test
	void readme_recordStatement_countsAgreementsOfRecords() throws IOException {
		String statement = onlyStatement(
				readmeEntry("- **Agreements of a landlord record before a rollback below E05-S12**"));

		insert(ids.generateId(), null);
		assertEquals(0L, jdbc.queryForObject(statement, Long.class), "agreements of accounts alone");

		insert(null, ids.generateId());
		assertEquals(1L, jdbc.queryForObject(statement, Long.class), "one agreement of a record beside them");
	}

	private static String onlyStatement(String entry) {
		List<String> statements = Pattern.compile("psql \"\\$DATABASE_URL\" -v ON_ERROR_STOP=1 -c \"([^\"]+)\"")
				.matcher(entry).results().map(match -> match.group(1)).toList();
		assertEquals(1, statements.size(), entry);
		return statements.getFirst();
	}

	/** The README's entry under its heading, up to the next entry (whitespace as one space). */
	private static String readmeEntry(String heading) throws IOException {
		Path fromModule = Path.of("..", "scripts", "ops", "README.md");
		Path path = Files.exists(fromModule) ? fromModule : Path.of("scripts", "ops", "README.md");
		String readme = Files.readString(path, StandardCharsets.UTF_8).replaceAll("\\s+", " ");
		int start = readme.indexOf(heading);
		assertTrue(start >= 0, "scripts/ops/README.md lacks the entry " + heading);
		int next = readme.indexOf(" - **", start);
		return readme.substring(start, next < 0 ? readme.length() : next);
	}

	private void assertStoredAndLoaded(OwnerRef owner, String accountOrNull, String recordOrNull) {
		BrokerageAgreement first = sentAgreement(owner, now().minus(2, ChronoUnit.HOURS));
		AgreementVersion version = first.getVersions().getFirst();
		List<String> fees = feeRows(version.getId());
		List<String> tiers = tierRows(version.getId());
		assertEquals(1, fees.size());
		assertEquals(3, tiers.size());
		assertOwner(owner, first);
		assertOwnerColumns(first.getId(), accountOrNull, recordOrNull);

		tx(() -> {
			agreements.update(agreements.findById(first.getId()).orElseThrow());
			return null;
		});
		BrokerageAgreement second = tx(() -> agreements.findById(first.getId())).orElseThrow();

		assertOwner(owner, second);
		assertOwnerColumns(first.getId(), accountOrNull, recordOrNull);
		assertEquals(AgreementStatus.AWAITING_CONFIRMATION, second.getStatus());
		assertEquals(first.getUpdatedAt(), second.getUpdatedAt());
		assertEquals(version.getTerms(), second.getVersions().getFirst().getTerms());
		assertEquals(FEE_POLICY, second.getVersions().getFirst().getFee());
		assertEquals(fees, feeRows(version.getId()));
		assertEquals(tiers, tierRows(version.getId()));
	}

	/** Compared by its parts: the text of an {@link OwnerRef} gives the type alone. */
	private static void assertOwner(OwnerRef expected, BrokerageAgreement read) {
		assertEquals(expected.type() + "|" + expected.id(), read.getOwner().type() + "|" + read.getOwner().id());
	}

	private void assertOwnerColumns(String agreementId, String accountOrNull, String recordOrNull) {
		Map<String, Object> row = jdbc.queryForMap("SELECT owner_user_id, owner_party_id FROM brokerage_agreements"
				+ " WHERE id = ?", agreementId);
		assertEquals(accountOrNull + "|" + recordOrNull, row.get("owner_user_id") + "|" + row.get("owner_party_id"));
	}

	/** A row that names both owner columns, each as given. */
	private void insert(String accountOrNull, String recordOrNull) {
		String agreementId = ids.generateId();
		Timestamp now = Timestamp.from(now());
		jdbc.update("INSERT INTO brokerage_agreements (id, unit_id, property_id, transaction_type, owner_user_id,"
				+ " owner_party_id, basis_lead_id, status, created_by_user_id, created_at, updated_at, version)"
				+ " VALUES (?, ?, 'P-FIXTURE', 'LONG_TERM_RENT', ?, ?, ?, 'DRAFTING', ?, ?, ?, 0)", agreementId,
				ids.generateId(), accountOrNull, recordOrNull, ids.generateId(), AgreementFixture.FIXTURE_USER, now, now);
		created.add(agreementId);
	}

	/** An agreement of this landlord, its draft completed with fees and tiers and sent, through the aggregate. */
	private BrokerageAgreement sentAgreement(OwnerRef owner, Instant sent) {
		BrokerageAgreement agreement = BrokerageAgreement.create(ids.generateId(), ids.generateId(), "P101",
				ids.generateId(), TransactionType.LONG_TERM_RENT, owner, ids.generateId(), ids.generateId(),
				ids.generateId(), PERIOD, ids.generateId(), sent.minus(1, ChronoUnit.HOURS));
		created.add(agreement.getId());
		VersionTerms terms = new VersionTerms(8_000_000L, new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1, List.of(
				new MandatoryFee("Điện", FeeBasis.AMOUNT, 3_500L, ChargeUnit.PER_KWH)));
		tx(() -> {
			agreements.create(agreement);
			return null;
		});
		tx(() -> {
			BrokerageAgreement read = agreements.findById(agreement.getId()).orElseThrow();
			agreements.update(read.editDraft(PERIOD, new PhotoConsent(true, true), terms, FEE_POLICY,
					sent.minus(30, ChronoUnit.MINUTES)));
			return null;
		});
		tx(() -> {
			agreements.update(agreements.findById(agreement.getId()).orElseThrow().sendDraft(sent));
			return null;
		});
		return tx(() -> agreements.findById(agreement.getId())).orElseThrow();
	}

	private List<String> tierRows(String versionId) {
		return jdbc.query("SELECT renewal, tier_no, from_months, percent FROM brokerage_agreement_version_fee_tiers"
				+ " WHERE version_id = ? ORDER BY renewal, tier_no", (row, index) -> row.getBoolean("renewal") + "|"
						+ row.getInt("tier_no") + "|" + row.getInt("from_months") + "|" + row.getInt("percent"),
				versionId);
	}

	private List<String> feeRows(String versionId) {
		return jdbc.query("SELECT fee_no, name, basis, amount, charge_unit FROM brokerage_agreement_version_fees"
				+ " WHERE version_id = ? ORDER BY fee_no", (row, index) -> row.getInt("fee_no") + "|"
						+ row.getString("name") + "|" + row.getString("basis") + "|" + row.getBigDecimal("amount")
						+ "|" + row.getString("charge_unit"), versionId);
	}

	private static void assertRefused(String constraint, String row, Runnable write) {
		DataIntegrityViolationException refused = assertThrows(DataIntegrityViolationException.class, write::run, row);
		assertTrue(refused.getMessage().contains(constraint), refused.getMessage());
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
