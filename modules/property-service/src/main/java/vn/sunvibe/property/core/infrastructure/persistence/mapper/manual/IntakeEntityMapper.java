package vn.sunvibe.property.core.infrastructure.persistence.mapper.manual;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.IntakeSuspension;
import vn.sunvibe.property.core.domain.model.intake.IntakeTarget;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerRequest;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerWithdrawal;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.intake.TargetMode;
import vn.sunvibe.property.core.domain.model.intake.UnitMapping;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.ownership.OwnerType;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.CaseOwnerAnswerEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.DuplicateCaseEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.IntakeSuspensionEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.IntakeUnitMappingEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.InventoryIntakeEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OwnerProofEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OwnerRequestEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OldConfirmationAnswerEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OwnerWithdrawalEntity;
import vn.sunvibe.property.core.infrastructure.persistence.json.IntakeJsonCodec;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** Maps the intake rows both ways, every column of each. Rebuilds domain objects with their load factories. */
@Component
@RequiredArgsConstructor
public class IntakeEntityMapper {

    private static final String SEPARATOR = ",";

    private final IntakeJsonCodec json;

    public InventoryIntake toDomain(InventoryIntakeEntity entity) {
        IntakeTarget target = entity.getTargetMode() == null ? null : new IntakeTarget(entity.getTargetMode(),
                entity.getTargetPropertyId(), entity.getCanonicalSpaceId(), json.mappings(entity.getTargetMappings()));
        return InventoryIntake.load(entity.getId(), entity.getIntakeNo(), entity.getLeadId(), entity.getIntentCycle(),
                new IntakeSourceRef(entity.getSourceChecklistId(), entity.getSourceSha256(), entity.getRentalScope(),
                        entity.getAssetType(), entity.getWardCode(), entity.getAddressNorm(), entity.getLatitude(),
                        entity.getLongitude()),
                entity.getStatus(), entity.getVersion(), json.selection(entity.getSelection()), target,
                json.availability(entity.getAvailability()), json.versions(entity.getUsedVersions()),
                entity.getResultPropertyId(), entity.getProofId(), entity.getPreviewHash(), entity.getCompletedByUserId(),
                entity.getCompletedAt(), entity.getCreatedAt(), entity.getUpdatedAt());
    }

    public InventoryIntakeEntity toEntity(InventoryIntake domain) {
        IntakeSourceRef source = domain.getSource();
        IntakeTarget target = domain.getTarget();
        boolean link = target != null && target.mode() == TargetMode.LINK;
        return InventoryIntakeEntity.builder()
                .id(domain.getId())
                .intakeNo(domain.getIntakeNo())
                .leadId(domain.getLeadId())
                .intentCycle(domain.getIntentCycle())
                .status(domain.getStatus())
                .version(domain.getVersion())
                .sourceChecklistId(source.checklistId())
                .sourceSha256(source.sha256())
                .rentalScope(source.rentalScope())
                .assetType(source.assetType())
                .wardCode(source.wardCode())
                .addressNorm(source.addressNorm())
                .latitude(source.latitude())
                .longitude(source.longitude())
                .selection(json.selection(domain.getSelection()))
                .canonicalSpaceId(target == null ? null : target.canonicalSpaceIdOrNull())
                .targetMode(target == null ? null : target.mode())
                .targetPropertyId(target == null ? null : target.propertyIdOrNull())
                .targetMappings(link ? json.mappings(target.mappings()) : null)
                .availability(json.availability(domain.getAvailability()))
                .usedVersions(json.versions(domain.getUsedVersions()))
                .resultPropertyId(domain.getResultPropertyId())
                .proofId(domain.getProofId())
                .previewHash(domain.getPreviewHash())
                .completedByUserId(domain.getCompletedByUserId())
                .completedAt(domain.getCompletedAt())
                .createdAt(domain.getCreatedAt())
                .updatedAt(domain.getUpdatedAt())
                .build();
    }

    public OwnerRequest toDomain(OwnerRequestEntity entity) {
        return OwnerRequest.load(entity.getId(), entity.getIntakeId(), entity.getTargetUserId(), entity.getCodeHash(),
                entity.getFailedAttempts(), entity.getDisplaySnapshot(), entity.getExpiresAt(), entity.getConsumedAt(),
                entity.getVoidedAt(), entity.getDeclinedAt(), entity.getCreatedByUserId(), entity.getCreatedAt());
    }

    public OwnerRequestEntity toEntity(OwnerRequest domain) {
        return OwnerRequestEntity.builder()
                .id(domain.getId())
                .intakeId(domain.getIntakeId())
                .targetUserId(domain.getTargetUserId())
                .codeHash(domain.getCodeHash())
                .failedAttempts(domain.getFailedAttempts())
                .displaySnapshot(domain.getDisplaySnapshot())
                .expiresAt(domain.getExpiresAt())
                .consumedAt(domain.getConsumedAt())
                .voidedAt(domain.getVoidedAt())
                .declinedAt(domain.getDeclinedAt())
                .createdByUserId(domain.getCreatedByUserId())
                .createdAt(domain.getCreatedAt())
                .build();
    }

    public OwnerProof toDomain(OwnerProofEntity entity) {
        ProofBinding binding = new ProofBinding(entity.getLeadId(), entity.getIntentCycle(), entity.getChecklistId(),
                entity.getScopeHash());
        if (entity.getPartyId() != null) {
            return OwnerProof.loadPaper(entity.getId(), entity.getIntakeId(), binding, entity.getStatementVersion(),
                    entity.getConfirmedAt(), entity.getWithdrawnAt(), entity.getVoidedAt(), entity.getOwnerCheck(),
                    entity.getOwnerCheckByUserId(), entity.getOwnerCheckBasis(), entity.getOwnerCheckAt(), evidence(entity));
        }
        return OwnerProof.load(entity.getId(), entity.getIntakeId(), entity.getRequestId(), binding, entity.getUserId(),
                entity.getStatementVersion(), entity.getConfirmedAt(), entity.getWithdrawnAt(), entity.getVoidedAt(),
                entity.getOwnerCheck(), entity.getSignInLosses(), entity.getPhraseHash(), entity.getPhraseExpiresAt(),
                entity.getPhraseFailedAttempts(), entity.getOwnerCheckByUserId(), entity.getOwnerCheckBasis(),
                entity.getOwnerCheckAt());
    }

    private static PaperEvidence evidence(OwnerProofEntity entity) {
        return new PaperEvidence(entity.getPartyId(), entity.getPartyStops(), entity.getDocumentType(),
                entity.getDocumentDate(), entity.getFileReference(), entity.getNameOnDocument(), entity.getTypedPhone(),
                entity.getRecordedByUserId(), entity.getRecordedAt(), entity.getCheckMethod(),
                numbers(entity.getNumbersUsed()), entity.getLeadSentBy(), entity.getRefusalReason(),
                entity.getCorrectedAt(), entity.getCancelledAt(), entity.getCancelledByUserId(), entity.getCancelBasis(),
                entity.getTypedClearedAt());
    }

    public OwnerProofEntity toEntity(OwnerProof domain) {
        ProofBinding binding = domain.getBinding();
        OwnerProofEntity.OwnerProofEntityBuilder builder = OwnerProofEntity.builder()
                .id(domain.getId())
                .intakeId(domain.getIntakeId())
                .requestId(domain.getRequestId())
                .leadId(binding.leadId())
                .intentCycle(binding.intentCycle())
                .checklistId(binding.checklistId())
                .userId(domain.getUserId())
                .scopeHash(binding.scopeHash())
                .statementVersion(domain.getStatementVersion())
                .confirmedAt(domain.getConfirmedAt())
                .withdrawnAt(domain.getWithdrawnAt())
                .voidedAt(domain.getVoidedAt())
                .ownerCheck(domain.getOwnerCheck())
                .signInLosses(domain.isPaper() ? null : domain.getSignInLosses())
                .phraseHash(domain.getPhraseHash())
                .phraseExpiresAt(domain.getPhraseExpiresAt())
                .phraseFailedAttempts(domain.getPhraseFailedAttempts())
                .ownerCheckByUserId(domain.getOwnerCheckByUserId())
                .ownerCheckBasis(domain.getOwnerCheckBasis())
                .ownerCheckAt(domain.getOwnerCheckAt());
        return domain.isPaper() ? withEvidence(builder, domain.evidenceOrNull()).build() : builder.build();
    }

    private static OwnerProofEntity.OwnerProofEntityBuilder withEvidence(OwnerProofEntity.OwnerProofEntityBuilder builder,
                                                                         PaperEvidence evidence) {
        return builder.partyId(evidence.partyId())
                .partyStops(evidence.partyStops())
                .documentType(evidence.documentType())
                .documentDate(evidence.documentDate())
                .fileReference(evidence.fileReference())
                .nameOnDocument(evidence.nameOnDocumentOrNull())
                .typedPhone(evidence.typedPhoneOrNull())
                .recordedByUserId(evidence.recordedByUserId())
                .recordedAt(evidence.recordedAt())
                .checkMethod(evidence.checkMethodOrNull())
                .numbersUsed(numbers(evidence.numbersUsed()))
                .leadSentBy(evidence.leadSentByOrNull())
                .refusalReason(evidence.refusalReasonOrNull())
                .correctedAt(evidence.correctedAtOrNull())
                .cancelledAt(evidence.cancelledAtOrNull())
                .cancelledByUserId(evidence.cancelledByUserIdOrNull())
                .cancelBasis(evidence.cancelBasisOrNull())
                .typedClearedAt(evidence.typedClearedAtOrNull());
    }

    /** No number is stored as null, never as an empty text; the evidence keeps the order of the enum. */
    private static String numbers(List<CheckNumber> numbers) {
        return numbers.isEmpty() ? null : numbers.stream().map(CheckNumber::name).collect(Collectors.joining(SEPARATOR));
    }

    private static List<CheckNumber> numbers(String stored) {
        return stored == null ? List.of() : Arrays.stream(stored.split(SEPARATOR)).map(CheckNumber::valueOf).toList();
    }

    public DuplicateCase toDomain(DuplicateCaseEntity entity) {
        return DuplicateCase.load(entity.getId(), entity.getIntakeId(), entity.getCandidatePropertyId(),
                entity.getCandidateIntakeId(), entity.getPairKey(), entity.getScopeHash(), entity.getCandidateScopeHash(),
                entity.getSignal(), entity.getStatus(), entity.getOutcome(), entity.getProceedingIntakeId(),
                entity.getBasis(), entity.getDecidedByUserId(), entity.getDecidedAt(), entity.getVersion(),
                entity.getCreatedAt());
    }

    public DuplicateCaseEntity toEntity(DuplicateCase domain) {
        return DuplicateCaseEntity.builder()
                .id(domain.getId())
                .intakeId(domain.getIntakeId())
                .candidatePropertyId(domain.getCandidatePropertyId())
                .candidateIntakeId(domain.getCandidateIntakeId())
                .pairKey(domain.getPairKey())
                .scopeHash(domain.getScopeHash())
                .candidateScopeHash(domain.getCandidateScopeHash())
                .signal(domain.getSignal())
                .status(domain.getStatus())
                .outcome(domain.getOutcome())
                .proceedingIntakeId(domain.getProceedingIntakeId())
                .basis(domain.getBasis())
                .decidedByUserId(domain.getDecidedByUserId())
                .decidedAt(domain.getDecidedAt())
                .version(domain.getVersion())
                .createdAt(domain.getCreatedAt())
                .build();
    }

    public CaseOwnerAnswer toDomain(CaseOwnerAnswerEntity entity) {
        return new CaseOwnerAnswer(entity.getId(), entity.getCaseId(), entity.getWaitingProofId(),
                owner(entity.getWaitingUserId(), entity.getWaitingPartyId()),
                owner(entity.getOtherUserId(), entity.getOtherPartyId()), entity.getAnswer(), entity.getTargetPartyId(),
                entity.getBasis(), entity.getAnsweredByUserId(), entity.getAnsweredAt());
    }

    public CaseOwnerAnswerEntity toEntity(CaseOwnerAnswer domain) {
        return CaseOwnerAnswerEntity.builder()
                .id(domain.id())
                .caseId(domain.caseId())
                .waitingProofId(domain.waitingProofId())
                .waitingUserId(idOf(domain.waitingOwner(), OwnerType.USER))
                .waitingPartyId(idOf(domain.waitingOwner(), OwnerType.PARTY))
                .otherUserId(idOf(domain.otherOwner(), OwnerType.USER))
                .otherPartyId(idOf(domain.otherOwner(), OwnerType.PARTY))
                .answer(domain.answer())
                .targetPartyId(domain.targetPartyIdOrNull())
                .basis(domain.basis())
                .answeredByUserId(domain.answeredByUserId())
                .answeredAt(domain.answeredAt())
                .build();
    }

    public OwnerWithdrawal toDomain(OwnerWithdrawalEntity entity) {
        return new OwnerWithdrawal(entity.getId(), entity.getIntakeId(), entity.getLeadId(),
                new WithdrawalReport(entity.getToldOn(), entity.getChannel(), entity.getInformant()),
                entity.getRecordedByUserId(), entity.getRecordedAt());
    }

    public OwnerWithdrawalEntity toEntity(OwnerWithdrawal domain) {
        return OwnerWithdrawalEntity.builder()
                .id(domain.id())
                .intakeId(domain.intakeId())
                .leadId(domain.leadId())
                .toldOn(domain.report().toldOn())
                .channel(domain.report().channel())
                .informant(domain.report().informant())
                .recordedByUserId(domain.recordedByUserId())
                .recordedAt(domain.recordedAt())
                .build();
    }

    public OldConfirmationAnswer toDomain(OldConfirmationAnswerEntity entity) {
        return new OldConfirmationAnswer(entity.getId(), entity.getLeadId(), entity.getProofId(), entity.getAnswer(),
                entity.getConfirmedBy(), entity.getContactedAt(), entity.getCheckMethod(), numbers(entity.getNumbersUsed()),
                entity.getLeadSentBy(), entity.getQuestionVersion(), entity.getBasis(), entity.getRecordedByUserId(),
                entity.getRecordedAt());
    }

    public OldConfirmationAnswerEntity toEntity(OldConfirmationAnswer domain) {
        return OldConfirmationAnswerEntity.builder()
                .id(domain.id())
                .leadId(domain.leadId())
                .proofId(domain.proofId())
                .answer(domain.answer())
                .confirmedBy(domain.confirmedBy())
                .contactedAt(domain.contactedAtOrNull())
                .checkMethod(domain.methodOrNull())
                .numbersUsed(numbers(domain.numbersUsed()))
                .leadSentBy(domain.leadSentBy())
                .questionVersion(domain.questionVersion())
                .basis(domain.basis())
                .recordedByUserId(domain.recordedByUserId())
                .recordedAt(domain.recordedAt())
                .build();
    }

    /** The table holds exactly one of the two ids. */
    private static OwnerRef owner(String userIdOrNull, String partyIdOrNull) {
        return userIdOrNull == null ? OwnerRef.party(partyIdOrNull) : OwnerRef.user(userIdOrNull);
    }

    private static String idOf(OwnerRef owner, OwnerType type) {
        return owner.type() == type ? owner.id() : null;
    }

    public IntakeSuspension toDomain(IntakeSuspensionEntity entity) {
        return IntakeSuspension.load(entity.getId(), entity.getLeadId(), entity.getIntakeId(), entity.getUnitId(),
                entity.getReason(), entity.getCreatedByUserId(), entity.getCreatedAt(), entity.getReleaseReason(),
                entity.getReleasedByUserId(), entity.getReleasedAt());
    }

    public IntakeSuspensionEntity toEntity(IntakeSuspension domain) {
        return IntakeSuspensionEntity.builder()
                .id(domain.getId())
                .leadId(domain.getLeadId())
                .intakeId(domain.getIntakeIdOrNull())
                .unitId(domain.getUnitIdOrNull())
                .reason(domain.getReason())
                .createdByUserId(domain.getCreatedByUserId())
                .createdAt(domain.getCreatedAt())
                .releaseReason(domain.getReleaseReason())
                .releasedByUserId(domain.getReleasedByUserId())
                .releasedAt(domain.getReleasedAt())
                .build();
    }

    public UnitMapping toDomain(IntakeUnitMappingEntity entity) {
        return new UnitMapping(entity.getIntakeId(), entity.getSpaceId(), entity.getSpaceCode(), entity.getUnitId(),
                entity.getCanonical());
    }

    public IntakeUnitMappingEntity toEntity(UnitMapping domain) {
        return new IntakeUnitMappingEntity(domain.intakeId(), domain.spaceId(), domain.spaceCode(), domain.unitId(),
                domain.canonical());
    }
}
