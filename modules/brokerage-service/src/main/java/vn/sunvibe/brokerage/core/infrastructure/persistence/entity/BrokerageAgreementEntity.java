package vn.sunvibe.brokerage.core.infrastructure.persistence.entity;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementStatus;
import vn.sunvibe.brokerage.core.domain.model.agreement.IntroducedBySunvibe;
import vn.sunvibe.brokerage.core.domain.model.agreement.TerminationType;
import vn.sunvibe.brokerage.core.domain.model.agreement.TransactionType;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * JPA Entity - a brokerage agreement (E05-S2 spec 5.3). The row version makes an insert with an assigned id a persist,
 * and later commands bump it.
 */
@Entity
@Table(name = "brokerage_agreements")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BrokerageAgreementEntity {

    @Id
    @Column(name = "id", length = 26)
    private String id;

    @Column(name = "unit_id", nullable = false, length = 26)
    private String unitId;

    @Column(name = "unit_code", length = 50)
    private String unitCode;

    @Column(name = "property_id", nullable = false, length = 36)
    private String propertyId;

    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false, length = 20)
    private TransactionType transactionType;

    /**
     * The landlord when it is an account. A row holds exactly one of this and {@link #ownerPartyId} (brokerage-agreement
     * BR-4).
     */
    @Column(name = "owner_user_id", length = 26)
    private String ownerUserId;

    /** The landlord when it is a landlord record, a plain id of property-service (brokerage-agreement BR-4). */
    @Column(name = "owner_party_id", length = 26)
    private String ownerPartyId;

    @Column(name = "basis_lead_id", nullable = false, length = 26)
    private String basisLeadId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private AgreementStatus status;

    @Column(name = "created_by_user_id", nullable = false, length = 26)
    private String createdByUserId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version")
    private Long version;

    /** When the agreement ended; null while it has not (E05-S8 spec S8-D9). */
    @Column(name = "ended_at")
    private Instant endedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "termination_type", length = 30)
    private TerminationType terminationType;

    @Column(name = "termination_reported_on")
    private LocalDate terminationReportedOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "termination_channel", length = 20)
    private WithdrawalChannel terminationChannel;

    @Enumerated(EnumType.STRING)
    @Column(name = "termination_introduced", length = 10)
    private IntroducedBySunvibe terminationIntroduced;

    /** Private (brokerage-agreement BR-17): never in a text of this entity. */
    @Column(name = "termination_note", length = 500)
    private String terminationNote;

    /** The latest reported date of a withdrawal of the interior photos; null when none (E05-S9b spec S9b-D1). */
    @Column(name = "interior_photos_withdrawn_on")
    private LocalDate interiorPhotosWithdrawnOn;

    /** The latest reported date of a withdrawal of the exterior photos; null when none (E05-S9b spec S9b-D1). */
    @Column(name = "exterior_photos_withdrawn_on")
    private LocalDate exteriorPhotosWithdrawnOn;

    @OneToMany(mappedBy = "agreement", cascade = CascadeType.ALL)
    @OrderBy("versionNo ASC")
    @Builder.Default
    private List<AgreementVersionEntity> versions = new ArrayList<>();

    @Override
    public String toString() {
        return "BrokerageAgreementEntity[" + id + "]";
    }

    /** Lombok fills in this builder; its own text replaces the generated one (as {@link AgreementVersionEntity}'s). */
    public static class BrokerageAgreementEntityBuilder {

        @Override
        public String toString() {
            return "BrokerageAgreementEntityBuilder[hidden]";
        }
    }
}
