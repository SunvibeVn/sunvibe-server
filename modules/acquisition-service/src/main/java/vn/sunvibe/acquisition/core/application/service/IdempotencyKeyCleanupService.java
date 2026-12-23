package vn.sunvibe.acquisition.core.application.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.acquisition.core.application.usecase.IdempotencyKeyCleanupUseCase;
import vn.sunvibe.acquisition.core.domain.repository.IdempotencyKeyDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.NoteIdempotencyKeyDomainRepository;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;

/**
 * Deletes the idempotency keys of the owner intake and of lead notes once they can no longer replay a request. They
 * are technical data, not lead data (acquisition-owner-intake spec 5.1, SV-245).
 */
@Service
@RequiredArgsConstructor
public class IdempotencyKeyCleanupService implements IdempotencyKeyCleanupUseCase {

    // acquisition-owner-intake BR-10: a key replays its first result for 24 hours, so an older key is of no use;
    // the keys of notes live as long
    static final Duration KEY_LIFETIME = Duration.ofHours(24);

    private final IdempotencyKeyDomainRepository idempotencyKeys;
    private final NoteIdempotencyKeyDomainRepository noteKeys;

    @Override
    @Transactional
    public int purgeExpired() {
        Instant cutoff = AppClock.currentUTC().minus(KEY_LIFETIME);
        return idempotencyKeys.deleteCreatedBefore(cutoff) + noteKeys.deleteCreatedBefore(cutoff);
    }
}
