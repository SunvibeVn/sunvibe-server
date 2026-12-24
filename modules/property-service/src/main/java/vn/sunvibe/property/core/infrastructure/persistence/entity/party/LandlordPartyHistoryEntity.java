package vn.sunvibe.property.core.infrastructure.persistence.entity.party;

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
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryType;
import vn.sunvibe.property.core.domain.model.party.LeadSender;
import vn.sunvibe.property.core.domain.model.party.WithdrawalChannel;
import vn.sunvibe.property.core.domain.model.party.WithdrawalInformant;

import java.time.Instant;
import java.time.LocalDate;

/**
 * JPA Entity - one thing that happened to a landlord record; insert-only (property-create paper-owner spec 4.2). Its
 * id is drawn by the application. The basis is never printed.
 */
@Entity
@Table(name = "landlord_party_history")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LandlordPartyHistoryEntity {

    @Id
    @Column(name = "id")
    private Long id;

    @Column(name = "party_id", nullable = false, length = 26)
    private String partyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 30)
    private LandlordPartyHistoryType type;

    @Column(name = "actor_user_id", length = 26)
    private String actorUserId;

    @Column(name = "lead_id", length = 26)
    private String leadId;

    @Column(name = "proof_id", length = 26)
    private String proofId;

    @Column(name = "basis", length = 2000)
    private String basis;

    @Column(name = "contacted_at")
    private Instant contactedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "check_method", length = 10)
    private CheckMethod checkMethod;

    @Column(name = "numbers_used", length = 60)
    private String numbersUsed;

    @Enumerated(EnumType.STRING)
    @Column(name = "lead_sent_by", length = 20)
    private LeadSender leadSentBy;

    @Column(name = "question_version", length = 40)
    private String questionVersion;

    @Column(name = "told_on")
    private LocalDate toldOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", length = 20)
    private WithdrawalChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "informant", length = 20)
    private WithdrawalInformant informant;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Override
    public String toString() {
        return "LandlordPartyHistoryEntity[" + id + "]";
    }

    /** Lombok fills in this builder; its own text replaces the generated one. */
    public static class LandlordPartyHistoryEntityBuilder {

        @Override
        public String toString() {
            return "LandlordPartyHistoryEntityBuilder[hidden]";
        }
    }
}
