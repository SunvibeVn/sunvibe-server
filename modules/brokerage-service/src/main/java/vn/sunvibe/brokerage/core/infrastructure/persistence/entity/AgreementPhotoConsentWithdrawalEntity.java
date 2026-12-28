package vn.sunvibe.brokerage.core.infrastructure.persistence.entity;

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
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;

import java.time.Instant;
import java.time.LocalDate;

/**
 * JPA Entity - one record of the owner's photo permission withdrawal (E05-S9b spec S9b-D2, S9b-D7), kept beside the
 * agreement's entity: no collection of it on {@link BrokerageAgreementEntity}, so no load path of the agreement reads it
 * and no merge of the agreement can remove one. Only {@code AgreementPhotoConsentWithdrawalRepositoryAdapter} writes the
 * table.
 */
@Entity
@Table(name = "brokerage_agreement_photo_consent_withdrawals")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AgreementPhotoConsentWithdrawalEntity {

    @Id
    @Column(name = "id", length = 26)
    private String id;

    @Column(name = "agreement_id", nullable = false, length = 26)
    private String agreementId;

    @Enumerated(EnumType.STRING)
    @Column(name = "withdrawal_type", nullable = false, length = 10)
    private PhotoConsentWithdrawalType withdrawalType;

    /** Private (brokerage-agreement BR-17), with the channel and the source: never in a text of this entity. */
    @Column(name = "reported_on", nullable = false)
    private LocalDate reportedOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 20)
    private WithdrawalChannel channel;

    @Column(name = "source", nullable = false, length = 500)
    private String source;

    @Column(name = "recorded_by", nullable = false, length = 26)
    private String recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Override
    public String toString() {
        return "AgreementPhotoConsentWithdrawalEntity[" + id + "]";
    }

    /** Lombok fills in this builder; its own text replaces the generated one (as {@link AgreementVersionEntity}'s). */
    public static class AgreementPhotoConsentWithdrawalEntityBuilder {

        @Override
        public String toString() {
            return "AgreementPhotoConsentWithdrawalEntityBuilder[hidden]";
        }
    }
}
