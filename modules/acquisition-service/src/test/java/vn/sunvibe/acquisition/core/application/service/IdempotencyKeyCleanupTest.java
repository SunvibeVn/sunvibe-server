package vn.sunvibe.acquisition.core.application.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.sunvibe.acquisition.core.domain.model.idempotency.IdempotencyRecord;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.testsupport.InMemoryIdempotencyKeyRepository;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Daily cleanup of the owner intake idempotency keys (acquisition-owner-intake spec 5.1 cleanup; W9-26): a key is
 * kept 24 hours, then deleted. Keys are technical data; that the leads they point to stay is
 * IdempotencyKeyCleanupPostgresTest's to show, because this service holds no lead repository.
 */
class IdempotencyKeyCleanupTest {

    private static final String HASH = "a".repeat(64);

    private InMemoryIdempotencyKeyRepository keys;
    private IdempotencyKeyCleanupService service;
    private Instant now;

    @BeforeEach
    void setUp() {
        keys = new InMemoryIdempotencyKeyRepository();
        service = new IdempotencyKeyCleanupService(keys);
        now = AppClock.currentUTC();
    }

    @Test
    void purgeExpired_rowsOlderThan24h_areDeletedAndCounted() {
        OwnerLeadId lead = OwnerLeadId.generate();
        keys.save(new IdempotencyRecord("old-key-0001", HASH, lead, now.minus(Duration.ofHours(25))));
        keys.save(new IdempotencyRecord("old-key-0002", HASH, lead, now.minus(Duration.ofHours(24).plusMinutes(5))));
        keys.save(new IdempotencyRecord("new-key-0001", HASH, lead, now.minus(Duration.ofMinutes(1))));

        int deleted = service.purgeExpired();

        assertEquals(2, deleted);
        assertTrue(keys.findByKey("old-key-0001").isEmpty());
        assertTrue(keys.findByKey("old-key-0002").isEmpty());
        assertTrue(keys.findByKey("new-key-0001").isPresent());
    }

    @Test
    void purgeExpired_rowsYoungerThan24h_areKept() {
        OwnerLeadId lead = OwnerLeadId.generate();
        keys.save(new IdempotencyRecord("young-key-01", HASH, lead, now.minus(Duration.ofHours(23).plusMinutes(55))));
        keys.save(new IdempotencyRecord("young-key-02", HASH, lead, now.minus(Duration.ofMinutes(1))));

        int deleted = service.purgeExpired();

        assertEquals(0, deleted);
        assertEquals(2, keys.size());
    }
}
