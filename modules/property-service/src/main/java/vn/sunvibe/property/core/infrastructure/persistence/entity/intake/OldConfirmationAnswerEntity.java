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
import vn.sunvibe.property.core.domain.model.intake.ConfirmationHolder;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;

import java.time.Instant;

/**
 * JPA Entity - a landlord's answer about old confirmations as a checker stored it; insert-only (property-create paper-owner
 * spec 4.7). Its id is drawn by the application.
 *
 * <p>An {@code AGREED} takes the say from the older confirmations only while that answer holds (AccountConfirmationPolicy).
 * No column is for a name or a phone, and none says which account had confirmed. {@code basis} is a checker's free text: a
 * name in it is possible, so it counts as personal data and is never logged. {@code recordedByUserId} is a member of staff.
 */
@Entity
@Table(name = "inventory_old_confirmation_answers")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OldConfirmationAnswerEntity {

    @Id
    @Column(name = "id")
    private Long id;

    @Column(name = "lead_id", nullable = false, length = 26)
    private String leadId;

    @Column(name = "proof_id", nullable = false, length = 26)
    private String proofId;

    @Enumerated(EnumType.STRING)
    @Column(name = "answer", nullable = false, length = 20)
    private OldConfirmationReply answer;

    @Enumerated(EnumType.STRING)
    @Column(name = "confirmed_by", nullable = false, length = 20)
    private ConfirmationHolder confirmedBy;

    @Column(name = "contacted_at")
    private Instant contactedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "check_method", length = 10)
    private CheckMethod checkMethod;

    @Column(name = "numbers_used", length = 60)
    private String numbersUsed;

    @Column(name = "lead_sent_by", nullable = false, length = 20)
    private String leadSentBy;

    @Column(name = "question_version", nullable = false, length = 40)
    private String questionVersion;

    @Column(name = "basis", nullable = false, length = 2000)
    private String basis;

    @Column(name = "recorded_by_user_id", nullable = false, length = 26)
    private String recordedByUserId;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Override
    public String toString() {
        return "OldConfirmationAnswerEntity[" + id + "]";
    }

    /** Lombok fills this builder; its own text would show the basis. */
    public static class OldConfirmationAnswerEntityBuilder {

        @Override
        public String toString() {
            return "OldConfirmationAnswerEntityBuilder[hidden]";
        }
    }
}
