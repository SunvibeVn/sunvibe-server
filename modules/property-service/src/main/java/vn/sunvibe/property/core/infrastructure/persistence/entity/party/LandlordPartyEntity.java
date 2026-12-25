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
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;

import java.time.Instant;

/**
 * JPA Entity - the record of a landlord without an account (property-create paper-owner spec 4.2). {@code version} is a
 * plain column: a manager's command compares it under the row lock. It holds a name and phones, so it prints only its
 * id.
 */
@Entity
@Table(name = "landlord_parties")
@Getter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LandlordPartyEntity {

    @Id
    @Column(name = "id", length = 26)
    private String id;

    @Column(name = "full_name", length = 100)
    private String fullName;

    @Column(name = "phone", length = 16)
    private String phone;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 10)
    private LandlordPartyState state;

    @Column(name = "stops", nullable = false)
    private Integer stops;

    @Column(name = "checked_at")
    private Instant checkedAt;

    @Column(name = "recheck_since")
    private Instant recheckSince;

    @Column(name = "pending_name", length = 100)
    private String pendingName;

    @Column(name = "pending_phone", length = 16)
    private String pendingPhone;

    @Column(name = "created_by_user_id", nullable = false, length = 26)
    private String createdByUserId;

    @Column(name = "name_by_user_id", length = 26)
    private String nameByUserId;

    @Column(name = "phone_by_user_id", length = 26)
    private String phoneByUserId;

    @Column(name = "pending_name_by_user_id", length = 26)
    private String pendingNameByUserId;

    @Column(name = "pending_phone_by_user_id", length = 26)
    private String pendingPhoneByUserId;

    @Column(name = "discarded_at")
    private Instant discardedAt;

    @Column(name = "forgotten_at")
    private Instant forgottenAt;

    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Override
    public String toString() {
        return "LandlordPartyEntity[" + id + "]";
    }

    /** Lombok fills in this builder; its own text replaces the generated one. */
    public static class LandlordPartyEntityBuilder {

        @Override
        public String toString() {
            return "LandlordPartyEntityBuilder[hidden]";
        }
    }
}
