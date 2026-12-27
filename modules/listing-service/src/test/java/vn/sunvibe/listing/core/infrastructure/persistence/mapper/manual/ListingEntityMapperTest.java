package vn.sunvibe.listing.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.data.projection.SpelAwareProxyProjectionFactory;

import vn.sunvibe.listing.core.domain.model.listing.ChangeReason;
import vn.sunvibe.listing.core.domain.model.listing.ChargeUnit;
import vn.sunvibe.listing.core.domain.model.listing.DepositBasis;
import vn.sunvibe.listing.core.domain.model.listing.FeeBasis;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessChannel;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessOutcome;
import vn.sunvibe.listing.core.domain.model.listing.FreshnessRecord;
import vn.sunvibe.listing.core.domain.model.listing.Furnishing;
import vn.sunvibe.listing.core.domain.model.listing.Listing;
import vn.sunvibe.listing.core.domain.model.listing.ListingAccessLog;
import vn.sunvibe.listing.core.domain.model.listing.ListingCode;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryAction;
import vn.sunvibe.listing.core.domain.model.listing.ListingHistoryEntry;
import vn.sunvibe.listing.core.domain.model.listing.ListingPublication;
import vn.sunvibe.listing.core.domain.model.listing.ListingRevision;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;
import vn.sunvibe.listing.core.domain.model.listing.Pets;
import vn.sunvibe.listing.core.domain.model.listing.RejectionGroup;
import vn.sunvibe.listing.core.domain.model.listing.ReviewNote;
import vn.sunvibe.listing.core.domain.model.listing.ReviewOutcome;
import vn.sunvibe.listing.core.domain.model.listing.RevisionContent;
import vn.sunvibe.listing.core.domain.model.listing.RevisionDecision;
import vn.sunvibe.listing.core.domain.model.listing.RevisionFeatures;
import vn.sunvibe.listing.core.domain.model.listing.RevisionStatus;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;
import vn.sunvibe.listing.core.domain.model.listing.ShareMode;
import vn.sunvibe.listing.core.domain.model.listing.TermsSource;
import vn.sunvibe.listing.core.domain.model.listing.TransactionType;
import vn.sunvibe.listing.core.domain.model.listing.UnitSnapshot;
import vn.sunvibe.listing.core.domain.repository.ListingRow;
import vn.sunvibe.listing.core.domain.repository.ReviewCandidate;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingFreshnessRecordEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPublicationEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingPublicationFeeEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionFeeEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.entity.ListingRevisionReviewEntity;
import vn.sunvibe.listing.core.infrastructure.persistence.repository.ListingRevisionJpaRepository;
import vn.sunvibe.shared.testsupport.StoredColumns;

/**
 * The rows of a listing, column by column (SV-280): each value is one no other column of its type has, so two columns
 * swapped fail here, also when the way out and the way back swap the same two. The yes/no columns have two values only,
 * so they are set one at a time, or in two rows that tell each pair apart.
 */
class ListingEntityMapperTest {

    private static final ListingCode CODE = ListingCode.of("TD-7K3M-Q9TX");
    private static final BigDecimal RENT = BigDecimal.valueOf(8_000_000L);
    private static final BigDecimal DEPOSIT = BigDecimal.valueOf(15_000_000L);
    private static final LocalDate PENDING_START = LocalDate.of(2027, 1, 5);
    private static final String DIGEST = "d".repeat(64);

    private static final RevisionTerms.Deposit DEPOSIT_IN_MONTHS =
            new RevisionTerms.Deposit(DepositBasis.MONTHS, 2, null);
    private static final RevisionTerms.Deposit DEPOSIT_AS_AMOUNT =
            new RevisionTerms.Deposit(DepositBasis.AMOUNT, null, 15_000_000L);
    private static final List<RevisionTerms.Fee> FEES = List.of(
            new RevisionTerms.Fee("fee-1", FeeBasis.AMOUNT, 3_500L, ChargeUnit.PER_KWH),
            new RevisionTerms.Fee("fee-2", FeeBasis.INCLUDED, null, null));
    private static final UnitSnapshot UNIT =
            new UnitSnapshot("APARTMENT", "48", "province-1", "20194", "ward-1", 5, 4, 32.5);

    /** The yes/no columns of {@link #features}, in its order. */
    private static final List<String> FLAGS = List.of("feature_air_conditioner", "feature_water_heater",
            "feature_fridge", "feature_balcony", "feature_elevator", "feature_motorbike_parking", "feature_car_parking",
            "feature_internet", "feature_no_shared_landlord", "feature_flexible_hours");

    private final ListingEntityMapper mapper = new ListingEntityMapper();

    /** The row version of a listing stays out of the row: this is the way of a new one. */
    @Test
    void newListing_writesEachColumnItsOwnValue() {
        Listing listing = Listing.load("listing-1", CODE, "unit-1", TransactionType.LONG_TERM_RENT, "agreement-1",
                ListingState.PAUSED, "creator-1", at(1), at(2), 11L,
                List.of(ListingRevision.create("revision-1", 1, "creator-2", at(3))));

        assertEquals(expected("id", "listing-1", "code", "TD-7K3M-Q9TX", "unit_id", "unit-1",
                "transaction_type", TransactionType.LONG_TERM_RENT, "agreement_id", "agreement-1",
                "state", ListingState.PAUSED, "created_by", "creator-1", "created_at", at(1), "updated_at", at(2)),
                StoredColumns.of(mapper.toNewEntity(listing)));
    }

    @Test
    void listingRow_readsEachColumnIntoItsOwnField() {
        ListingEntity row = ListingEntity.builder().id("listing-1").code("TD-7K3M-Q9TX").unitId("unit-1")
                .transactionType(TransactionType.LONG_TERM_RENT).agreementId("agreement-1").state(ListingState.PAUSED)
                .createdBy("creator-1").createdAt(at(1)).updatedAt(at(2)).rowVersion(11L).build();

        assertEquals(new ListingRow("listing-1", CODE, "unit-1", TransactionType.LONG_TERM_RENT, "agreement-1",
                ListingState.PAUSED, "creator-1", at(1), 11L), mapper.toRow(row));
    }

    @Test
    void revision_depositInMonths_keepsEachColumn() {
        RevisionTerms terms = new RevisionTerms(TermsSource.PENDING_START, PENDING_START, at(3), 8_000_000L,
                DEPOSIT_IN_MONTHS, 7, 3, FEES);

        assertRevision(revisionColumns("terms_source", TermsSource.PENDING_START,
                "terms_pending_start_date", PENDING_START, "terms_deposit_basis", DepositBasis.MONTHS,
                "terms_deposit_months", 2), revision(content(noFlag()), terms, false));
    }

    @Test
    void revision_depositAsAmount_keepsEachColumn() {
        RevisionTerms terms = new RevisionTerms(TermsSource.IN_EFFECT, null, at(3), 8_000_000L, DEPOSIT_AS_AMOUNT, 7, 3,
                FEES);

        assertRevision(revisionColumns("terms_source", TermsSource.IN_EFFECT,
                "terms_deposit_basis", DepositBasis.AMOUNT, "terms_deposit_amount", DEPOSIT),
                revision(content(noFlag()), terms, false));
    }

    /** Eleven yes/no columns, one of them true at a time. */
    @Test
    void revision_oneFlagTrue_isTheOnlyColumnTrue() {
        for (int flag = 0; flag < FLAGS.size(); flag++) {
            ListingRevision stored = revision(content(onlyFlag(flag)), null, false);
            assertTrueColumns(FLAGS.get(flag), mapper.toRevisionEntity("listing-1", stored));
            assertTrueColumns(FLAGS.get(flag), writtenAgain(stored));
        }
        ListingRevision checked = revision(content(noFlag()), null, true);
        assertTrueColumns("fee_names_checked", mapper.toRevisionEntity("listing-1", checked));
        assertTrueColumns("fee_names_checked", writtenAgain(checked));
    }

    /** The row is written here and not by the mapper, or a swap in both directions would cancel out. */
    @Test
    void revisionHeader_readsEachColumnIntoItsOwnField() {
        ListingRevision header = mapper.toRevision(ListingRevisionEntity.builder().id("revision-1").listingId("listing-1")
                .revisionNo(9).status(RevisionStatus.REPLACED).createdBy("creator-1").createdAt(at(1)).updatedAt(at(2))
                .wentLiveAt(at(5)).replacedAt(at(6)).build());

        assertEquals("revision-1", header.id());
        assertEquals(9, header.revisionNo());
        assertEquals(RevisionStatus.REPLACED, header.status());
        assertEquals("creator-1", header.createdBy());
        assertEquals(at(1), header.createdAt());
        assertEquals(at(2), header.updatedAt());
        assertEquals(at(5), header.wentLiveAtOrNull());
        assertEquals(at(6), header.replacedAtOrNull());
    }

    @Test
    void revisionFees_keepEachColumn() {
        ListingRevision stored = revision(content(noFlag()), new RevisionTerms(TermsSource.IN_EFFECT, null, at(3),
                8_000_000L, DEPOSIT_AS_AMOUNT, 7, 3, FEES), false);
        List<ListingRevisionFeeEntity> rows = mapper.toFeeEntities(stored);
        ListingRevision back = mapper.toFullRevision(mapper.toRevisionEntity("listing-1", stored), rows);

        assertEquals(feeColumns("revision_id", "revision-1"), columnsOf(rows));
        assertEquals(feeColumns("revision_id", "revision-1"), columnsOf(mapper.toFeeEntities(back)));
    }

    /** Each outcome has columns of its own, so the three need a row each. */
    @Test
    void decision_ofEachOutcome_keepsEachColumn() {
        assertDecision(expected("revision_id", "revision-1", "listing_id", "listing-1",
                "outcome", ReviewOutcome.APPROVED, "checklist_version", (short) 2, "decided_by", "decider-1",
                "decided_at", at(1)),
                new RevisionDecision("revision-1", 9, ReviewOutcome.APPROVED, "decider-1", at(1), 2, List.of(), null,
                        null));
        assertDecision(expected("revision_id", "revision-1", "listing_id", "listing-1",
                "outcome", ReviewOutcome.NEEDS_CHANGES, "change_reasons", "TERMS_MISMATCH,OTHER", "note", "note-1",
                "decided_by", "decider-1", "decided_at", at(1)),
                new RevisionDecision("revision-1", 9, ReviewOutcome.NEEDS_CHANGES, "decider-1", at(1), null,
                        List.of(ChangeReason.TERMS_MISMATCH, ChangeReason.OTHER), null, new ReviewNote("note-1")));
        assertDecision(expected("revision_id", "revision-1", "listing_id", "listing-1",
                "outcome", ReviewOutcome.REJECTED, "rejection_group", RejectionGroup.WRONG_UNIT, "note", "note-1",
                "decided_by", "decider-1", "decided_at", at(1)),
                new RevisionDecision("revision-1", 9, ReviewOutcome.REJECTED, "decider-1", at(1), null, List.of(),
                        RejectionGroup.WRONG_UNIT, new ReviewNote("note-1")));
    }

    /** Read only: the queue's query selects these columns by these names. */
    @Test
    void reviewCandidate_readsEachColumnIntoItsOwnField() {
        Map<String, Object> row = Map.ofEntries(Map.entry("id", "revision-1"), Map.entry("listingId", "listing-1"),
                Map.entry("code", "code-1"), Map.entry("agreementId", "agreement-1"), Map.entry("revisionNo", 9),
                Map.entry("submittedAt", at(1)), Map.entry("title", "title-1"), Map.entry("unitAssetType", "APARTMENT"),
                Map.entry("unitProvinceCode", "48"), Map.entry("unitProvinceName", "province-1"),
                Map.entry("unitWardCode", "20194"), Map.entry("unitWardName", "ward-1"), Map.entry("unitBedrooms", 5),
                Map.entry("unitBathrooms", 4), Map.entry("unitAreaSqm", 32.5));

        assertEquals(new ReviewCandidate("listing-1", "code-1", "agreement-1", "revision-1", 9, at(1), "title-1", UNIT),
                mapper.toCandidate(new SpelAwareProxyProjectionFactory()
                        .createProjection(ListingRevisionJpaRepository.ReviewRow.class, row)));
    }

    /** Write only: nothing reads a log back. */
    @Test
    void accessLog_writesEachColumnItsOwnValue() {
        assertEquals(expected("id", 201L, "user_id", "user-1", "listing_id", "listing-1", "revision_no", 9,
                "action", "action-1", "accessed_at", at(1)),
                StoredColumns.of(mapper.toAccessLogEntity(
                        new ListingAccessLog(201L, "user-1", "listing-1", 9, "action-1", at(1)))));
    }

    /** Write only: the history is read by a statement of its own. */
    @Test
    void historyEntry_writesEachColumnItsOwnValue() {
        assertEquals(expected("id", "entry-1", "listing_id", "listing-1", "action", ListingHistoryAction.LISTING_PAUSED,
                "revision_no", 9, "actor_user_id", "actor-1", "occurred_at", at(1)),
                StoredColumns.of(ListingEntityMapper.toHistoryEntity("listing-1", new ListingHistoryEntry("entry-1",
                        ListingHistoryAction.LISTING_PAUSED, 9, "actor-1", at(1)))));
    }

    /** Two rows, because the two answers and their verdict are yes/no columns. */
    @Test
    void freshnessRecord_keepsEachColumn() {
        assertFreshness(true, false);
        assertFreshness(false, true);
    }

    @Test
    void publication_depositInMonths_keepsEachColumn() {
        assertPublication(publicationColumns("deposit_basis", DepositBasis.MONTHS, "deposit_months", 2),
                publication(DEPOSIT_IN_MONTHS, noFlag()));
    }

    @Test
    void publication_depositAsAmount_keepsEachColumn() {
        assertPublication(publicationColumns("deposit_basis", DepositBasis.AMOUNT, "deposit_amount", DEPOSIT),
                publication(DEPOSIT_AS_AMOUNT, noFlag()));
    }

    @Test
    void publication_oneFlagTrue_isTheOnlyColumnTrue() {
        for (int flag = 0; flag < FLAGS.size(); flag++) {
            ListingPublication stored = publication(DEPOSIT_IN_MONTHS, onlyFlag(flag));
            assertTrueColumns(FLAGS.get(flag), mapper.toPublicationEntity(stored, 11L, at(2)));
            assertTrueColumns(FLAGS.get(flag), writtenAgain(stored));
        }
    }

    @Test
    void publicationFees_keepEachColumn() {
        ListingPublication stored = publication(DEPOSIT_IN_MONTHS, noFlag());
        List<ListingPublicationFeeEntity> rows = mapper.toPublicationFeeEntities(stored);
        ListingPublication back = mapper.toPublication(mapper.toPublicationEntity(stored, 11L, at(2)), rows);

        assertEquals(feeColumns("listing_id", "listing-1"), columnsOf(rows));
        assertEquals(feeColumns("listing_id", "listing-1"), columnsOf(mapper.toPublicationFeeEntities(back)));
    }

    // What the row holds after the way out, and that reading it and writing it again changes no column.

    private void assertRevision(Map<String, Object> columns, ListingRevision stored) {
        assertEquals(columns, StoredColumns.of(mapper.toRevisionEntity("listing-1", stored)));
        assertEquals(columns, StoredColumns.of(writtenAgain(stored)));
    }

    private void assertPublication(Map<String, Object> columns, ListingPublication stored) {
        assertEquals(columns, StoredColumns.of(mapper.toPublicationEntity(stored, 11L, at(2))));
        assertEquals(columns, StoredColumns.of(writtenAgain(stored)));
    }

    private void assertDecision(Map<String, Object> columns, RevisionDecision stored) {
        ListingRevisionReviewEntity row = mapper.toReviewEntity("listing-1", stored);

        assertEquals(columns, StoredColumns.of(row));
        assertEquals(columns, StoredColumns.of(mapper.toReviewEntity("listing-1", mapper.toDecision(row, 9))));
    }

    private void assertFreshness(boolean termsStillApply, boolean unitUnchanged) {
        Map<String, Object> columns = expected("id", "record-1", "listing_id", "listing-1", "listing_row_version", 11L,
                "contact_date", LocalDate.of(2026, 11, 2), "recorded_at", at(1), "recorded_by", "recorder-1",
                "channel", FreshnessChannel.MESSAGE, "outcome", FreshnessOutcome.AVAILABLE,
                "terms_still_apply", termsStillApply, "unit_unchanged", unitUnchanged, "valid", false,
                "note", "note-1");
        ListingFreshnessRecordEntity row = mapper.toFreshnessRecordEntity(new FreshnessRecord("record-1", "listing-1",
                11L, LocalDate.of(2026, 11, 2), at(1), "recorder-1", FreshnessChannel.MESSAGE,
                FreshnessOutcome.AVAILABLE, termsStillApply, unitUnchanged, "note-1"));

        assertEquals(columns, StoredColumns.of(row));
        assertEquals(columns, StoredColumns.of(mapper.toFreshnessRecordEntity(mapper.toFreshnessRecord(row))));
    }

    private ListingRevisionEntity writtenAgain(ListingRevision stored) {
        return mapper.toRevisionEntity("listing-1", mapper.toFullRevision(mapper.toRevisionEntity("listing-1", stored),
                mapper.toFeeEntities(stored)));
    }

    private ListingPublicationEntity writtenAgain(ListingPublication stored) {
        ListingPublicationEntity row = mapper.toPublicationEntity(stored, 11L, at(2));
        return mapper.toPublicationEntity(mapper.toPublication(row, mapper.toPublicationFeeEntities(stored)),
                row.getRowVersion(), row.getPublicChangedAt());
    }

    private static void assertTrueColumns(String column, Object row) {
        assertEquals(Set.of(column), StoredColumns.of(row).entrySet().stream()
                .filter(entry -> Boolean.TRUE.equals(entry.getValue())).map(Map.Entry::getKey)
                .collect(Collectors.toSet()));
    }

    private static List<Map<String, Object>> columnsOf(List<?> rows) {
        return rows.stream().map(StoredColumns::of).toList();
    }

    private static List<Map<String, Object>> feeColumns(String parentColumn, String parentId) {
        return List.of(expected(parentColumn, parentId, "fee_no", 1, "name", "fee-1", "basis", FeeBasis.AMOUNT,
                        "amount", BigDecimal.valueOf(3_500L), "charge_unit", ChargeUnit.PER_KWH),
                expected(parentColumn, parentId, "fee_no", 2, "name", "fee-2", "basis", FeeBasis.INCLUDED));
    }

    private static Map<String, Object> revisionColumns(Object... ofTheDeposit) {
        return allOf(featureColumns(), expected(ofTheDeposit), expected("id", "revision-1", "listing_id", "listing-1",
                "revision_no", 9, "status", RevisionStatus.REPLACED, "created_by", "creator-1", "created_at", at(1),
                "updated_at", at(2), "title", "title-1", "description", "description-1", "terms_captured_at", at(3),
                "terms_monthly_rent", RENT, "terms_minimum_term_months", 7, "terms_payment_period_months", 3,
                "unit_asset_type", "APARTMENT", "unit_province_code", "48", "unit_province_name", "province-1",
                "unit_ward_code", "20194", "unit_ward_name", "ward-1", "unit_bedrooms", 5, "unit_bathrooms", 4,
                "unit_area_sqm", 32.5, "submitted_at", at(4), "submitted_by", "submitter-1",
                "copied_from_revision_no", 8, "went_live_at", at(5), "replaced_at", at(6), "fee_names_checked", false));
    }

    private static Map<String, Object> publicationColumns(Object... ofTheDeposit) {
        return allOf(featureColumns(), expected(ofTheDeposit), expected("listing_id", "listing-1", "code", "code-1",
                "transaction_type", TransactionType.LONG_TERM_RENT, "property_type", "type-1", "province_code", "48",
                "ward_code", "20194", "bedrooms", 5, "bathrooms", 4, "area_sqm", 32.5, "monthly_rent", RENT,
                "minimum_term_months", 7, "payment_period_months", 3, "title", "title-1",
                "description", "description-1", "went_live_at", at(1), "public_changed_at", at(2), "unit_id", "unit-1",
                "agreement_id", "agreement-1", "terms_digest", DIGEST, "row_version", 11L));
    }

    /** The columns of {@link #content} and {@link #publication}, each flag false. */
    private static Map<String, Object> featureColumns() {
        Map<String, Object> columns = expected("feature_furnishing", Furnishing.BASIC,
                "feature_washing_machine", ShareMode.PRIVATE, "feature_kitchen", ShareMode.SHARED,
                "feature_pets", Pets.NOT_ALLOWED);
        FLAGS.forEach(flag -> columns.put(flag, false));
        return columns;
    }

    @SafeVarargs
    private static Map<String, Object> allOf(Map<String, Object>... parts) {
        Map<String, Object> columns = new TreeMap<>();
        for (Map<String, Object> part : parts) {
            columns.putAll(part);
        }
        return columns;
    }

    private static ListingRevision revision(RevisionContent content, RevisionTerms termsOrNull,
                                            boolean feeNamesChecked) {
        return ListingRevision.load("revision-1", 9, RevisionStatus.REPLACED, "creator-1", at(1), at(2), content,
                termsOrNull, UNIT, at(4), "submitter-1", 8, at(5), at(6), feeNamesChecked);
    }

    private static RevisionContent content(List<Boolean> flags) {
        return new RevisionContent("title-1", "description-1", features(flags));
    }

    private static ListingPublication publication(RevisionTerms.Deposit deposit, List<Boolean> flags) {
        return new ListingPublication("listing-1", "code-1", "unit-1", "agreement-1", "LONG_TERM_RENT", "type-1", "48",
                "20194", 5, 4, 32.5, new RevisionTerms(TermsSource.IN_EFFECT, null, at(1), 8_000_000L, deposit, 7, 3,
                FEES), "title-1", "description-1", features(flags), at(1), DIGEST);
    }

    private static RevisionFeatures features(List<Boolean> flags) {
        return new RevisionFeatures(Furnishing.BASIC, flags.get(0), flags.get(1), flags.get(2), ShareMode.PRIVATE,
                ShareMode.SHARED, flags.get(3), flags.get(4), flags.get(5), flags.get(6), flags.get(7),
                Pets.NOT_ALLOWED, flags.get(8), flags.get(9));
    }

    private static List<Boolean> noFlag() {
        return Collections.nCopies(FLAGS.size(), false);
    }

    private static List<Boolean> onlyFlag(int index) {
        List<Boolean> flags = new ArrayList<>(noFlag());
        flags.set(index, true);
        return flags;
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
