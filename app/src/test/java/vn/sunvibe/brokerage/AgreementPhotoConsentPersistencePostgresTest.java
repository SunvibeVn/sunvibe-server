package vn.sunvibe.brokerage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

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
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawals;
import vn.sunvibe.brokerage.core.domain.model.agreement.TermsDeposit;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;
import vn.sunvibe.brokerage.core.domain.repository.AgreementDomainRepository;
import vn.sunvibe.brokerage.core.domain.repository.AgreementPhotoConsentWithdrawalDomainRepository;
import vn.sunvibe.brokerage.core.infrastructure.persistence.entity.AgreementPhotoConsentWithdrawalEntity;
import vn.sunvibe.brokerage.core.infrastructure.persistence.repository.AgreementPhotoConsentWithdrawalJpaRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The agreement's photo withdrawal dates and the withdrawal records on a real PostgreSQL (brokerage-agreement E05-S9a
 * spec S9a-D1, S9a-D2, S9a-D7; MG-2, MG-3). The annotations are those of {@link AgreementPersistencePostgresTest}, so
 * they share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class AgreementPhotoConsentPersistencePostgresTest {

	private static final String TABLE = "brokerage_agreement_photo_consent_withdrawals";
	private static final String INDEX = "idx_brokerage_agreement_photo_consent_withdrawals_agreement";
	private static final String TYPE_CHECK = "ck_brokerage_agreement_photo_consent_withdrawals_type";
	private static final String REPORTED_ON_CHECK = "ck_brokerage_agreement_photo_consent_withdrawals_reported_on";
	private static final String CHANNEL_CHECK = "ck_brokerage_agreement_photo_consent_withdrawals_channel";
	private static final String RECORDER = "01JRECORDER000000000000000";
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
	private AgreementPhotoConsentWithdrawalJpaRepository withdrawalRows;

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

	// ==================== the schema (S9a-D2, MG-2) ====================

	/** S9a-D2: a type and a channel outside their lists and a date before 2000-01-01 are each refused by their CHECK. */
	@Test
	void schema_badTypeChannelOrDate_refusedByCheck() {
		String agreementId = fixture("ACTIVE", "EFFECTIVE");

		assertRefused(TYPE_CHECK, () -> insert(agreementId, "OUTSIDE", LocalDate.of(2026, 12, 1), "EMAIL", "Said so.",
				now()));
		assertRefused(CHANNEL_CHECK, () -> insert(agreementId, "INTERIOR", LocalDate.of(2026, 12, 1), "FAX", "Said so.",
				now()));
		assertRefused(REPORTED_ON_CHECK, () -> insert(agreementId, "EXTERIOR", LocalDate.of(1999, 12, 31), "EMAIL",
				"Said so.", now()));
		insert(agreementId, "BOTH", LocalDate.of(2000, 1, 1), "OTHER", "Said so.", now());
		assertEquals(1, records(agreementId));
	}

	/** S9a-D2: a source of 500 characters is stored whole. */
	@Test
	void schema_fiveHundredCharacterSource_stored() {
		String agreementId = fixture("ACTIVE", "EFFECTIVE");
		String source = "Chủ nhà gọi điện. ".repeat(28).substring(0, 500);

		insert(agreementId, "INTERIOR", LocalDate.of(2026, 12, 1), "PHONE_CALL", source, now());

		assertEquals(500, source.length());
		assertEquals(source, jdbc.queryForObject("SELECT source FROM " + TABLE + " WHERE agreement_id = ?", String.class,
				agreementId));
	}

	/** S9a-D2: a record goes with its agreement (ON DELETE CASCADE). */
	@Test
	void schema_agreementDeleted_recordsCascade() {
		String agreementId = fixture("ACTIVE", "EFFECTIVE");
		insert(agreementId, "INTERIOR", LocalDate.of(2026, 12, 1), "EMAIL", "An email.", now());
		insert(agreementId, "EXTERIOR", LocalDate.of(2026, 12, 2), "MESSAGE", "A message.", now());
		assertEquals(2, records(agreementId));

		AgreementFixture.delete(jdbc, List.of(agreementId));

		assertEquals(0, records(agreementId));
	}

	/** S9a-D2, U-8: the index of the foreign key exists and is valid; no constraint of the table is NOT VALID. */
	@Test
	void schema_indexValidNoConstraintNotValid() {
		List<Boolean> index = jdbc.queryForList("SELECT i.indisvalid FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid"
				+ " WHERE c.relname = ?", Boolean.class, INDEX);
		List<String> definition = jdbc.queryForList("SELECT pg_get_indexdef(c.oid) FROM pg_class c WHERE c.relname = ?",
				String.class, INDEX);
		List<String> constraints = jdbc.query("SELECT conname, convalidated FROM pg_constraint"
				+ " WHERE conrelid = ?::regclass ORDER BY conname",
				(row, rowNo) -> row.getString("conname") + "|" + row.getBoolean("convalidated"), TABLE);

		assertEquals(List.of(true), index);
		assertTrue(definition.getFirst().endsWith("(agreement_id, recorded_at DESC)"), definition.toString());
		assertEquals(List.of(CHANNEL_CHECK + "|true", REPORTED_ON_CHECK + "|true", TYPE_CHECK + "|true",
				"fk_" + TABLE + "_agreement|true", "pk_" + TABLE + "|true"), constraints);
	}

	// ==================== the records (S9a-D7, MG-2) ====================

	/** S9a-D7: newest first by recorded_at, then the greater id for one instant, at most the limit. */
	@Test
	void newestOf_recordedAtThenId_newestFirstAtMostLimit() {
		String agreementId = fixture("ACTIVE", "EFFECTIVE");
		Instant first = now().minus(2, ChronoUnit.HOURS);
		Instant later = now().minus(1, ChronoUnit.HOURS);
		PhotoConsentWithdrawal oldest = withdrawal(PhotoConsentWithdrawalType.INTERIOR, "Oldest.", first);
		PhotoConsentWithdrawal sameA = withdrawal(PhotoConsentWithdrawalType.EXTERIOR, "Same A.", later);
		PhotoConsentWithdrawal sameB = withdrawal(PhotoConsentWithdrawalType.BOTH, "Same B.", later);

		tx(() -> {
			withdrawals.record(agreementId, oldest);
			withdrawals.record(agreementId, sameA);
			withdrawals.record(agreementId, sameB);
			return null;
		});
		List<String> expected = jdbc.queryForList("SELECT source FROM " + TABLE + " WHERE agreement_id = ?"
				+ " ORDER BY recorded_at DESC, id DESC", String.class, agreementId);
		List<PhotoConsentWithdrawal> all = tx(() -> withdrawals.newestOf(agreementId, 20));
		List<PhotoConsentWithdrawal> two = tx(() -> withdrawals.newestOf(agreementId, 2));

		PhotoConsentWithdrawal newest = expected.getFirst().equals(sameA.source()) ? sameA : sameB;
		PhotoConsentWithdrawal second = newest == sameA ? sameB : sameA;

		assertEquals(List.of(newest.source(), second.source(), "Oldest."), expected);
		assertEquals(List.of(newest, second, oldest), all);
		assertEquals(List.of(newest, second), two);
		assertEquals(List.of(), tx(() -> withdrawals.newestOf(fixture("ACTIVE", "EFFECTIVE"), 20)));
	}

	/** BR-17: the entity's text names its id only, never the source, the channel or the date. */
	@Test
	void entity_toString_namesTheIdOnly() {
		String agreementId = fixture("ACTIVE", "EFFECTIVE");
		tx(() -> {
			withdrawals.record(agreementId, withdrawal(PhotoConsentWithdrawalType.INTERIOR, "Private words.", now()));
			return null;
		});
		String id = jdbc.queryForObject("SELECT id FROM " + TABLE + " WHERE agreement_id = ?", String.class, agreementId);

		AgreementPhotoConsentWithdrawalEntity entity = tx(() -> withdrawalRows.findById(id)).orElseThrow();
		String text = entity.toString();

		assertEquals("AgreementPhotoConsentWithdrawalEntity[" + id + "]", text);
		assertFalse(text.contains("Private words."), text);
		assertFalse(text.contains("EMAIL"), text);
		assertFalse(text.contains(entity.getReportedOn().toString()), text);
	}

	// ==================== the agreement's dates (S9a-D1, MG-3) ====================

	/**
	 * MG-3 (testing.md: the save of a loaded aggregate, its child rows seeded first): an agreement with its version, fee
	 * rows, tier rows and both dates saves through the guarded update and reads back equal, its child rows kept.
	 */
	@Test
	void update_bothDatesWithChildren_readBackEqual() {
		BrokerageAgreement agreement = sentAgreement(now().minus(2, ChronoUnit.HOURS));
		String versionId = agreement.getVersions().getFirst().getId();
		List<String> fees = feeRows(versionId);
		List<String> tiers = tierRows(versionId);
		Instant at = now();
		LocalDate today = AgreementVersion.todayInVietnam(at);
		PhotoConsentWithdrawals expected = new PhotoConsentWithdrawals(today.minusDays(3), today);

		tx(() -> {
			BrokerageAgreement read = agreements.findById(agreement.getId()).orElseThrow();
			agreements.update(read.recordPhotoConsentWithdrawal(PhotoConsentWithdrawal.of(PhotoConsentWithdrawalType.BOTH,
							today.minusDays(3), WithdrawalChannel.EMAIL, "Both.", today, RECORDER, at), at)
					.recordPhotoConsentWithdrawal(PhotoConsentWithdrawal.of(PhotoConsentWithdrawalType.EXTERIOR, today,
							WithdrawalChannel.PHONE_CALL, "Exterior again.", today, RECORDER, at), at));
			return null;
		});
		BrokerageAgreement first = tx(() -> agreements.findById(agreement.getId())).orElseThrow();
		tx(() -> {
			agreements.update(agreements.findById(agreement.getId()).orElseThrow());
			return null;
		});
		BrokerageAgreement second = tx(() -> agreements.findById(agreement.getId())).orElseThrow();
		BrokerageAgreement fromSet = tx(() -> agreements.findAllById(List.of(agreement.getId()))).getFirst();

		for (BrokerageAgreement read : List.of(first, second, fromSet)) {
			assertEquals(expected, read.getPhotoConsentWithdrawals());
			assertEquals(AgreementStatus.AWAITING_CONFIRMATION, read.getStatus());
			assertEquals(FEE_POLICY, read.getVersions().getFirst().getFee());
			assertEquals(agreement.getVersions().getFirst().getTerms(), read.getVersions().getFirst().getTerms());
		}
		assertEquals(fees, feeRows(versionId));
		assertEquals(tiers, tierRows(versionId));
		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM brokerage_agreements WHERE id = ?", agreement.getId());
		assertEquals(Date.valueOf(today.minusDays(3)), row.get("interior_photos_withdrawn_on"));
		assertEquals(Date.valueOf(today), row.get("exterior_photos_withdrawn_on"));
	}

	/** MG-3: a suspension's copy of the agreement, saved by update, keeps both stored dates. */
	@Test
	void update_byAnotherCommand_keepsBothDates() {
		String agreementId = fixture("ACTIVE", "EFFECTIVE");
		LocalDate interior = LocalDate.of(2026, 11, 30);
		LocalDate exterior = LocalDate.of(2026, 12, 1);
		jdbc.update("UPDATE brokerage_agreements SET interior_photos_withdrawn_on = ?, exterior_photos_withdrawn_on = ?"
				+ " WHERE id = ?", Date.valueOf(interior), Date.valueOf(exterior), agreementId);
		Instant at = now();

		tx(() -> {
			agreements.update(agreements.findById(agreementId).orElseThrow().suspend(at));
			return null;
		});
		BrokerageAgreement read = tx(() -> agreements.findById(agreementId)).orElseThrow();

		assertEquals(AgreementStatus.SUSPENDED, read.getStatus());
		assertEquals(new PhotoConsentWithdrawals(interior, exterior), read.getPhotoConsentWithdrawals());
		Map<String, Object> row = jdbc.queryForMap("SELECT * FROM brokerage_agreements WHERE id = ?", agreementId);
		assertEquals(Date.valueOf(interior), row.get("interior_photos_withdrawn_on"));
		assertEquals(Date.valueOf(exterior), row.get("exterior_photos_withdrawn_on"));
		assertNotNull(row.get("updated_at"));
	}

	// ==================== helpers ====================

	/** A fixture agreement of a new unit and lead in that state, with its version 1 in that state. */
	private String fixture(String agreementStatus, String versionStatus) {
		String agreementId = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(), agreementStatus,
				versionStatus);
		created.add(agreementId);
		return agreementId;
	}

	private static PhotoConsentWithdrawal withdrawal(PhotoConsentWithdrawalType type, String source, Instant at) {
		LocalDate today = AgreementVersion.todayInVietnam(at);
		return PhotoConsentWithdrawal.of(type, today.minusDays(1), WithdrawalChannel.EMAIL, source, today, RECORDER, at);
	}

	private void insert(String agreementId, String type, LocalDate reportedOn, String channel, String source,
			Instant recordedAt) {
		jdbc.update("INSERT INTO " + TABLE + " (id, agreement_id, withdrawal_type, reported_on, channel, source,"
				+ " recorded_by, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)", ids.generateId(), agreementId, type,
				Date.valueOf(reportedOn), channel, source, RECORDER, Timestamp.from(recordedAt));
	}

	private int records(String agreementId) {
		Integer count = jdbc.queryForObject("SELECT count(*) FROM " + TABLE + " WHERE agreement_id = ?", Integer.class,
				agreementId);
		return count == null ? 0 : count;
	}

	/** An agreement created, its draft completed with fees and tiers and sent at {@code sent}, through the aggregate. */
	private BrokerageAgreement sentAgreement(Instant sent) {
		BrokerageAgreement agreement = BrokerageAgreement.create(ids.generateId(), ids.generateId(), "P101",
				ids.generateId(), TransactionType.LONG_TERM_RENT, ids.generateId(), ids.generateId(), ids.generateId(),
				ids.generateId(), PERIOD, ids.generateId(), sent.minus(1, ChronoUnit.HOURS));
		created.add(agreement.getId());
		VersionTerms terms = new VersionTerms(8_000_000L, new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1, List.of(
				new MandatoryFee("Điện", FeeBasis.AMOUNT, 3_500L, ChargeUnit.PER_KWH),
				new MandatoryFee("Nước", FeeBasis.AMOUNT, 20_000L, ChargeUnit.PER_M3)));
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
