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
import vn.sunvibe.property.core.domain.model.party.WithdrawalChannel;
import vn.sunvibe.property.core.domain.model.party.WithdrawalInformant;

import java.time.Instant;
import java.time.LocalDate;

/**
 * JPA Entity - a landlord's withdrawal of one home as staff recorded it; insert-only (property-create paper-owner spec 4.7).
 * Its id is drawn by the application.
 */
@Entity
@Table(name = "inventory_owner_withdrawals")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OwnerWithdrawalEntity {

    @Id
    @Column(name = "id")
    private Long id;

    @Column(name = "intake_id", nullable = false, length = 26)
    private String intakeId;

    @Column(name = "lead_id", nullable = false, length = 26)
    private String leadId;

    @Column(name = "told_on", nullable = false)
    private LocalDate toldOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 20)
    private WithdrawalChannel channel;

    @Enumerated(EnumType.STRING)
    @Column(name = "informant", nullable = false, length = 20)
    private WithdrawalInformant informant;

    @Column(name = "recorded_by_user_id", nullable = false, length = 26)
    private String recordedByUserId;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Override
    public String toString() {
        return "OwnerWithdrawalEntity[" + id + "]";
    }
}
