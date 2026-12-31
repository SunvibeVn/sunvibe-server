package vn.sunvibe.property.core.infrastructure.persistence.mapper.manual;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import vn.sunvibe.property.core.domain.model.intake.AvailabilityChoice;
import vn.sunvibe.property.core.domain.model.intake.AvailabilityItem;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.ConfirmationHolder;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.IntakeSuspension;
import vn.sunvibe.property.core.domain.model.intake.IntakeTarget;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerRequest;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.intake.SelectedSpace;
import vn.sunvibe.property.core.domain.model.intake.SpaceUnitMapping;
import vn.sunvibe.property.core.domain.model.intake.TargetMode;
import vn.sunvibe.property.core.domain.model.intake.UnitMapping;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OldConfirmationAnswerEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OwnerProofEntity;
import vn.sunvibe.property.core.infrastructure.persistence.json.IntakeJsonCodec;
import vn.sunvibe.shared.testsupport.StoredColumns;

/**
 * Stored intake rows keep every value in its own field through the row and back (cleanup spec A-5, SV-169): each
 * parameter of a {@code load} gets a value no other parameter has, so two arguments swapped in the mapper or in
 * {@code load} fail here.
 */
class IntakeEntityMapperTest {

    private final IntakeJsonCodec json = new IntakeJsonCodec();
    private final IntakeEntityMapper mapper = new IntakeEntityMapper(json);

    @Nested
    class InventoryIntakeRow {

        @Test
        void load_everyFieldDistinct_survivesTheMapperRoundTrip() {
            InventoryIntake back = mapper.toDomain(mapper.toEntity(stored()));

            assertEquals("intake-1", back.getId());
            assertEquals(3, back.getIntakeNo());
            assertEquals("lead-1", back.getLeadId());
            assertEquals(4, back.getIntentCycle());
            assertEquals(new IntakeSourceRef("checklist-1", "sha-1", RentalLayout.PARTS, AssetType.VILLA, "20194",
                    "addr-1", 16.05, 108.21), back.getSource());
            assertEquals(IntakeStatus.OWNER_CONFIRMED, back.getStatus());
            assertEquals(5L, back.getVersion());
            assertEquals(List.of(new SelectedSpace("space-1", "A1", "loc-1")), back.getSelection());
            assertEquals(new IntakeTarget(TargetMode.LINK, "property-1", "canonical-1",
                    List.of(new SpaceUnitMapping("space-1", "unit-1"))), back.getTarget());
            assertEquals(List.of(new AvailabilityItem("space-1", AvailabilityChoice.OCCUPIED,
                    LocalDate.of(2026, 11, 2), "note-1", LocalDate.of(2026, 12, 3), "receiver-1")),
                    back.getAvailability());
            assertEquals(Map.of("survey", 6L), back.getUsedVersions());
            assertEquals("property-2", back.getResultPropertyId());
            assertEquals("proof-1", back.getProofId());
            assertEquals("preview-1", back.getPreviewHash());
            assertEquals("completer-1", back.getCompletedByUserId());
            assertEquals(at(1), back.getCompletedAt());
            assertEquals(at(2), back.getCreatedAt());
            assertEquals(at(3), back.getUpdatedAt());
        }

        /** A round trip does not notice two columns that both ways swap (SV-280). */
        @Test
        void toEntity_everyFieldDistinct_writesEachColumnItsOwnValue() {
            assertEquals(expected("id", "intake-1", "intake_no", 3, "lead_id", "lead-1", "intent_cycle", 4,
                    "status", IntakeStatus.OWNER_CONFIRMED, "version", 5L, "source_checklist_id", "checklist-1",
                    "source_sha256", "sha-1", "rental_scope", RentalLayout.PARTS, "asset_type", AssetType.VILLA,
                    "ward_code", "20194", "address_norm", "addr-1", "latitude", 16.05, "longitude", 108.21,
                    "selection", json.selection(List.of(new SelectedSpace("space-1", "A1", "loc-1"))),
                    "canonical_space_id", "canonical-1", "target_mode", TargetMode.LINK,
                    "target_property_id", "property-1",
                    "target_mappings", json.mappings(List.of(new SpaceUnitMapping("space-1", "unit-1"))),
                    "availability", json.availability(List.of(new AvailabilityItem("space-1",
                            AvailabilityChoice.OCCUPIED, LocalDate.of(2026, 11, 2), "note-1", LocalDate.of(2026, 12, 3),
                            "receiver-1"))),
                    "used_versions", json.versions(Map.of("survey", 6L)), "result_property_id", "property-2",
                    "proof_id", "proof-1", "preview_hash", "preview-1", "completed_by_user_id", "completer-1",
                    "completed_at", at(1), "created_at", at(2), "updated_at", at(3)),
                    StoredColumns.of(mapper.toEntity(stored())));
        }

        private InventoryIntake stored() {
            IntakeSourceRef source = new IntakeSourceRef("checklist-1", "sha-1", RentalLayout.PARTS, AssetType.VILLA,
                    "20194", "addr-1", 16.05, 108.21);
            List<SelectedSpace> selection = List.of(new SelectedSpace("space-1", "A1", "loc-1"));
            IntakeTarget target = new IntakeTarget(TargetMode.LINK, "property-1", "canonical-1",
                    List.of(new SpaceUnitMapping("space-1", "unit-1")));
            List<AvailabilityItem> availability = List.of(new AvailabilityItem("space-1", AvailabilityChoice.OCCUPIED,
                    LocalDate.of(2026, 11, 2), "note-1", LocalDate.of(2026, 12, 3), "receiver-1"));
            return InventoryIntake.load("intake-1", 3, "lead-1", 4, source,
                    IntakeStatus.OWNER_CONFIRMED, 5L, selection, target, availability, Map.of("survey", 6L),
                    "property-2", "proof-1", "preview-1", "completer-1", at(1), at(2), at(3));
        }
    }

    @Nested
    class OwnerProofRow {

        @Test
        void load_everyFieldDistinct_survivesTheMapperRoundTrip() {
            OwnerProof back = mapper.toDomain(mapper.toEntity(stored()));

            assertEquals("proof-1", back.getId());
            assertEquals("intake-1", back.getIntakeId());
            assertEquals("request-1", back.getRequestId());
            assertEquals(new ProofBinding("lead-1", 4, "checklist-1", "scope-1"), back.getBinding());
            assertEquals("user-1", back.getUserId());
            assertEquals("statement-1", back.getStatementVersion());
            assertEquals(at(1), back.getConfirmedAt());
            assertEquals(at(2), back.getWithdrawnAt());
            assertEquals(at(3), back.getVoidedAt());
            assertEquals(OwnerCheckState.DONE, back.getOwnerCheck());
            assertEquals(2, back.getSignInLosses());
            assertEquals("phrase-1", back.getPhraseHash());
            assertEquals(at(4), back.getPhraseExpiresAt());
            assertEquals(3, back.getPhraseFailedAttempts());
            assertEquals("checker-1", back.getOwnerCheckByUserId());
            assertEquals("basis-1", back.getOwnerCheckBasis());
            assertEquals(at(5), back.getOwnerCheckAt());
        }

        /** A round trip does not notice two columns that both ways swap (SV-280). */
        @Test
        void toEntity_everyFieldDistinct_writesEachColumnItsOwnValue() {
            assertEquals(expected("id", "proof-1", "intake_id", "intake-1", "request_id", "request-1",
                    "lead_id", "lead-1", "intent_cycle", 4, "checklist_id", "checklist-1", "user_id", "user-1",
                    "scope_hash", "scope-1", "statement_version", "statement-1", "confirmed_at", at(1),
                    "withdrawn_at", at(2), "voided_at", at(3), "owner_check", OwnerCheckState.DONE,
                    "sign_in_losses", 2, "phrase_hash", "phrase-1", "phrase_expires_at", at(4),
                    "phrase_failed_attempts", 3, "owner_check_by_user_id", "checker-1", "owner_check_basis", "basis-1",
                    "owner_check_at", at(5)),
                    StoredColumns.of(mapper.toEntity(stored())));
        }

        private OwnerProof stored() {
            return OwnerProof.load("proof-1", "intake-1", "request-1",
                    new ProofBinding("lead-1", 4, "checklist-1", "scope-1"), "user-1", "statement-1", at(1), at(2),
                    at(3), OwnerCheckState.DONE, 2, "phrase-1", at(4), 3, "checker-1", "basis-1", at(5));
        }
    }

    /** Evidence on paper (property-create paper-owner spec 8.4): every column of the second kind keeps its value. */
    @Nested
    class PaperProofRow {

        @Test
        void builder_toString_showsNoValue() {
            assertEquals("OwnerProofEntityBuilder[hidden]", OwnerProofEntity.builder().nameOnDocument("Record Holder")
                    .typedPhone("+84990000001").fileReference("HS-2026-00001").toString());
        }

        @Test
        void paperProof_everyFieldDistinct_survivesTheRoundTrip() {
            OwnerProofEntity entity = mapper.toEntity(stored());
            OwnerProof back = mapper.toDomain(entity);

            assertEquals("LEAD_PHONE,LANDLORD_PHONE", entity.getNumbersUsed(), "the order of the numbers, not of the caller");
            assertNull(entity.getUserId());
            assertNull(entity.getRequestId());
            assertNull(entity.getSignInLosses());
            assertEquals(0, entity.getPhraseFailedAttempts());
            assertTrue(back.isPaper());
            assertEquals("proof-1", back.getId());
            assertEquals("intake-1", back.getIntakeId());
            assertEquals(new ProofBinding("lead-1", 4, "checklist-1", "scope-1"), back.getBinding());
            assertEquals("statement-1", back.getStatementVersion());
            assertEquals(at(1), back.getConfirmedAt());
            assertEquals(at(2), back.getWithdrawnAt());
            assertEquals(at(3), back.getVoidedAt());
            assertEquals(OwnerCheckState.DONE, back.getOwnerCheck());
            assertEquals("checker-1", back.getOwnerCheckByUserId());
            assertEquals("basis-1", back.getOwnerCheckBasis());
            assertEquals(at(5), back.getOwnerCheckAt());
            assertEquals(new PaperEvidence("party-1", 7, PaperDocumentType.SALE_CONTRACT, LocalDate.of(2021, 3, 4),
                    "HS-2026-00017", "name-1", "phone-1", "recorder-1", at(6), CheckMethod.CALL,
                    List.of(CheckNumber.LEAD_PHONE, CheckNumber.LANDLORD_PHONE), "OTHER_NOT_STAFF",
                    PaperRefusalReason.OTHER_PERSON, at(7), at(8), "canceller-1", "cancel-1", at(9)),
                    back.evidenceOrNull());
        }

        /** A round trip does not notice two columns that both ways swap (SV-280). */
        @Test
        void toEntity_everyFieldDistinct_writesEachColumnItsOwnValue() {
            assertEquals(expected("id", "proof-1", "intake_id", "intake-1", "lead_id", "lead-1", "intent_cycle", 4,
                    "checklist_id", "checklist-1", "scope_hash", "scope-1", "statement_version", "statement-1",
                    "confirmed_at", at(1), "withdrawn_at", at(2), "voided_at", at(3),
                    "owner_check", OwnerCheckState.DONE, "phrase_failed_attempts", 0,
                    "owner_check_by_user_id", "checker-1", "owner_check_basis", "basis-1", "owner_check_at", at(5),
                    "party_id", "party-1", "party_stops", 7, "document_type", PaperDocumentType.SALE_CONTRACT,
                    "document_date", LocalDate.of(2021, 3, 4), "file_reference", "HS-2026-00017",
                    "name_on_document", "name-1", "typed_phone", "phone-1", "recorded_by_user_id", "recorder-1",
                    "recorded_at", at(6), "check_method", CheckMethod.CALL,
                    "numbers_used", "LEAD_PHONE,LANDLORD_PHONE", "lead_sent_by", "OTHER_NOT_STAFF",
                    "refusal_reason", PaperRefusalReason.OTHER_PERSON, "corrected_at", at(7), "cancelled_at", at(8),
                    "cancelled_by_user_id", "canceller-1", "cancel_basis", "cancel-1", "typed_cleared_at", at(9)),
                    StoredColumns.of(mapper.toEntity(stored())));
        }

        private OwnerProof stored() {
            return OwnerProof.loadPaper("proof-1", "intake-1",
                    new ProofBinding("lead-1", 4, "checklist-1", "scope-1"), "statement-1", at(1), at(2), at(3),
                    OwnerCheckState.DONE, "checker-1", "basis-1", at(5), new PaperEvidence("party-1", 7,
                            PaperDocumentType.SALE_CONTRACT, LocalDate.of(2021, 3, 4), "HS-2026-00017", "name-1", "phone-1",
                            "recorder-1", at(6), CheckMethod.CALL,
                            List.of(CheckNumber.LANDLORD_PHONE, CheckNumber.LEAD_PHONE), "OTHER_NOT_STAFF",
                            PaperRefusalReason.OTHER_PERSON, at(7), at(8), "canceller-1", "cancel-1", at(9)));
        }
    }

    @Nested
    class DuplicateCaseRow {

        @Test
        void load_everyFieldDistinct_survivesTheMapperRoundTrip() {
            DuplicateCase back = mapper.toDomain(mapper.toEntity(stored()));

            assertEquals("case-1", back.getId());
            assertEquals("intake-1", back.getIntakeId());
            assertEquals("property-1", back.getCandidatePropertyId());
            assertEquals("intake-2", back.getCandidateIntakeId());
            assertEquals("pair-1", back.getPairKey());
            assertEquals("scope-1", back.getScopeHash());
            assertEquals("scope-2", back.getCandidateScopeHash());
            assertEquals(CaseSignal.PIN, back.getSignal());
            assertEquals(CaseStatus.DECIDED, back.getStatus());
            assertEquals(CaseOutcome.SAME_ASSET, back.getOutcome());
            assertEquals("intake-3", back.getProceedingIntakeId());
            assertEquals("basis-1", back.getBasis());
            assertEquals("decider-1", back.getDecidedByUserId());
            assertEquals(at(1), back.getDecidedAt());
            assertEquals(7L, back.getVersion());
            assertEquals(at(2), back.getCreatedAt());
        }

        /** A round trip does not notice two columns that both ways swap (SV-280). */
        @Test
        void toEntity_everyFieldDistinct_writesEachColumnItsOwnValue() {
            assertEquals(expected("id", "case-1", "intake_id", "intake-1", "candidate_property_id", "property-1",
                    "candidate_intake_id", "intake-2", "pair_key", "pair-1", "scope_hash", "scope-1",
                    "candidate_scope_hash", "scope-2", "signal", CaseSignal.PIN, "status", CaseStatus.DECIDED,
                    "outcome", CaseOutcome.SAME_ASSET, "proceeding_intake_id", "intake-3", "basis", "basis-1",
                    "decided_by_user_id", "decider-1", "decided_at", at(1), "version", 7L, "created_at", at(2)),
                    StoredColumns.of(mapper.toEntity(stored())));
        }

        private DuplicateCase stored() {
            return DuplicateCase.load("case-1", "intake-1", "property-1", "intake-2", "pair-1",
                    "scope-1", "scope-2", CaseSignal.PIN, CaseStatus.DECIDED, CaseOutcome.SAME_ASSET, "intake-3",
                    "basis-1", "decider-1", at(1), 7L, at(2));
        }
    }

    /** The rows without a round trip of their own: each is written, read and written again, column by column (SV-280). */
    @Nested
    class SmallRows {

        @Test
        void ownerRequest_everyFieldDistinct_keepsEachColumn() {
            Map<String, Object> columns = expected("id", "request-1", "intake_id", "intake-1",
                    "target_user_id", "target-1", "code_hash", "code-1", "failed_attempts", 2,
                    "display_snapshot", "snapshot-1", "expires_at", at(1), "consumed_at", at(2), "voided_at", at(3),
                    "declined_at", at(4), "created_by_user_id", "creator-1", "created_at", at(5));

            var row = mapper.toEntity(OwnerRequest.load("request-1", "intake-1", "target-1", "code-1", 2, "snapshot-1",
                    at(1), at(2), at(3), at(4), "creator-1", at(5)));

            assertEquals(columns, StoredColumns.of(row));
            assertEquals(columns, StoredColumns.of(mapper.toEntity(mapper.toDomain(row))));
        }

        @Test
        void suspension_everyFieldDistinct_keepsEachColumn() {
            Map<String, Object> columns = expected("id", "suspension-1", "lead_id", "lead-1", "intake_id", "intake-1",
                    "unit_id", "unit-1", "reason", "reason-1", "created_by_user_id", "creator-1", "created_at", at(1),
                    "release_reason", "release-1", "released_by_user_id", "releaser-1", "released_at", at(2));

            var row = mapper.toEntity(IntakeSuspension.load("suspension-1", "lead-1", "intake-1", "unit-1", "reason-1",
                    "creator-1", at(1), "release-1", "releaser-1", at(2)));

            assertEquals(columns, StoredColumns.of(row));
            assertEquals(columns, StoredColumns.of(mapper.toEntity(mapper.toDomain(row))));
        }

        @Test
        void unitMapping_everyFieldDistinct_keepsEachColumn() {
            Map<String, Object> columns = expected("intake_id", "intake-1", "space_id", "space-1",
                    "space_code", "code-1", "unit_id", "unit-1", "canonical", true);

            var row = mapper.toEntity(new UnitMapping("intake-1", "space-1", "code-1", "unit-1", true));

            assertEquals(columns, StoredColumns.of(row));
            assertEquals(columns, StoredColumns.of(mapper.toEntity(mapper.toDomain(row))));
        }

        /** An account or a landlord record on each side, never both, so the columns of the owners need three rows. */
        @Test
        void caseOwnerAnswer_everyFieldDistinct_keepsEachColumn() {
            assertAnswer(OwnerRef.party("party-1"), OwnerRef.party("party-2"), "target-1",
                    expected("waiting_party_id", "party-1", "other_party_id", "party-2", "target_party_id", "target-1"));
            assertAnswer(OwnerRef.user("user-1"), OwnerRef.party("party-2"), null,
                    expected("waiting_user_id", "user-1", "other_party_id", "party-2"));
            assertAnswer(OwnerRef.party("party-1"), OwnerRef.user("user-2"), null,
                    expected("waiting_party_id", "party-1", "other_user_id", "user-2"));
        }

        private void assertAnswer(OwnerRef waiting, OwnerRef other, String targetOrNull, Map<String, Object> ofOwners) {
            Map<String, Object> columns = expected("id", 11L, "case_id", "case-1", "waiting_proof_id", "proof-1",
                    "answer", OwnerAnswer.SAME_PERSON, "basis", "basis-1", "answered_by_user_id", "answerer-1",
                    "answered_at", at(1));
            columns.putAll(ofOwners);

            var row = mapper.toEntity(new CaseOwnerAnswer(11L, "case-1", "proof-1", waiting, other,
                    OwnerAnswer.SAME_PERSON, targetOrNull, "basis-1", "answerer-1", at(1)));

            assertEquals(columns, StoredColumns.of(row));
            assertEquals(columns, StoredColumns.of(mapper.toEntity(mapper.toDomain(row))));
        }

        /** The rows are only ever added, so two columns that both ways swap would stay wrong. */
        @Test
        void oldConfirmationAnswer_everyFieldDistinct_keepsEachColumn() {
            Map<String, Object> columns = expected("id", 12L, "lead_id", "lead-1", "proof_id", "proof-1",
                    "answer", OldConfirmationReply.AGREED, "confirmed_by", ConfirmationHolder.SOMEBODY_ELSE,
                    "contacted_at", at(1), "check_method", CheckMethod.CALL, "numbers_used", "LEAD_PHONE,LANDLORD_PHONE",
                    "lead_sent_by", "OTHER_NOT_STAFF", "question_version", "questions-1", "basis", "basis-1",
                    "recorded_by_user_id", "checker-1", "recorded_at", at(2));

            var row = mapper.toEntity(new OldConfirmationAnswer(12L, "lead-1", "proof-1", OldConfirmationReply.AGREED,
                    ConfirmationHolder.SOMEBODY_ELSE, at(1), CheckMethod.CALL,
                    List.of(CheckNumber.LANDLORD_PHONE, CheckNumber.LEAD_PHONE), "OTHER_NOT_STAFF", "questions-1", "basis-1",
                    "checker-1", at(2)));

            assertEquals(columns, StoredColumns.of(row));
            assertEquals(columns, StoredColumns.of(mapper.toEntity(mapper.toDomain(row))));
        }

        @Test
        void oldConfirmationAnswer_textForms_showNoBasis() {
            assertEquals("OldConfirmationAnswerEntityBuilder[hidden]",
                    OldConfirmationAnswerEntity.builder().basis("Said Landlord One").toString());
            assertEquals("OldConfirmationAnswerEntity[12]",
                    OldConfirmationAnswerEntity.builder().id(12L).basis("Said Landlord One").build().toString());
        }
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
