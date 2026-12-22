package vn.sunvibe.acquisition.core.infrastructure.persistence.adapter;

import org.springframework.stereotype.Service;
import vn.sunvibe.acquisition.core.domain.model.idempotency.NoteIdempotencyRecord;
import vn.sunvibe.acquisition.core.domain.repository.NoteIdempotencyKeyDomainRepository;

import java.time.Instant;
import java.util.Optional;

@Service
public class NoteIdempotencyKeyRepositoryAdapter implements NoteIdempotencyKeyDomainRepository {

    @Override
    public Optional<NoteIdempotencyRecord> find(String userId, String key) {
        return Optional.empty();
    }

    @Override
    public void save(NoteIdempotencyRecord record) {
    }

    @Override
    public int deleteCreatedBefore(String userId, String key, Instant cutoff) {
        return 0;
    }

    @Override
    public int deleteCreatedBefore(Instant cutoff) {
        return 0;
    }
}
