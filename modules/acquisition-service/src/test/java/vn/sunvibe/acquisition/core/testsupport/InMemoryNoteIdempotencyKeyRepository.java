package vn.sunvibe.acquisition.core.testsupport;

import vn.sunvibe.acquisition.core.domain.model.idempotency.NoteIdempotencyRecord;
import vn.sunvibe.acquisition.core.domain.repository.NoteIdempotencyKeyDomainRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Hand-written fake of the note keys, by user and key text. */
public class InMemoryNoteIdempotencyKeyRepository implements NoteIdempotencyKeyDomainRepository {

    private final Map<List<String>, NoteIdempotencyRecord> records = new LinkedHashMap<>();

    public List<NoteIdempotencyRecord> all() {
        return new ArrayList<>(records.values());
    }

    @Override
    public Optional<NoteIdempotencyRecord> find(String userId, String key) {
        return Optional.ofNullable(records.get(List.of(userId, key)));
    }

    @Override
    public void save(NoteIdempotencyRecord record) {
        records.put(List.of(record.userId(), record.key()), record);
    }

    @Override
    public int deleteCreatedBefore(String userId, String key, Instant cutoff) {
        int before = records.size();
        records.values().removeIf(record -> record.userId().equals(userId) && record.key().equals(key)
                && record.createdAt().isBefore(cutoff));
        return before - records.size();
    }

    @Override
    public int deleteCreatedBefore(Instant cutoff) {
        int before = records.size();
        records.values().removeIf(record -> record.createdAt().isBefore(cutoff));
        return before - records.size();
    }
}
