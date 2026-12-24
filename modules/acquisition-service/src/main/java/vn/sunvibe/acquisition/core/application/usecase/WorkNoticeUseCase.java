package vn.sunvibe.acquisition.core.application.usecase;

/**
 * One run of the notices of new work (acquisition-owner-lead-queue-ui DS-D8 to DS-D15): reads the History since the last
 * run and writes one notice per person and kind, all in one transaction. Also called while the notices are switched off:
 * the run then forgets how far it had read, so the time it was off is never announced.
 */
public interface WorkNoticeUseCase {

    void run();
}
