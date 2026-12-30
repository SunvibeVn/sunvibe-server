package vn.sunvibe.brokerage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawals;
import vn.sunvibe.brokerage.core.domain.model.agreement.TermsDeposit;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.domain.repository.AgreementDomainRepository;
import vn.sunvibe.brokerage.core.domain.repository.AgreementPhotoConsentWithdrawalDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The photo permission withdrawals on a real PostgreSQL (brokerage-agreement US-7, BR-9, E-17; E05-S9b spec S9b-D1,
 * S9b-D2, S9b-D7; MG-2, MG-3, MG-5): the CHECKs and the index of the records' table, the records with their agreement,
 * the two dates of the agreement's row through every save, and the check before a rollback. The annotations are those of
 * {@link AgreementEndPersistencePostgresTest}, so both share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class AgreementPhotoConsentPersistencePostgresTest {

	private static final String TABLE = "brokerage_agreement_photo_consent_withdrawals";
	private static final String INDEX = "idx_brokerage_agreement_photo_consent_withdrawals_agreement";
	private static final String SALE = "01JSALE0000000000000000000";
	private static final LocalDate INTERIOR_DATE = LocalDate.parse("2026-12-20");
	private static final LocalDate EXTERIOR_DATE = LocalDate.parse("2026-12-10");
	private static final AgreementPeriod PERIOD =
			new AgreementPeriod(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31"));
	private static final BrokerageFee FEE_POLICY = new BrokerageFee(
			FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, List.of(new FeeTier(1, 50), new FeeTier(12, 100)), null, null),
			7, FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, List.of(new FeeTier(1, 30)), null, null),
			new EarlyLeaseEndRefund(EarlyLeaseEndType.PARTIAL_REFUND, 50, 3), 90);

	@Autowired
	private AgreementDomainRepository agreements;

	@Autowired
	private AgreementPhotoConsentWithdrawalDomainRepository withdrawals;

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

	// ==================== the records' table (MG-2) ====================

	@Test
	void checks_badTypeChannelOrDate_refused() {
		String agreementId = fixture("ACTIVE");

		assertRefused("ck_" + TABLE + "_type", () -> insert(agreementId, "GARDEN", "2026-12-20", "EMAIL"));
		assertRefused("ck_" + TABLE + "_channel", () -> insert(agreementId, "INTERIOR", "2026-12-20", "FAX"));
		assertRefused("ck_" + TABLE + "_reported_on", () -> insert(agreementId, "INTERIOR", "1999-12-31", "EMAIL"));
		assertEquals(0, records(agreementId));

		for (String type : List.of("INTERIOR", "EXTERIOR", "BOTH")) {
			insert(agreementId, type, "2000-01-01", "EMAIL");
		}
		for (String channel : List.of("PHONE_CALL", "IN_PERSON", "MESSAGE", "EMAIL", "OTHER")) {
			insert(agreementId, "BOTH", "2026-12-20", channel);
		}
		assertEquals(8, records(agreementId));
	}

	@Test
	void source_fiveHundredCharacters_stored() {
		String agreementId = fixture("ACTIVE");
		PhotoConsentWithdrawal longest = withdrawal(PhotoConsentWithdrawalType.BOTH, "ộ".repeat(500), now());

		append(agreementId, longest);

		assertEquals(List.of(longest), tx(() -> withdrawals.newestOf(agreementId, 20)));
		assertEquals("ộ".repeat(500), jdbc.queryForObject("SELECT source FROM " + TABLE + " WHERE agreement_id = ?",
				String.class, agreementId));
	}

	/** S9b-D2: a record goes with its agreement. */
	@Test
	void agreementDeleted_recordsDeleted() {
		String agreementId = fixture("ACTIVE");
		append(agreementId, withdrawal(PhotoConsentWithdrawalType.INTERIOR, "The owner called.", now()));
		assertEquals(1, records(agreementId));

		AgreementFixture.delete(jdbc, List.of(agreementId));

		assertEquals(0, records(agreementId));
	}

	@Test
	void schema_indexValidNoConstraintLeftUnvalidated() {
		assertEquals("true|CREATE INDEX " + INDEX + " ON public." + TABLE
				+ " USING btree (agreement_id, recorded_at DESC)", jdbc.queryForObject("SELECT i.indisvalid || '|' ||"
						+ " pg_get_indexdef(i.indexrelid) FROM pg_index i WHERE i.indexrelid = ?::regclass", String.class,
						INDEX));
		assertEquals(List.of("ck_" + TABLE + "_channel|true", "ck_" + TABLE + "_reported_on|true",
				"ck_" + TABLE + "_type|true", "fk_" + TABLE + "_agreement|true", "pk_" + TABLE + "|true"),
				jdbc.queryForList("SELECT conname || '|' || convalidated FROM pg_constraint WHERE conrelid = ?::regclass"
						+ " ORDER BY conname", String.class, TABLE));
	}

	/** persistence.md: newest recorded first; two records of one microsecond keep one order, the greater id first. */
	@Test
	void newestOf_newestFirstThenIdBounded() {
		String agreementId = fixture("ACTIVE");
		Instant at = now();
		append(agreementId, withdrawal(PhotoConsentWithdrawalType.BOTH, "Oldest.", at.minus(1, ChronoUnit.MICROS)));
		append(agreementId, withdrawal(PhotoConsentWithdrawalType.INTERIOR, "One.", at));
		append(agreementId, withdrawal(PhotoConsentWithdrawalType.EXTERIOR, "Two.", at));
		append(fixture("ACTIVE"), withdrawal(PhotoConsentWithdrawalType.BOTH, "Another agreement.", at));
		List<String> sameMoment = jdbc.queryForList("SELECT source FROM " + TABLE + " WHERE agreement_id = ?"
				+ " AND source <> 'Oldest.' ORDER BY id DESC", String.class, agreementId);

		List<String> all = sources(agreementId, 20);

		assertEquals(List.of(sameMoment.get(0), sameMoment.get(1), "Oldest."), all);
		assertEquals(sameMoment, sources(agreementId, 2));
	}

	// ==================== the two dates of the agreement's row (MG-3) ====================

	/**
	 * MG-3 (testing.md: the save of a loaded aggregate, its child rows seeded first): an agreement with its version, fee
	 * rows and tier rows saves the two dates, which differ, and reloads equal, its child rows kept.
	 */
	@Test
	void update_twoDifferentDates_savedAndReloadedEqual() {
		BrokerageAgreement agreement = sentAgreement(now().minus(2, ChronoUnit.HOURS));
		String versionId = agreement.getVersions().getFirst().getId();
		List<String> fees = feeRows(versionId);
		List<String> tiers = tierRows(versionId);
		Instant at = now();

		tx(() -> {
			BrokerageAgreement read = agreements.findById(agreement.getId()).orElseThrow();
			agreements.update(read
					.recordPhotoConsentWithdrawal(new PhotoConsentWithdrawal(PhotoConsentWithdrawalType.INTERIOR,
							INTERIOR_DATE, WithdrawalChannel.MESSAGE, "The owner wrote.", SALE, at), at)
					.recordPhotoConsentWithdrawal(new PhotoConsentWithdrawal(PhotoConsentWithdrawalType.EXTERIOR,
							EXTERIOR_DATE, WithdrawalChannel.MESSAGE, "The owner wrote.", SALE, at), at));
			return null;
		});
		BrokerageAgreement first = tx(() -> agreements.findById(agreement.getId())).orElseThrow();
		tx(() -> {
			agreements.update(agreements.findById(agreement.getId()).orElseThrow());
			return null;
		});
		BrokerageAgreement second = tx(() -> agreements.findById(agreement.getId())).orElseThrow();

		for (BrokerageAgreement read : List.of(first, second)) {
			assertEquals(new PhotoConsentWithdrawals(INTERIOR_DATE, EXTERIOR_DATE), read.getPhotoConsentWithdrawals());
			assertEquals(AgreementStatus.AWAITING_CONFIRMATION, read.getStatus());
			assertEquals(at, read.getUpdatedAt());
			assertEquals(FEE_POLICY, read.getVersions().getFirst().getFee());
			assertEquals(agreement.getVersions().getFirst().getTerms(), read.getVersions().getFirst().getTerms());
		}
		assertEquals(fees, feeRows(versionId));
		assertEquals(tiers, tierRows(versionId));
		assertDates(agreement.getId());
	}

	/** MG-3 (brokerage-agreement E-17): a save by another command writes the whole row and keeps both dates. */
	@Test
	void suspension_afterAWithdrawal_keepsBothDates() {
		String agreementId = fixture("ACTIVE");
		jdbc.update("UPDATE brokerage_agreements SET interior_photos_withdrawn_on = ?, exterior_photos_withdrawn_on = ?"
				+ " WHERE id = ?", Date.valueOf(INTERIOR_DATE), Date.valueOf(EXTERIOR_DATE), agreementId);

		tx(() -> {
			agreements.update(agreements.findById(agreementId).orElseThrow().suspend(now()));
			return null;
		});

		assertEquals("SUSPENDED", jdbc.queryForObject("SELECT status FROM brokerage_agreements WHERE id = ?",
				String.class, agreementId));
		assertDates(agreementId);
	}

	// ==================== the check before a rollback (MG-5) ====================

	/**
	 * MG-5 (E05-S9b spec section 10): the one statement of scripts/ops/README.md section 7 before a rollback below
	 * E05-S9b, read from the file and run as written, lists every agreement that has a record and has not ended, with its
	 * ids and its two dates and nothing of how the owner's word came (brokerage-agreement BR-17). The entry names the
	 * switch that keeps new photos off. Only this test's agreements are compared: the database is shared.
	 */
	@Test
	void readme_photoPermissionStatement_listsUnfinishedAgreementsWithARecord() throws IOException {
		String entry = readmeEntry("- **The photo permission before a rollback below E05-S9b**");
		String statement = onlyStatement(entry);
		List<String> expected = new ArrayList<>();
		for (String unfinished : List.of("DRAFTING", "AWAITING_CONFIRMATION", "ACTIVE", "SUSPENDED")) {
			String agreementId = withRecord(unfinished);
			expected.add(agreementId + "|" + jdbc.queryForObject("SELECT unit_id FROM brokerage_agreements WHERE id = ?",
					String.class, agreementId) + "|" + INTERIOR_DATE + "|" + EXTERIOR_DATE);
		}
		for (String ended : List.of("TERMINATED", "EXPIRED", "CANCELLED")) {
			withRecord(ended);
		}
		fixture("ACTIVE");

		List<Map<String, Object>> rows = jdbc.queryForList(statement).stream()
				.filter(row -> created.contains((String) row.get("id"))).toList();

		assertEquals(expected.stream().sorted().toList(), rows.stream().map(row -> row.get("id") + "|" + row.get("unit_id")
				+ "|" + row.get("interior_photos_withdrawn_on") + "|" + row.get("exterior_photos_withdrawn_on")).toList());
		for (Map<String, Object> row : rows) {
			assertEquals(List.of("id", "unit_id", "interior_photos_withdrawn_on", "exterior_photos_withdrawn_on"),
					List.copyOf(row.keySet()));
		}
		assertTrue(entry.contains("`APP_LISTING_MEDIA_UPLOADENABLED=false`"), entry);
	}

	/**
	 * The statement of the same section that compares the two dates with the records, run as written in a transaction that
	 * may only read: an agreement whose dates are the latest of its records, or that has neither, is not listed.
	 */
	@Test
	void readme_datesAgainstRecordsStatement_listsOnlyAgreementsThatDiffer() throws IOException {
		String statement = onlyStatement(readmeEntry("- **The two dates of the photo permission against the records**"));
		fixture("ACTIVE");
		String fits = withDates("ACTIVE", INTERIOR_DATE, EXTERIOR_DATE);
		insert(fits, "BOTH", "2026-12-10", "EMAIL");
		insert(fits, "INTERIOR", "2026-12-20", "EMAIL");
		insert(fits, "INTERIOR", "2026-12-01", "EMAIL");
		String endedAndEarlier = withDates("TERMINATED", EXTERIOR_DATE, null);
		insert(endedAndEarlier, "INTERIOR", "2026-12-20", "EMAIL");
		String dateMissing = withDates("ACTIVE", INTERIOR_DATE, null);
		insert(dateMissing, "BOTH", "2026-12-20", "EMAIL");
		String noRecord = withDates("DRAFTING", null, EXTERIOR_DATE);

		TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
		readOnly.setReadOnly(true);
		List<Map<String, Object>> rows = readOnly.execute(status -> jdbc.queryForList(statement)).stream()
				.filter(row -> created.contains((String) row.get("id"))).toList();

		assertEquals(List.of(endedAndEarlier + "|2026-12-10|2026-12-20|null|null",
				dateMissing + "|2026-12-20|2026-12-20|null|2026-12-20", noRecord + "|null|null|2026-12-10|null").stream()
				.sorted().toList(), rows.stream().map(row -> row.get("id") + "|" + row.get("interior_photos_withdrawn_on")
						+ "|" + row.get("interior_in_records") + "|" + row.get("exterior_photos_withdrawn_on") + "|"
						+ row.get("exterior_in_records")).toList());
		assertEquals(List.of("id", "unit_id", "interior_photos_withdrawn_on", "interior_in_records",
				"exterior_photos_withdrawn_on", "exterior_in_records"), List.copyOf(rows.getFirst().keySet()));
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

	/** A fixture agreement in that state with one record of both items and the two dates on its row. */
	private String withRecord(String agreementStatus) {
		String agreementId = fixture(agreementStatus);
		insert(agreementId, "BOTH", "2026-12-20", "PHONE_CALL");
		jdbc.update("UPDATE brokerage_agreements SET interior_photos_withdrawn_on = ?, exterior_photos_withdrawn_on = ?"
				+ " WHERE id = ?", Date.valueOf(INTERIOR_DATE), Date.valueOf(EXTERIOR_DATE), agreementId);
		return agreementId;
	}

	/** A fixture agreement in that state with these two dates on its row; null for none. */
	private String withDates(String agreementStatus, LocalDate interiorOrNull, LocalDate exteriorOrNull) {
		String agreementId = fixture(agreementStatus);
		jdbc.update("UPDATE brokerage_agreements SET interior_photos_withdrawn_on = ?::date,"
				+ " exterior_photos_withdrawn_on = ?::date WHERE id = ?", Objects.toString(interiorOrNull, null),
				Objects.toString(exteriorOrNull, null), agreementId);
		return agreementId;
	}

	private void assertDates(String agreementId) {
		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM brokerage_agreements WHERE id = ?", agreementId);
		assertEquals(Date.valueOf(INTERIOR_DATE), row.get("interior_photos_withdrawn_on"));
		assertEquals(Date.valueOf(EXTERIOR_DATE), row.get("exterior_photos_withdrawn_on"));
	}

	/** A fixture agreement of a new unit and lead in that state, its version 1 in effect. */
	private String fixture(String agreementStatus) {
		String agreementId = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(), agreementStatus,
				"EFFECTIVE");
		created.add(agreementId);
		return agreementId;
	}

	private static PhotoConsentWithdrawal withdrawal(PhotoConsentWithdrawalType type, String source, Instant at) {
		return new PhotoConsentWithdrawal(type, INTERIOR_DATE, WithdrawalChannel.PHONE_CALL, source, SALE, at);
	}

	private void append(String agreementId, PhotoConsentWithdrawal withdrawal) {
		tx(() -> {
			withdrawals.record(agreementId, withdrawal);
			return null;
		});
	}

	private List<String> sources(String agreementId, int limit) {
		return tx(() -> withdrawals.newestOf(agreementId, limit)).stream().map(PhotoConsentWithdrawal::source).toList();
	}

	private void insert(String agreementId, String type, String reportedOn, String channel) {
		jdbc.update("INSERT INTO " + TABLE + " (id, agreement_id, withdrawal_type, reported_on, channel, source,"
				+ " recorded_by, recorded_at) VALUES (?, ?, ?, ?, ?, 'The owner called.', ?, ?)", ids.generateId(),
				agreementId, type, Date.valueOf(reportedOn), channel, SALE, Timestamp.from(now()));
	}

	private int records(String agreementId) {
		Integer count = jdbc.queryForObject("SELECT count(*) FROM " + TABLE + " WHERE agreement_id = ?", Integer.class,
				agreementId);
		return count == null ? 0 : count;
	}

	/** An agreement created, its draft completed with fees and tiers and sent at {@code sent}, through the aggregate. */
	private BrokerageAgreement sentAgreement(Instant sent) {
		BrokerageAgreement agreement = BrokerageAgreement.create(ids.generateId(), ids.generateId(), "P101",
				ids.generateId(), TransactionType.LONG_TERM_RENT, OwnerRef.user(ids.generateId()), ids.generateId(),
				ids.generateId(), ids.generateId(), PERIOD, ids.generateId(), sent.minus(1, ChronoUnit.HOURS));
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

	private static void assertRefused(String constraint, Runnable write) {
		DataIntegrityViolationException refused = assertThrows(DataIntegrityViolationException.class, write::run,
				constraint);
		assertTrue(refused.getMessage().contains(constraint), refused.getMessage());
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
