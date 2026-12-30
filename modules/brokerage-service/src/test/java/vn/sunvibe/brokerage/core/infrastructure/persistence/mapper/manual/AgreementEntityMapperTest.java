package vn.sunvibe.brokerage.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationDecision;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationDecisionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.ActivationRefusalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementPeriod;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementTermination;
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
import vn.sunvibe.brokerage.core.domain.model.agreement.IntroducedBySunvibe;
import vn.sunvibe.brokerage.core.domain.model.agreement.MandatoryFee;
import vn.sunvibe.brokerage.core.domain.model.agreement.OwnerAnswer;
import vn.sunvibe.brokerage.core.domain.model.agreement.OwnerAnswerType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperDocumentType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperOutcomeType;
import vn.sunvibe.brokerage.core.domain.model.agreement.PaperRecord;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsent;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawals;
import vn.sunvibe.brokerage.core.domain.model.agreement.SignedDocument;
import vn.sunvibe.brokerage.core.domain.model.agreement.TerminationType;
import vn.sunvibe.brokerage.core.domain.model.agreement.TermsDeposit;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.VersionTerms;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;
import vn.sunvibe.brokerage.core.domain.model.owner.OwnerRef;
import vn.sunvibe.brokerage.core.infrastructure.persistence.entity.AgreementVersionEntity;
import vn.sunvibe.brokerage.core.infrastructure.persistence.entity.BrokerageAgreementEntity;
import vn.sunvibe.shared.testsupport.StoredColumns;

/**
 * The rows of an agreement, column by column (SV-280): each value is one no other column of its type has, so two
 * columns swapped fail here, also when the way out and the way back swap the same two. Many columns of a version
 * exclude each other, so together the versions below hold every one of them.
 */
class AgreementEntityMapperTest {

    private static final AgreementPeriod PERIOD =
            new AgreementPeriod(LocalDate.of(2026, 11, 2), LocalDate.of(2027, 5, 3));
    private static final VersionTerms NO_FEE_STATED =
            new VersionTerms(8_000_000L, new TermsDeposit(DepositBasis.MONTHS, 2, null), 7, 3, null);
    private static final BrokerageFee FREE_OF_CHARGE = new BrokerageFee(
            FeeFormula.of(FeeFormulaType.FREE, null, null, "free-1"), 15,
            FeeFormula.of(FeeFormulaType.NOT_CHARGED, null, null, null),
            new EarlyLeaseEndRefund(EarlyLeaseEndType.NO_REFUND, null, null), 90);

    private final AgreementEntityMapper mapper = new AgreementEntityMapper();

    /** Each kind of end has fields of its own, so the two reported by a person need a row each. */
    @Test
    void agreement_terminated_keepsEachColumn() {
        assertAgreement(expected("termination_type", TerminationType.OWNER_WITHDREW,
                "termination_reported_on", LocalDate.of(2026, 11, 4), "termination_channel", WithdrawalChannel.EMAIL,
                "termination_note", "note-1"),
                new AgreementTermination(TerminationType.OWNER_WITHDREW, LocalDate.of(2026, 11, 4),
                        WithdrawalChannel.EMAIL, null, "note-1", at(3)));
        assertAgreement(expected("termination_type", TerminationType.UNIT_LET,
                "termination_reported_on", LocalDate.of(2026, 11, 4), "termination_introduced", IntroducedBySunvibe.NO,
                "termination_note", "note-1"),
                new AgreementTermination(TerminationType.UNIT_LET, LocalDate.of(2026, 11, 4), null,
                        IntroducedBySunvibe.NO, "note-1", at(3)));
    }

    /** brokerage-agreement BR-4 (E05-S12 spec S12-D7): the row names the landlord in the column of its kind alone. */
    @Test
    void toEntityAndBack_recordOwner_partyColumnOnly() {
        BrokerageAgreementEntity row = mapper.toEntity(BrokerageAgreement.load("agreement-1", "unit-1", "code-1",
                "property-1", TransactionType.LONG_TERM_RENT, OwnerRef.party("party-1"), "lead-1",
                AgreementStatus.CANCELLED, "creator-1", at(1), at(2), 11L,
                List.of(version(VersionStatus.CANCELLED, PhotoConsent.NONE, NO_FEE_STATED, FREE_OF_CHARGE, null, null,
                        null)), null, null, PhotoConsentWithdrawals.NONE));

        assertEquals(expected("owner_party_id", "party-1"), ownerColumns(row));
        assertEquals(expected("owner_party_id", "party-1"), ownerColumns(writtenAgain(row)));
        assertEquals("party-1", mapper.toDomain(row).getOwner().partyIdOrNull());
    }

    /** A row the CHECK would refuse is a data fault, never a request error, and its text names no id (BR-17). */
    @Test
    void toDomain_bothOrNoOwner_illegalStateNamesNoId() {
        BrokerageAgreementEntity both = ownedRow("owner-1", "party-1");
        BrokerageAgreementEntity none = ownedRow(null, null);

        for (BrokerageAgreementEntity row : List.of(both, none)) {
            IllegalStateException refused = assertThrows(IllegalStateException.class, () -> mapper.toDomain(row));
            assertEquals("A stored agreement does not name exactly one landlord.", refused.getMessage());
            assertNull(refused.getCause());
        }
    }

    @Test
    void version_confirmedOnlineAndActivated_keepsEachColumn() {
        AgreementVersion stored = version(VersionStatus.EFFECTIVE, new PhotoConsent(true, false),
                new VersionTerms(8_000_000L, new TermsDeposit(DepositBasis.AMOUNT, null, 15_000_000L), 7, 3,
                        List.of(new MandatoryFee("fee-1", FeeBasis.AMOUNT, 3_500L, ChargeUnit.PER_KWH),
                                new MandatoryFee("fee-2", FeeBasis.INCLUDED, null, null))),
                new BrokerageFee(FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, tiers(50, 100), null, null), 15,
                        FeeFormula.of(FeeFormulaType.FIXED_AMOUNT, null, 2_000_000L, null),
                        new EarlyLeaseEndRefund(EarlyLeaseEndType.PARTIAL_REFUND, 60, 4), 90),
                OwnerAnswer.confirmed("answerer-1", "statement-1", at(4)),
                ActivationDecision.activated("decider-1", at(5), "statement-2",
                        new SignedDocument("document-1", LocalDate.of(2026, 11, 1), "signatory-1", "title-1")), null);

        assertVersion(expected("status", VersionStatus.EFFECTIVE, "photo_consent", true,
                "exterior_photo_consent", false, "deposit_basis", DepositBasis.AMOUNT,
                "deposit_amount", BigDecimal.valueOf(15_000_000L), "mandatory_fees_stated", true,
                "fee_formula_type", FeeFormulaType.PERCENT_OF_RENT, "renewal_fee_type", FeeFormulaType.FIXED_AMOUNT,
                "renewal_fee_fixed_amount", BigDecimal.valueOf(2_000_000L),
                "early_lease_end_type", EarlyLeaseEndType.PARTIAL_REFUND, "early_lease_end_refund_percent", 60,
                "early_lease_end_within_months", 4, "owner_answer", OwnerAnswerType.CONFIRMED,
                "owner_answered_by", "answerer-1", "owner_answered_at", at(4),
                "owner_statement_version", "statement-1", "activation_decision", ActivationDecisionType.ACTIVATED,
                "activation_decided_by", "decider-1", "activation_decided_at", at(5),
                "activation_statement_version", "statement-2", "signed_document_number", "document-1",
                "signed_document_date", LocalDate.of(2026, 11, 1), "sunvibe_signatory_name", "signatory-1",
                "sunvibe_signatory_title", "title-1"), stored);
        assertFees(List.of(expected("version_id", "version-1", "fee_no", 1, "name", "fee-1", "basis", FeeBasis.AMOUNT,
                        "amount", BigDecimal.valueOf(3_500L), "charge_unit", ChargeUnit.PER_KWH),
                expected("version_id", "version-1", "fee_no", 2, "name", "fee-2", "basis", FeeBasis.INCLUDED)), stored);
        assertTiers(tierColumns(false, 50, 100), stored);
    }

    @Test
    void version_signedOnPaperAndRefused_keepsEachColumn() {
        AgreementVersion stored = version(VersionStatus.ACTIVATION_REFUSED, new PhotoConsent(false, false),
                new VersionTerms(8_000_000L, new TermsDeposit(DepositBasis.MONTHS, 2, null), 7, 3, List.of()),
                new BrokerageFee(FeeFormula.of(FeeFormulaType.FIXED_AMOUNT, null, 4_000_000L, null), 15,
                        FeeFormula.of(FeeFormulaType.PERCENT_OF_RENT, tiers(25, 75), null, null),
                        new EarlyLeaseEndRefund(EarlyLeaseEndType.NO_REFUND, null, null), 90),
                null, ActivationDecision.refused("decider-1", at(5), ActivationRefusalType.RECORD_WRONG, "refusal-1"),
                signedPaper());

        assertVersion(allOf(expected("status", VersionStatus.ACTIVATION_REFUSED, "photo_consent", false,
                "exterior_photo_consent", false, "deposit_basis", DepositBasis.MONTHS, "deposit_months", 2,
                "mandatory_fees_stated", true, "fee_formula_type", FeeFormulaType.FIXED_AMOUNT,
                "fee_fixed_amount", BigDecimal.valueOf(4_000_000L),
                "renewal_fee_type", FeeFormulaType.PERCENT_OF_RENT, "early_lease_end_type", EarlyLeaseEndType.NO_REFUND,
                "activation_decision", ActivationDecisionType.REFUSED, "activation_decided_by", "decider-1",
                "activation_decided_at", at(5), "activation_refusal_type", ActivationRefusalType.RECORD_WRONG,
                "activation_refusal_note", "refusal-1"), signedPaperColumns()), stored);
        assertFees(List.of(), stored);
        assertTiers(tierColumns(true, 25, 75), stored);
    }

    @Test
    void version_signedOnPaperAndActivatedOnACall_keepsEachColumn() {
        assertVersion(allOf(expected("status", VersionStatus.ACTIVATED, "photo_consent", true,
                "exterior_photo_consent", true, "activation_decision", ActivationDecisionType.ACTIVATED,
                "activation_decided_by", "decider-1", "activation_decided_at", at(5),
                "activation_statement_version", "statement-2", "owner_called_at", at(7)), noFeeStatedColumns(),
                signedPaperColumns()),
                version(VersionStatus.ACTIVATED, new PhotoConsent(true, true), NO_FEE_STATED, FREE_OF_CHARGE, null,
                        ActivationDecision.activatedOnPaper("decider-1", at(5), "statement-2", at(7)), signedPaper()));
    }

    @Test
    void version_rejectedOnlineOrOnPaper_keepsEachColumn() {
        assertVersion(allOf(expected("status", VersionStatus.OWNER_REJECTED, "exterior_photo_consent", false,
                "owner_answer", OwnerAnswerType.REJECTED, "owner_answered_by", "answerer-1", "owner_answered_at", at(4),
                "owner_rejection_reason", "reason-1"), noFeeStatedColumns()),
                version(VersionStatus.OWNER_REJECTED, PhotoConsent.NONE, NO_FEE_STATED, FREE_OF_CHARGE,
                        OwnerAnswer.rejected("answerer-1", "reason-1", at(4)), null, null));
        assertVersion(allOf(expected("status", VersionStatus.OWNER_REJECTED, "exterior_photo_consent", false,
                "paper_outcome", PaperOutcomeType.NOT_SIGNED, "paper_recorded_by", "recorder-1",
                "paper_recorded_at", at(6), "paper_not_signed_reason", "reason-2"), noFeeStatedColumns()),
                version(VersionStatus.OWNER_REJECTED, PhotoConsent.NONE, NO_FEE_STATED, FREE_OF_CHARGE, null, null,
                        PaperRecord.notSigned("recorder-1", at(6), "reason-2")));
    }

    // What the row holds after the way out, and that reading it and writing it again changes no column.

    private void assertAgreement(Map<String, Object> ofItsEnd, AgreementTermination termination) {
        Map<String, Object> columns = allOf(ofItsEnd, expected("id", "agreement-1", "unit_id", "unit-1",
                "unit_code", "code-1", "property_id", "property-1", "transaction_type", TransactionType.LONG_TERM_RENT,
                "owner_user_id", "owner-1", "basis_lead_id", "lead-1", "status", AgreementStatus.TERMINATED,
                "created_by_user_id", "creator-1", "created_at", at(1), "updated_at", at(2), "version", 11L,
                "ended_at", at(3), "interior_photos_withdrawn_on", LocalDate.of(2026, 11, 5),
                "exterior_photos_withdrawn_on", LocalDate.of(2026, 11, 6)));
        BrokerageAgreementEntity row = mapper.toEntity(BrokerageAgreement.load("agreement-1", "unit-1", "code-1",
                "property-1", TransactionType.LONG_TERM_RENT, OwnerRef.user("owner-1"), "lead-1",
                AgreementStatus.TERMINATED, "creator-1", at(1), at(2), 11L,
                List.of(version(VersionStatus.EFFECTIVE, PhotoConsent.NONE, NO_FEE_STATED, FREE_OF_CHARGE, null, null,
                        null)),
                at(3), termination,
                new PhotoConsentWithdrawals(LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 6))));

        assertEquals(columns, StoredColumns.of(row));
        assertEquals(columns, StoredColumns.of(writtenAgain(row)));
    }

    private void assertVersion(Map<String, Object> ofItsState, AgreementVersion stored) {
        Map<String, Object> columns = allOf(ofItsState, expected("id", "version-1", "version_no", 1,
                "start_date", LocalDate.of(2026, 11, 2), "end_date", LocalDate.of(2027, 5, 3),
                "basis_lead_id", "lead-1", "basis_intake_id", "intake-1", "created_by_user_id", "creator-2",
                "created_at", at(1), "updated_at", at(2), "monthly_rent_amount", BigDecimal.valueOf(8_000_000L),
                "minimum_term_months", 7, "payment_period_months", 3, "fee_due_days", 15, "protection_days", 90,
                "sent_at", at(3)));
        BrokerageAgreementEntity row = row(stored);

        assertSame(row, onlyVersion(row).getAgreement());
        assertEquals(columns, StoredColumns.of(onlyVersion(row)));
        assertEquals(columns, StoredColumns.of(onlyVersion(writtenAgain(row))));
    }

    private void assertFees(List<Map<String, Object>> columns, AgreementVersion stored) {
        AgreementVersionEntity row = onlyVersion(row(stored));

        row.getFees().forEach(fee -> assertSame(row, fee.getVersion()));
        assertEquals(columns, columnsOf(row.getFees()));
        assertEquals(columns, columnsOf(onlyVersion(writtenAgain(row.getAgreement())).getFees()));
    }

    private void assertTiers(List<Map<String, Object>> columns, AgreementVersion stored) {
        AgreementVersionEntity row = onlyVersion(row(stored));

        row.getFeeTiers().forEach(tier -> assertSame(row, tier.getVersion()));
        assertEquals(columns, columnsOf(row.getFeeTiers()));
        assertEquals(columns, columnsOf(onlyVersion(writtenAgain(row.getAgreement())).getFeeTiers()));
    }

    private BrokerageAgreementEntity row(AgreementVersion version) {
        return mapper.toEntity(BrokerageAgreement.load("agreement-1", "unit-1", "code-1", "property-1",
                TransactionType.LONG_TERM_RENT, "owner-1", "lead-1", AgreementStatus.CANCELLED, "creator-1", at(1),
                at(2), 11L, List.of(version)));
    }

    /** A stored row that holds these two owner columns, everything else of it in order. */
    private BrokerageAgreementEntity ownedRow(String ownerUserIdOrNull, String ownerPartyIdOrNull) {
        return BrokerageAgreementEntity.builder().id("agreement-1").unitId("unit-1").propertyId("property-1")
                .transactionType(TransactionType.LONG_TERM_RENT).ownerUserId(ownerUserIdOrNull)
                .ownerPartyId(ownerPartyIdOrNull).basisLeadId("lead-1").status(AgreementStatus.CANCELLED)
                .createdByUserId("creator-1").createdAt(at(1)).updatedAt(at(2)).version(11L)
                .versions(row(version(VersionStatus.CANCELLED, PhotoConsent.NONE, NO_FEE_STATED, FREE_OF_CHARGE, null,
                        null, null)).getVersions()).build();
    }

    private static Map<String, Object> ownerColumns(BrokerageAgreementEntity row) {
        Map<String, Object> columns = new TreeMap<>(StoredColumns.of(row));
        columns.keySet().removeIf(column -> !column.startsWith("owner_"));
        return columns;
    }

    private BrokerageAgreementEntity writtenAgain(BrokerageAgreementEntity row) {
        return mapper.toEntity(mapper.toDomain(row));
    }

    private static AgreementVersionEntity onlyVersion(BrokerageAgreementEntity row) {
        assertEquals(1, row.getVersions().size());
        return row.getVersions().getFirst();
    }

    private static List<Map<String, Object>> columnsOf(List<?> rows) {
        return rows.stream().map(StoredColumns::of).toList();
    }

    private static AgreementVersion version(VersionStatus status, PhotoConsent consent, VersionTerms terms,
                                            BrokerageFee fee, OwnerAnswer answer, ActivationDecision activation,
                                            PaperRecord paper) {
        return AgreementVersion.load("version-1", 1, status, PERIOD, "lead-1", "intake-1", "creator-2", at(1), at(2),
                consent, terms, fee, at(3), answer, activation, paper);
    }

    /** The columns of {@link #NO_FEE_STATED} and {@link #FREE_OF_CHARGE} that differ between versions. */
    private static Map<String, Object> noFeeStatedColumns() {
        return expected("deposit_basis", DepositBasis.MONTHS, "deposit_months", 2, "mandatory_fees_stated", false,
                "fee_formula_type", FeeFormulaType.FREE, "fee_free_reason", "free-1",
                "renewal_fee_type", FeeFormulaType.NOT_CHARGED, "early_lease_end_type", EarlyLeaseEndType.NO_REFUND);
    }

    private static PaperRecord signedPaper() {
        return PaperRecord.signed("recorder-1", at(6), "statement-3", new PaperDocument(PaperDocumentType.ANNEX,
                "paper-1", LocalDate.of(2026, 10, 30), "owner-signatory-1", "signatory-2", "title-2"));
    }

    private static Map<String, Object> signedPaperColumns() {
        return expected("paper_outcome", PaperOutcomeType.SIGNED, "paper_recorded_by", "recorder-1",
                "paper_recorded_at", at(6), "paper_statement_version", "statement-3",
                "paper_document_type", PaperDocumentType.ANNEX, "paper_document_number", "paper-1",
                "paper_signed_on", LocalDate.of(2026, 10, 30), "paper_owner_signatory_name", "owner-signatory-1",
                "paper_sunvibe_signatory_name", "signatory-2", "paper_sunvibe_signatory_title", "title-2");
    }

    private static List<FeeTier> tiers(int first, int second) {
        return List.of(new FeeTier(1, first), new FeeTier(6, second));
    }

    private static List<Map<String, Object>> tierColumns(boolean renewal, int first, int second) {
        return List.of(expected("version_id", "version-1", "renewal", renewal, "tier_no", 1, "from_months", 1,
                        "percent", first),
                expected("version_id", "version-1", "renewal", renewal, "tier_no", 2, "from_months", 6,
                        "percent", second));
    }

    @SafeVarargs
    private static Map<String, Object> allOf(Map<String, Object>... parts) {
        Map<String, Object> columns = new TreeMap<>();
        for (Map<String, Object> part : parts) {
            columns.putAll(part);
        }
        return columns;
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
