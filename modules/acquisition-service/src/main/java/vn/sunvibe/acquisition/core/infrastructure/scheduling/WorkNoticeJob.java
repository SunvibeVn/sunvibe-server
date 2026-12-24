package vn.sunvibe.acquisition.core.infrastructure.scheduling;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.sunvibe.acquisition.core.application.usecase.WorkNoticeUseCase;

/**
 * Starts a run of the notices of new work every 15 minutes from 07:00 to 20:45 in Vietnam
 * ({@code app.acquisition.work-notice.cron}, acquisition-owner-lead-queue-ui DS-D11). It also calls while the notices are
 * switched off: the run itself notes that. A run only writes rows, so it holds the shared scheduler thread for a moment.
 */
@Component
@RequiredArgsConstructor
public class WorkNoticeJob {

    private final WorkNoticeUseCase workNoticeUseCase;

    @Scheduled(cron = "${app.acquisition.work-notice.cron:0 0/15 7-20 * * *}", zone = "Asia/Ho_Chi_Minh")
    public void announceNewWork() {
        workNoticeUseCase.run();
    }
}
