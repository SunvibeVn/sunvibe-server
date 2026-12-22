package vn.sunvibe.acquisition.core.infrastructure.persistence.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadNoteIdempotencyKeyEntity;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadNoteIdempotencyKeyId;

import java.time.Instant;

/**
 * Spring Data JPA Repository Interface - used by NoteIdempotencyKeyRepositoryAdapter
 * (implementation of NoteIdempotencyKeyDomainRepository).
 */
@Repository
public interface OwnerLeadNoteIdempotencyKeyJpaRepository
        extends JpaRepository<OwnerLeadNoteIdempotencyKeyEntity, OwnerLeadNoteIdempotencyKeyId> {

    // Cleared after the delete: a row still managed would turn the save of the same key into an update of nothing
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM OwnerLeadNoteIdempotencyKeyEntity e"
            + " WHERE e.userId = :userId AND e.idempotencyKey = :key AND e.createdAt < :cutoff")
    int deleteCreatedBefore(@Param("userId") String userId, @Param("key") String key,
                            @Param("cutoff") Instant cutoff);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM OwnerLeadNoteIdempotencyKeyEntity e WHERE e.createdAt < :cutoff")
    int deleteCreatedBefore(@Param("cutoff") Instant cutoff);
}
