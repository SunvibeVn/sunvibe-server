package vn.sunvibe.auth.core.infrastructure.scheduling;

import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.usecase.user.IdCardKeyRotationResult;
import vn.sunvibe.auth.core.application.usecase.user.IdCardKeyRotationUseCase;

import java.util.List;

/**
 * Moves the stored ID card numbers to the active keys, one batch per run, while an operator has it switched on
 * ({@code app.crypto.id-card-rotation.enabled}, scripts/ops/README.md section 15). The operator waits for
 * {@code remaining=0 passEnded=true}. Its lines hold counts and user ids, never a number or a key.
 */
@Log4j2
@Component
@ConditionalOnProperty(name = "app.crypto.id-card-rotation.enabled", havingValue = "true")
@RequiredArgsConstructor
public class IdCardKeyRotationJob {

    /** Accounts named per line; the usage script counts them all. */
    private static final int NAMED_ACCOUNTS = 20;

    private final IdCardKeyRotationUseCase rotation;

    @Scheduled(fixedDelayString = "${app.crypto.id-card-rotation.interval:1m}",
            initialDelayString = "${app.crypto.id-card-rotation.interval:1m}")
    public void rewriteNextBatch() {
        IdCardKeyRotationResult result = rotation.execute();
        log.info("ID_CARD_KEY_ROTATION rewritten={} skipped={} duplicates={} unreadable={} remaining={} passEnded={}",
                result.rewritten(), result.skipped(), result.duplicates().size(), result.unreadable().size(),
                result.remaining(), result.passEnded());
        warnOfRowsLeft("duplicate", result.duplicates().stream().map(pair -> pair.account() + "=" + pair.holder()).toList());
        warnOfRowsLeft("unreadable", result.unreadable());
    }

    private static void warnOfRowsLeft(String reason, List<String> accounts) {
        if (!accounts.isEmpty()) {
            log.warn("ID_CARD_KEY_ROTATION_LEFT reason={} count={} users={}", reason, accounts.size(),
                    accounts.stream().limit(NAMED_ACCOUNTS).toList());
        }
    }
}
