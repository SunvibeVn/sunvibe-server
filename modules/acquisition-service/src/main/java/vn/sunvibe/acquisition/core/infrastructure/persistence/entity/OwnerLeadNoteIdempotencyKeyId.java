package vn.sunvibe.acquisition.core.infrastructure.persistence.entity;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/** The primary key of {@link OwnerLeadNoteIdempotencyKeyEntity}: a key text belongs to the user who sent it. */
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class OwnerLeadNoteIdempotencyKeyId implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String userId;
    private String idempotencyKey;
}
