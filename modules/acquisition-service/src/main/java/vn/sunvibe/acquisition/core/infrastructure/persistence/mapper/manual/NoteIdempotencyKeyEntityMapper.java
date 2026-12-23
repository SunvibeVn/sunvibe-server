package vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual;

import org.springframework.stereotype.Component;
import vn.sunvibe.acquisition.core.domain.model.idempotency.NoteIdempotencyRecord;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadNoteIdempotencyKeyEntity;

/**
 * Mapper to convert between the NoteIdempotencyRecord Domain Model and OwnerLeadNoteIdempotencyKeyEntity.
 */
@Component
public class NoteIdempotencyKeyEntityMapper {

    /**
     * Convert Entity → Domain.
     */
    public NoteIdempotencyRecord toDomain(OwnerLeadNoteIdempotencyKeyEntity entity) {
        if (entity == null) return null;

        return new NoteIdempotencyRecord(entity.getUserId(), entity.getIdempotencyKey(), entity.getRequestHash(),
                entity.getActivityId(), entity.getCreatedAt());
    }

    /**
     * Convert Domain → Entity.
     */
    public OwnerLeadNoteIdempotencyKeyEntity toEntity(NoteIdempotencyRecord domain) {
        if (domain == null) return null;

        return OwnerLeadNoteIdempotencyKeyEntity.builder()
                .userId(domain.userId())
                .idempotencyKey(domain.key())
                .requestHash(domain.requestHash())
                .activityId(domain.activityId())
                .createdAt(domain.createdAt())
                .build();
    }
}
