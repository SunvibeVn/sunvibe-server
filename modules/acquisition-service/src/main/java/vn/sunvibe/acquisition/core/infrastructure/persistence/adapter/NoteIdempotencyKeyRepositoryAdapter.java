package vn.sunvibe.acquisition.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.acquisition.core.domain.model.idempotency.NoteIdempotencyRecord;
import vn.sunvibe.acquisition.core.domain.repository.NoteIdempotencyKeyDomainRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadNoteIdempotencyKeyId;
import vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual.NoteIdempotencyKeyEntityMapper;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.OwnerLeadNoteIdempotencyKeyJpaRepository;

import java.time.Instant;
import java.util.Optional;

/**
 * Repository Implementation - NoteIdempotencyKeyRepositoryAdapter
 * <p>
 * Implements the domain NoteIdempotencyKeyDomainRepository: maps the NoteIdempotencyRecord to
 * OwnerLeadNoteIdempotencyKeyEntity.
 */
@Service
@RequiredArgsConstructor
public class NoteIdempotencyKeyRepositoryAdapter implements NoteIdempotencyKeyDomainRepository {

    private final OwnerLeadNoteIdempotencyKeyJpaRepository jpaRepository;
    private final NoteIdempotencyKeyEntityMapper mapper;

    @Override
    public Optional<NoteIdempotencyRecord> find(String userId, String key) {
        return jpaRepository.findById(new OwnerLeadNoteIdempotencyKeyId(userId, key)).map(mapper::toDomain);
    }

    @Override
    public void save(NoteIdempotencyRecord record) {
        if (record == null) {
            throw new IllegalArgumentException("NoteIdempotencyRecord cannot be null");
        }
        jpaRepository.save(mapper.toEntity(record));
    }

    // The callers own the transaction and the deletes join it; the annotation stays so that a bulk delete also works
    // when the adapter is called on its own (a JPQL delete fails without a transaction)
    @Transactional
    @Override
    public int deleteCreatedBefore(String userId, String key, Instant cutoff) {
        return jpaRepository.deleteCreatedBefore(userId, key, cutoff);
    }

    @Transactional
    @Override
    public int deleteCreatedBefore(Instant cutoff) {
        return jpaRepository.deleteCreatedBefore(cutoff);
    }
}
