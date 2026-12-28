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
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;

import java.time.Instant;

/**
 * JPA Entity - what a manager said about the two owners of a case; insert-only (property-create paper-owner spec 4.10).
 * Its id is drawn by the application. The basis is never printed.
 */
@Entity
@Table(name = "inventory_case_owner_answers")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CaseOwnerAnswerEntity {

    @Id
    @Column(name = "id")
    private Long id;

    @Column(name = "case_id", nullable = false, length = 26)
    private String caseId;

    @Column(name = "waiting_proof_id", nullable = false, length = 26)
    private String waitingProofId;

    @Column(name = "waiting_user_id", length = 36)
    private String waitingUserId;

    @Column(name = "waiting_party_id", length = 26)
    private String waitingPartyId;

    @Column(name = "other_user_id", length = 36)
    private String otherUserId;

    @Column(name = "other_party_id", length = 26)
    private String otherPartyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "answer", nullable = false, length = 20)
    private OwnerAnswer answer;

    @Column(name = "target_party_id", length = 26)
    private String targetPartyId;

    @Column(name = "basis", nullable = false, length = 2000)
    private String basis;

    @Column(name = "answered_by_user_id", nullable = false, length = 26)
    private String answeredByUserId;

    @Column(name = "answered_at", nullable = false)
    private Instant answeredAt;

    @Override
    public String toString() {
        return "CaseOwnerAnswerEntity[" + id + "]";
    }

    /** Lombok fills in this builder; its own text replaces the generated one. */
    public static class CaseOwnerAnswerEntityBuilder {

        @Override
        public String toString() {
            return "CaseOwnerAnswerEntityBuilder[hidden]";
        }
    }
}
