package vn.sunvibe.property.core.infrastructure.scheduling;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.usecase.intake.LandlordPartyCleanupUseCase;

/**
 * Starts the clean-up of the landlords' data every night at 04:15 in Vietnam ({@code app.property.intake.landlord-cleanup.cron},
 * property-create paper-owner spec 4.2). It runs whatever the intake and the paper path are set to; {@code -} turns it off. Its
 * lines hold counts, never an id, a name or a phone.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LandlordPartyCleanupJob {

    private final LandlordPartyCleanupUseCase cleanup;

    @Scheduled(cron = "${app.property.intake.landlord-cleanup.cron:0 15 4 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void cleanUp() {
        LandlordPartyCleanupUseCase.Result result;
        try {
            result = cleanup.run();
        } catch (RuntimeException e) {
            // What is due stays due for the next night. The message could quote a row, so it is not logged
            log.error("LANDLORD_CLEANUP_STOPPED error={}", e.getClass().getSimpleName());
            return;
        }
        log.info("LANDLORD_CLEANUP voided={} discarded={} forgotten={} typedCleared={} skipped={} failed={} more={}",
                result.voided(), result.discarded(), result.forgotten(), result.typedCleared(), result.skipped(),
                result.failed(), result.more());
        if (result.failed() > 0 || result.more()) {
            log.warn("LANDLORD_CLEANUP_UNFINISHED failed={} more={}", result.failed(), result.more());
        }
    }
}
