package vn.sunvibe.property.core.infrastructure.persistence.entity.intake;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;

import java.time.Instant;
import java.time.LocalDate;

/**
 * JPA Entity - an owner proof of either kind (property-create intake spec 5.2 file 7, property-create paper-owner spec 8.4).
 * Which columns each kind fills is a CHECK of the table. The phrase hash, the basis and the evidence are never printed.
 */
@Entity
@Table(name = "inventory_owner_proofs")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OwnerProofEntity {

    @Id
    @Column(name = "id", length = 26)
    private String id;

    @Column(name = "intake_id", nullable = false, length = 26)
    private String intakeId;

    /** This one, the user, the sign-in losses and the phrase belong to the proof of an account. */
    @Column(name = "request_id", length = 26)
    private String requestId;

    @Column(name = "lead_id", nullable = false, length = 26)
    private String leadId;

    @Column(name = "intent_cycle", nullable = false)
    private Integer intentCycle;

    @Column(name = "checklist_id", nullable = false, length = 26)
    private String checklistId;

    @Column(name = "user_id", length = 26)
    private String userId;

    @Column(name = "scope_hash", nullable = false, length = 64)
    private String scopeHash;

    @Column(name = "statement_version", length = 40)
    private String statementVersion;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "withdrawn_at")
    private Instant withdrawnAt;

    @Column(name = "voided_at")
    private Instant voidedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "owner_check", nullable = false, length = 10)
    private OwnerCheckState ownerCheck;

    @Column(name = "sign_in_losses")
    private Integer signInLosses;

    @Column(name = "phrase_hash", length = 64)
    private String phraseHash;

    @Column(name = "phrase_expires_at")
    private Instant phraseExpiresAt;

    @Column(name = "phrase_failed_attempts", nullable = false)
    private Integer phraseFailedAttempts;

    @Column(name = "owner_check_by_user_id", length = 26)
    private String ownerCheckByUserId;

    @Column(name = "owner_check_basis", length = 2000)
    private String ownerCheckBasis;

    @Column(name = "owner_check_at")
    private Instant ownerCheckAt;

    /** This one and the columns below belong to evidence on paper (property-create paper-owner spec 8.4). */
    @Column(name = "party_id", length = 26)
    private String partyId;

    @Column(name = "party_stops")
    private Integer partyStops;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_type", length = 30)
    private PaperDocumentType documentType;

    @Column(name = "document_date")
    private LocalDate documentDate;

    @Column(name = "file_reference", length = 20)
    private String fileReference;

    @Column(name = "name_on_document", length = 100)
    private String nameOnDocument;

    @Column(name = "typed_phone", length = 16)
    private String typedPhone;

    @Column(name = "recorded_by_user_id", length = 26)
    private String recordedByUserId;

    @Column(name = "recorded_at")
    private Instant recordedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "check_method", length = 10)
    private CheckMethod checkMethod;

    /** Names of {@code CheckNumber} in its order, joined by a comma. */
    @Column(name = "numbers_used", length = 60)
    private String numbersUsed;

    @Column(name = "lead_sent_by", length = 20)
    private String leadSentBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "refusal_reason", length = 20)
    private PaperRefusalReason refusalReason;

    @Column(name = "corrected_at")
    private Instant correctedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancelled_by_user_id", length = 26)
    private String cancelledByUserId;

    @Column(name = "cancel_basis", length = 2000)
    private String cancelBasis;

    @Column(name = "typed_cleared_at")
    private Instant typedClearedAt;

    @Override
    public String toString() {
        return "OwnerProofEntity[" + id + "]";
    }

    /** Lombok fills in this builder; its own text replaces the generated one, which would show every field. */
    public static class OwnerProofEntityBuilder {

        @Override
        public String toString() {
            return "OwnerProofEntityBuilder[hidden]";
        }
    }
}
