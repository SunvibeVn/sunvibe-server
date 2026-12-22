package vn.sunvibe.acquisition.core.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * JPA Entity - OwnerLeadNoteIdempotencyKeyEntity
 * Table: owner_lead_note_idempotency_keys
 * <p>
 * Technical data of lead notes: which history entry an Idempotency-Key produced and a hash of the request.
 */
@Entity
@Table(name = "owner_lead_note_idempotency_keys")
@IdClass(OwnerLeadNoteIdempotencyKeyId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OwnerLeadNoteIdempotencyKeyEntity {

    @Id
    @Column(name = "user_id", length = 26)
    private String userId;

    @Id
    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;

    // The column is CHAR(64): a fixed-width JDBC type lets Hibernate validate it without a columnDefinition
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "activity_id", nullable = false)
    private Long activityId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
