package vn.sunvibe.brokerage;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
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
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationDecision;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementPeriod;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementVersion;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageAgreement;
import vn.sunvibe.brokerage.core.domain.model.agreement.BrokerageFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.DepositBasis;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndRefund;
import vn.sunvibe.brokerage.core.domain.model.agreement.EarlyLeaseEndType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormula;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeFormulaType;
import vn.sunvibe.brokerage.core.domain.model.agreement.FeeTier;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperActivationStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocumentType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperRecord;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.RecordingStatement;
import vn.sunvibe.brokerage.core.domain.model.agreement.TermsDeposit;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.domain.repository.AgreementDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * The paper record of a version and the activation on it on a real PostgreSQL (E05-S11 spec S11-D3, S11-D6, S11-D8,
 * S11-D9, section 5.3; MG-1): the two CHECKs validated and the partial index, the combinations each CHECK accepts or
 * refuses, the adapter's write and read back, and the lapse job's third selection. The annotations, fixtures and cleanup
 * are those of {@link AgreementPersistencePostgresTest}, so both share one context and no row of this class outlives its
 * test in the context's shared database. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class AgreementPaperPersistencePostgresTest {

	private static final String PAPER_CHECK = "ck_brokerage_agreement_versions_paper_record";
	private static final String ACTIVATION_CHECK = "ck_brokerage_agreement_versions_activation";
	private static final String PAPER_INDEX = "idx_brokerage_agreement_versions_recorded_paper_at";
	private static final String CHECK_VIOLATION = "23514";
	/** A start still ahead in Vietnam, so an activation stays ACTIVATED (brokerage-agreement BR-6). */
	private static final LocalDate START = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(60);
	private static final AgreementPeriod PERIOD = new AgreementPeriod(START, START.plusMonths(12).minusDays(1));
	private static final List<String> PAPER_DOCUMENT = List.of("paper_document_type = 'CONTRACT'",
			"paper_document_number = 'HDMG-1'", "paper_signed_on = DATE '2026-12-09'",
			"paper_owner_signatory_name = 'Owner A'", "paper_sunvibe_signatory_name = 'Staff B'",
			"paper_sunvibe_signatory_title = 'Director'");
	private static final String RECORDER = "paper_recorded_by = '01JRECORDER000000000000000'";
	private static final String NOT_SIGNED = "paper_outcome = 'NOT_SIGNED', " + RECORDER + ", paper_recorded_at = now()";
	private static final String NO_PAPER = "paper_outcome = NULL, paper_recorded_by = NULL, paper_recorded_at = NULL,"
			+ " paper_statement_version = NULL, paper_document_type = NULL, paper_document_number = NULL,"
			+ " paper_signed_on = NULL, paper_owner_signatory_name = NULL, paper_sunvibe_signatory_name = NULL,"
			+ " paper_sunvibe_signatory_title = NULL, paper_not_signed_reason = NULL";
	private static final String OWNER_CONFIRMATION = "owner_answer = 'CONFIRMED',"
			+ " owner_answered_by = '01JOWNER000000000000000000', owner_answered_at = now() - interval '1 day',"
			+ " owner_statement_version = 'brokerage-agreement-2026-11'";
	private static final String DOCUMENT = "signed_document_number = 'HDMG-1', signed_document_date = DATE '2026-11-16',"
			+ " sunvibe_signatory_name = 'A', sunvibe_signatory_title = 'B'";
	private static final String DECIDED = "activation_decided_by = '01JMANAGER0000000000000000',"
			+ " activation_decided_at = now()";
	private static final String PAPER_ACTIVATION = "activation_decision = 'ACTIVATED',"
			+ " activation_statement_version = 'brokerage-activation-2026-12', owner_called_at = now() - interval '1 hour', "
			+ DECIDED;
	private static final String OLD_ACTIVATION = "activation_decision = 'ACTIVATED',"
			+ " activation_statement_version = 'brokerage-activation-2026-11', " + DOCUMENT + ", " + DECIDED;
	private static final BrokerageFee FEE = new BrokerageFee(
			FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, List.of(new FeeTier(1, 50), new FeeTier(12, 100)), null, null),
			7, FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, List.of(new FeeTier(1, 30)), null, null),
			new EarlyLeaseEndRefund(EarlyLeaseEndType.PARTIAL_REFUND, 50, 3), 90);
	private static final PaperDocument PAPER = new PaperDocument(PaperDocumentType.ANNEX, "HDMG-2026/014",
			LocalDate.parse("2026-12-09"), "Nguyen Van A", "Tran Thi B", "Director");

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

	/** S11-D9: migration 3 validated both CHECKs the first two added NOT VALID; migration 4 added the partial index. */
	@Test
	void migrations_paperChecks_validated() {
		Map<String, Boolean> validated = new HashMap<>();
		Map<String, String> definitions = new HashMap<>();
		jdbc.queryForList("SELECT conname, convalidated, pg_get_constraintdef(oid) AS definition FROM pg_constraint"
				+ " WHERE conrelid = 'brokerage_agreement_versions'::regclass AND conname IN (?, ?)", PAPER_CHECK,
				ACTIVATION_CHECK).forEach(row -> {
					validated.put((String) row.get("conname"), (Boolean) row.get("convalidated"));
					definitions.put((String) row.get("conname"), (String) row.get("definition"));
				});

		assertEquals(Map.of(PAPER_CHECK, true, ACTIVATION_CHECK, true), validated);
		assertTrue(definitions.get(ACTIVATION_CHECK).contains("owner_called_at")
				&& definitions.get(ACTIVATION_CHECK).contains("paper_outcome"), definitions.get(ACTIVATION_CHECK));
		String index = jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE schemaname = 'public'"
				+ " AND indexname = ?", String.class, PAPER_INDEX);
		assertTrue(index.contains("(paper_recorded_at)") && index.contains("WHERE")
				&& index.contains("'OWNER_CONFIRMED'") && index.contains("'SIGNED'"), index);
	}

	/**
	 * MG-1: a sent version holds either no paper column, or a whole SIGNED record (statement and the six document
	 * columns, no reason, never on OWNER_REJECTED) or a whole NOT_SIGNED one (no statement or document column, only on
	 * OWNER_REJECTED), never beside an owner answer and never on a version still waiting.
	 */
	@Test
	void paperCheck_combinations_acceptedOrRefused() {
		String agreementId = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(),
				"AWAITING_CONFIRMATION", "AWAITING_OWNER");
		created.add(agreementId);
		String versionId = versionIdOf(agreementId);
		setVersion(versionId, "sent_at = now() - interval '2 days'");

		assertRefused(PAPER_CHECK, () -> setVersion(versionId, signed(-1)));
		assertDoesNotThrow(() -> setVersion(versionId, "status = 'OWNER_CONFIRMED'"));
		assertRefused(PAPER_CHECK, () -> setVersion(versionId, RECORDER));
		assertRefused(PAPER_CHECK, () -> setVersion(versionId, signed(-1) + ", " + OWNER_CONFIRMATION));
		for (int leftOut = 0; leftOut < PAPER_DOCUMENT.size(); leftOut++) {
			int column = leftOut;
			assertRefused(PAPER_CHECK, () -> setVersion(versionId, signed(column)));
		}
		assertRefused(PAPER_CHECK, () -> setVersion(versionId, "paper_outcome = 'SIGNED', " + RECORDER
				+ ", paper_recorded_at = now(), " + String.join(", ", PAPER_DOCUMENT)));
		assertRefused(PAPER_CHECK, () -> setVersion(versionId, signed(-1) + ", paper_not_signed_reason = 'x'"));
		assertRefused(PAPER_CHECK, () -> setVersion(versionId, NOT_SIGNED));
		assertRefused(PAPER_CHECK, () -> setVersion(versionId, "status = 'OWNER_REJECTED', " + signed(-1)));
		assertRefused(PAPER_CHECK, () -> setVersion(versionId, "status = 'OWNER_REJECTED', " + NOT_SIGNED
				+ ", paper_document_number = 'HDMG-1'"));
		assertRefused(PAPER_CHECK, () -> setVersion(versionId, "status = 'OWNER_REJECTED', " + NOT_SIGNED
				+ ", paper_statement_version = 'brokerage-paper-record-2026-12'"));

		assertDoesNotThrow(() -> setVersion(versionId, signed(-1)));
		assertEquals("SIGNED", jdbc.queryForObject("SELECT paper_outcome FROM brokerage_agreement_versions"
				+ " WHERE id = ?", String.class, versionId));
		assertDoesNotThrow(() -> setVersion(versionId, NO_PAPER));
		assertDoesNotThrow(() -> setVersion(versionId, "status = 'OWNER_REJECTED', " + NOT_SIGNED
				+ ", paper_not_signed_reason = 'Owner wants more.'"));
		assertDoesNotThrow(() -> setVersion(versionId, "paper_not_signed_reason = NULL"));
	}

	/**
	 * MG-1, SV-366 (1): a stored record keeps its version's sending time, its recorder and its time; each is taken away
	 * alone from a whole record that the CHECK accepts, for both outcomes.
	 */
	@Test
	void paperCheck_sendingRecorderOrTimeAloneMissing_refused() {
		for (List<String> record : List.of(List.of("OWNER_CONFIRMED", signed(-1)),
				List.of("OWNER_REJECTED", NOT_SIGNED))) {
			String agreementId = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(),
					"AWAITING_CONFIRMATION", record.get(0));
			created.add(agreementId);
			String versionId = versionIdOf(agreementId);
			assertDoesNotThrow(() -> setVersion(versionId, "sent_at = now() - interval '2 days', " + record.get(1)));

			for (String column : List.of("sent_at", "paper_recorded_by", "paper_recorded_at")) {
				assertRefused(PAPER_CHECK, () -> setVersion(versionId, column + " = NULL"));
			}
		}
	}

	/**
	 * S11-D9 migration 2: the activation CHECK, same name, widened by the paper shape: an activation on a SIGNED record
	 * holds the call time and no document column; the call time never sits on the owner-answer basis, nor on a refusal;
	 * the old shape on an owner confirmation is still accepted.
	 */
	@Test
	void activationCheck_paperShape_acceptedOrRefused() {
		String paperAgreement = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(), "ACTIVE",
				"EFFECTIVE");
		created.add(paperAgreement);
		String paperVersion = versionIdOf(paperAgreement);
		setVersion(paperVersion, "sent_at = now() - interval '2 days', " + signed(-1));

		assertRefused(ACTIVATION_CHECK, () -> setVersion(paperVersion, "owner_called_at = now()"));
		assertRefused(ACTIVATION_CHECK, () -> setVersion(paperVersion, PAPER_ACTIVATION
				+ ", signed_document_number = 'HDMG-1'"));
		assertRefused(ACTIVATION_CHECK, () -> setVersion(paperVersion, PAPER_ACTIVATION
				+ ", sunvibe_signatory_title = 'B'"));
		assertRefused(ACTIVATION_CHECK, () -> setVersion(paperVersion, "activation_decision = 'ACTIVATED',"
				+ " activation_statement_version = 'brokerage-activation-2026-12', " + DECIDED));
		assertRefused(ACTIVATION_CHECK, () -> setVersion(paperVersion, OLD_ACTIVATION));
		assertRefused(ACTIVATION_CHECK, () -> setVersion(paperVersion, "status = 'ACTIVATION_REFUSED',"
				+ " activation_decision = 'REFUSED', activation_refusal_type = 'RECORD_WRONG',"
				+ " owner_called_at = now(), " + DECIDED));
		assertDoesNotThrow(() -> setVersion(paperVersion, PAPER_ACTIVATION));
		assertDoesNotThrow(() -> setVersion(paperVersion, "status = 'ACTIVATION_REFUSED', activation_decision = 'REFUSED',"
				+ " activation_statement_version = NULL, owner_called_at = NULL,"
				+ " activation_refusal_type = 'RECORD_WRONG'"));

		String ownerAgreement = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(), "ACTIVE",
				"EFFECTIVE");
		created.add(ownerAgreement);
		String ownerVersion = versionIdOf(ownerAgreement);
		setVersion(ownerVersion, "sent_at = now() - interval '2 days', " + OWNER_CONFIRMATION);

		assertRefused(ACTIVATION_CHECK, () -> setVersion(ownerVersion, PAPER_ACTIVATION));
		assertRefused(ACTIVATION_CHECK, () -> setVersion(ownerVersion, OLD_ACTIVATION + ", owner_called_at = now()"));
		assertDoesNotThrow(() -> setVersion(ownerVersion, OLD_ACTIVATION));
		assertEquals("HDMG-1", jdbc.queryForObject("SELECT signed_document_number FROM brokerage_agreement_versions"
				+ " WHERE id = ?", String.class, ownerVersion));
	}

	/**
	 * SV-366 (1): the check of scripts/ops/README.md section 7 before a rollback below E05-S11, read from the file: it
	 * counts each decision that the older code cannot read (an activation or a refusal on a paper record, a refusal with
	 * one of the two reasons added by that slice) and none that it can. Counted as a difference: the database is shared.
	 */
	@Test
	void readme_rollbackStatement_countsOnlyWhatOlderCodeCannotRead() throws IOException {
		String statement = rollbackStatements().getFirst();
		String refused = "status = 'ACTIVATION_REFUSED', activation_decision = 'REFUSED', " + DECIDED
				+ ", activation_refusal_type = ";
		String sent = "sent_at = now() - interval '2 days', ";
		List<Long> added = new ArrayList<>();

		for (String assignments : List.of(sent + signed(-1), sent + OWNER_CONFIRMATION + ", " + OLD_ACTIVATION,
				sent + OWNER_CONFIRMATION + ", " + refused + "'DOCUMENT_DIFFERS'",
				sent + signed(-1) + ", " + PAPER_ACTIVATION, sent + signed(-1) + ", " + refused + "'DOCUMENT_DIFFERS'",
				sent + OWNER_CONFIRMATION + ", " + refused + "'RECORD_WRONG'",
				sent + OWNER_CONFIRMATION + ", " + refused + "'OWNER_DENIED'")) {
			long before = jdbc.queryForObject(statement, Long.class);
			String agreementId = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(), "ACTIVE",
					"EFFECTIVE");
			created.add(agreementId);
			setVersion(versionIdOf(agreementId), assignments);
			added.add(jdbc.queryForObject(statement, Long.class) - before);
		}

		assertEquals(List.of(0L, 0L, 0L, 1L, 1L, 1L, 1L), added);
	}

	/**
	 * SV-366: the check of the same entry after the next deploy: it counts a version that a landlord confirmed on the
	 * website while the older code ran, which has no paper record, and none that waits, has its paper or was decided.
	 */
	@Test
	void readme_afterRollbackStatement_countsOnlyWhatWasConfirmedWithoutPaper() throws IOException {
		String statement = rollbackStatements().get(1);
		String sent = "sent_at = now() - interval '2 days', ";
		List<Long> added = new ArrayList<>();

		for (String assignments : List.of(sent + "status = 'AWAITING_OWNER'",
				sent + "status = 'OWNER_CONFIRMED', " + signed(-1),
				sent + OWNER_CONFIRMATION + ", " + OLD_ACTIVATION,
				sent + "status = 'OWNER_CONFIRMED', " + OWNER_CONFIRMATION)) {
			long before = jdbc.queryForObject(statement, Long.class);
			String agreementId = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(), "ACTIVE",
					"EFFECTIVE");
			created.add(agreementId);
			setVersion(versionIdOf(agreementId), assignments);
			added.add(jdbc.queryForObject(statement, Long.class) - before);
		}

		assertEquals(List.of(0L, 0L, 0L, 1L), added);
	}

	/** The two statements that the README gives under the heading, up to the next entry (whitespace as one space). */
	private static List<String> rollbackStatements() throws IOException {
		Path fromModule = Path.of("..", "scripts", "ops", "README.md");
		Path path = Files.exists(fromModule) ? fromModule : Path.of("scripts", "ops", "README.md");
		String readme = Files.readString(path, StandardCharsets.UTF_8).replaceAll("\\s+", " ");
		int start = readme.indexOf("- **Agreements before a rollback below E05-S11**");
		assertTrue(start >= 0, "scripts/ops/README.md lacks the check before a rollback below E05-S11");
		int next = readme.indexOf(" - **", start);
		List<String> statements = Pattern.compile("psql \"\\$DATABASE_URL\" -v ON_ERROR_STOP=1 -c \"(SELECT [^\"]+)\"")
				.matcher(readme.substring(start, next < 0 ? readme.length() : next)).results()
				.map(match -> match.group(1)).toList();
		assertEquals(2, statements.size(), statements.toString());
		return statements;
	}

	/** S11-D3, 5.3: the adapter writes each record and the paper activation, and reads them back equal. */
	@Test
	void update_paperRecords_readBackEqual() {
		Instant sent = now().minus(2, ChronoUnit.HOURS);
		Instant recorded = now().minus(1, ChronoUnit.HOURS);
		Instant called = now().minus(30, ChronoUnit.MINUTES);
		Instant decided = now();
		BrokerageAgreement toSign = sentAgreement(sent);
		BrokerageAgreement toActivate = sentAgreement(sent);
		BrokerageAgreement notSignedWith = sentAgreement(sent);
		BrokerageAgreement notSignedWithout = sentAgreement(sent);
		PaperRecord signed = PaperRecord.signed("01JRECORDERA00000000000000", recorded, RecordingStatement.VERSION,
				PAPER);
		PaperRecord reasoned = PaperRecord.notSigned("01JRECORDERB00000000000000", recorded, "  Owner wants more.  ");
		PaperRecord unreasoned = PaperRecord.notSigned("01JRECORDERB00000000000000", recorded, null);
		ActivationDecision onPaper = ActivationDecision.activatedOnPaper("01JMANAGERA000000000000000", decided,
				PaperActivationStatement.VERSION, called);

		tx(() -> {
			agreements.update(agreements.findById(toSign.getId()).orElseThrow().recordSignedPaper(1, signed, recorded));
			agreements.update(agreements.findById(toActivate.getId()).orElseThrow()
					.recordSignedPaper(1, signed, recorded));
			agreements.update(agreements.findById(notSignedWith.getId()).orElseThrow()
					.recordNotSigned(1, reasoned, recorded));
			agreements.update(agreements.findById(notSignedWithout.getId()).orElseThrow()
					.recordNotSigned(1, unreasoned, recorded));
			return null;
		});
		tx(() -> {
			agreements.update(agreements.findById(toActivate.getId()).orElseThrow().activate(1, onPaper, decided));
			return null;
		});

		AgreementVersion signedRead = version(toSign);
		assertEquals(VersionStatus.OWNER_CONFIRMED, signedRead.getStatus());
		assertEquals(signed, signedRead.getPaperRecordOrNull());
		assertNull(signedRead.getOwnerAnswerOrNull());
		assertEquals(recorded.plus(14, ChronoUnit.DAYS), signedRead.activateByOrNull());
		BrokerageAgreement activated = tx(() -> agreements.findById(toActivate.getId())).orElseThrow();
		assertEquals(AgreementStatus.ACTIVE, activated.getStatus());
		assertEquals(VersionStatus.ACTIVATED, activated.getVersions().get(0).getStatus());
		assertEquals(signed, activated.getVersions().get(0).getPaperRecordOrNull());
		assertEquals(onPaper, activated.getVersions().get(0).getActivationOrNull());
		assertEquals(called, activated.getVersions().get(0).getActivationOrNull().ownerCalledAtOrNull());
		AgreementVersion reasonedRead = version(notSignedWith);
		assertEquals(VersionStatus.OWNER_REJECTED, reasonedRead.getStatus());
		assertEquals(reasoned, reasonedRead.getPaperRecordOrNull());
		assertEquals("Owner wants more.", reasonedRead.getPaperRecordOrNull().notSignedReasonOrNull());
		assertEquals(unreasoned, version(notSignedWithout).getPaperRecordOrNull());

		Map<String, Object> row = jdbc.queryForMap("SELECT paper_outcome, paper_recorded_by, paper_recorded_at,"
				+ " paper_statement_version, paper_document_type, paper_document_number, paper_signed_on,"
				+ " paper_owner_signatory_name, paper_sunvibe_signatory_name, paper_sunvibe_signatory_title,"
				+ " paper_not_signed_reason, owner_answer, owner_called_at, signed_document_number"
				+ " FROM brokerage_agreement_versions WHERE agreement_id = ?", toActivate.getId());
		assertEquals("SIGNED", row.get("paper_outcome"));
		assertEquals("01JRECORDERA00000000000000", row.get("paper_recorded_by"));
		assertEquals(recorded, ((Timestamp) row.get("paper_recorded_at")).toInstant());
		assertEquals("brokerage-paper-record-2026-12", row.get("paper_statement_version"));
		assertEquals("ANNEX", row.get("paper_document_type"));
		assertEquals("HDMG-2026/014", row.get("paper_document_number"));
		assertEquals(Date.valueOf("2026-12-09"), row.get("paper_signed_on"));
		assertEquals("Nguyen Van A", row.get("paper_owner_signatory_name"));
		assertEquals("Tran Thi B", row.get("paper_sunvibe_signatory_name"));
		assertEquals("Director", row.get("paper_sunvibe_signatory_title"));
		assertNull(row.get("paper_not_signed_reason"));
		assertNull(row.get("owner_answer"));
		assertEquals(called, ((Timestamp) row.get("owner_called_at")).toInstant());
		assertNull(row.get("signed_document_number"));
	}

	/**
	 * S11-D8: the lapse job's third selection, only OWNER_CONFIRMED versions with a SIGNED record at or before the
	 * cutoff, the oldest record first, then by id, at most {@code limit}. Written and read in a transaction that rolls
	 * back, with a cutoff years back, so the lapse job of this context never sees the rows.
	 */
	@Test
	void duePaperActivationLapseAgreementIds_cutoff_recordedOrderAndLimit() {
		Instant cutoff = now().minus(3650, ChronoUnit.DAYS);

		List<List<String>> answers = rolledBack(() -> {
			String first = recordedFixture(cutoff.minus(3, ChronoUnit.HOURS));
			String tiedA = recordedFixture(cutoff.minus(1, ChronoUnit.HOURS));
			String tiedB = recordedFixture(cutoff.minus(1, ChronoUnit.HOURS));
			String atTheCutoff = recordedFixture(cutoff);
			recordedFixture(cutoff.plusSeconds(1));
			String lapsed = recordedFixture(cutoff.minus(5, ChronoUnit.HOURS));
			jdbc.update("UPDATE brokerage_agreement_versions SET status = 'LAPSED' WHERE agreement_id = ?", lapsed);
			String notSigned = recordedFixture(cutoff.minus(5, ChronoUnit.HOURS));
			jdbc.update("UPDATE brokerage_agreement_versions SET " + NO_PAPER + " WHERE agreement_id = ?", notSigned);
			jdbc.update("UPDATE brokerage_agreement_versions SET status = 'OWNER_REJECTED', paper_outcome = 'NOT_SIGNED', "
					+ RECORDER + ", paper_recorded_at = ? WHERE agreement_id = ?",
					Timestamp.from(cutoff.minus(5, ChronoUnit.HOURS)), notSigned);
			String ownerConfirmed = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(),
					"AWAITING_CONFIRMATION", "OWNER_CONFIRMED");
			created.add(ownerConfirmed);
			jdbc.update("UPDATE brokerage_agreement_versions SET sent_at = ?, owner_answer = 'CONFIRMED',"
					+ " owner_answered_by = '01JOWNER000000000000000000', owner_answered_at = ?,"
					+ " owner_statement_version = 'brokerage-agreement-2026-11' WHERE agreement_id = ?",
					Timestamp.from(cutoff.minus(6, ChronoUnit.HOURS)), Timestamp.from(cutoff.minus(5, ChronoUnit.HOURS)),
					ownerConfirmed);
			created.add(AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(), "AWAITING_CONFIRMATION",
					"OWNER_CONFIRMED"));
			List<String> tied = List.of(tiedA, tiedB).stream().sorted().toList();
			return List.of(List.of(first, tied.get(0), tied.get(1), atTheCutoff),
					agreements.duePaperActivationLapseAgreementIds(cutoff, 10),
					agreements.duePaperActivationLapseAgreementIds(cutoff, 2));
		});

		assertEquals(answers.get(0), answers.get(1));
		assertEquals(answers.get(0).subList(0, 2), answers.get(2));
	}

	/** A SIGNED record with every document column but the one at {@code leftOut} (-1: none left out), recorded now. */
	private static String signed(int leftOut) {
		List<String> columns = new ArrayList<>(List.of("paper_outcome = 'SIGNED'", RECORDER,
				"paper_recorded_at = now()", "paper_statement_version = 'brokerage-paper-record-2026-12'"));
		for (int index = 0; index < PAPER_DOCUMENT.size(); index++) {
			if (index != leftOut) {
				columns.add(PAPER_DOCUMENT.get(index));
			}
		}
		return String.join(", ", columns);
	}

	/** A fixture agreement awaiting confirmation, its version 1 sent and its signed paper recorded at {@code at}. */
	private String recordedFixture(Instant at) {
		String agreementId = AgreementFixture.insert(jdbc, ids, ids.generateId(), ids.generateId(),
				"AWAITING_CONFIRMATION", "OWNER_CONFIRMED");
		created.add(agreementId);
		jdbc.update("UPDATE brokerage_agreement_versions SET sent_at = ?, paper_outcome = 'SIGNED', " + RECORDER
				+ ", paper_recorded_at = ?, paper_statement_version = 'brokerage-paper-record-2026-12', "
				+ String.join(", ", PAPER_DOCUMENT) + " WHERE agreement_id = ?",
				Timestamp.from(at.minus(1, ChronoUnit.HOURS)), Timestamp.from(at), agreementId);
		return agreementId;
	}

	/** An agreement created, its draft completed and sent at {@code sent}, through the aggregate. */
	private BrokerageAgreement sentAgreement(Instant sent) {
		BrokerageAgreement agreement = BrokerageAgreement.create(ids.generateId(), ids.generateId(), "P101",
				ids.generateId(), TransactionType.LONG_TERM_RENT, OwnerRef.user(ids.generateId()), ids.generateId(),
				ids.generateId(), ids.generateId(), PERIOD, ids.generateId(), sent.minus(1, ChronoUnit.HOURS));
		created.add(agreement.getId());
		VersionTerms terms = new VersionTerms(8_000_000L, new TermsDeposit(DepositBasis.MONTHS, 2, null), 12, 1,
				List.of());
		tx(() -> {
			agreements.create(agreement);
			return null;
		});
		tx(() -> {
			BrokerageAgreement read = agreements.findById(agreement.getId()).orElseThrow();
			agreements.update(read.editDraft(PERIOD, new PhotoConsent(true, false), terms, FEE,
					sent.minus(30, ChronoUnit.MINUTES)));
			return null;
		});
		tx(() -> {
			agreements.update(agreements.findById(agreement.getId()).orElseThrow().sendDraft(sent));
			return null;
		});
		return agreement;
	}

	private AgreementVersion version(BrokerageAgreement agreement) {
		return tx(() -> agreements.findById(agreement.getId())).orElseThrow().getVersions().get(0);
	}

	private String versionIdOf(String agreementId) {
		return jdbc.queryForObject("SELECT id FROM brokerage_agreement_versions WHERE agreement_id = ? AND version_no = 1",
				String.class, agreementId);
	}

	private void setVersion(String versionId, String assignments) {
		jdbc.update("UPDATE brokerage_agreement_versions SET " + assignments + " WHERE id = ?", versionId);
	}

	/** Refused by that CHECK: its name in the message and SQLSTATE 23514 (check_violation). */
	private static void assertRefused(String constraint, Runnable update) {
		DataIntegrityViolationException refused = assertThrows(DataIntegrityViolationException.class, update::run,
				constraint);
		assertTrue(refused.getMessage().contains(constraint), refused.getMessage());
		assertEquals(CHECK_VIOLATION, sqlState(refused), refused.getMessage());
	}

	private static String sqlState(Throwable error) {
		for (Throwable cause = error; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql) {
				return sql.getSQLState();
			}
		}
		return null;
	}

	/** Runs the work in a transaction that rolls back, so nothing it writes is ever seen by another transaction. */
	private <T> T rolledBack(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> {
			status.setRollbackOnly();
			return work.get();
		});
	}

	private <T> T tx(Supplier<T> work) {
		return new TransactionTemplate(transactionManager).execute(status -> work.get());
	}

	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
