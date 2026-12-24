package vn.sunvibe.acquisition.core.application.shared.external.notice;

import java.util.List;

/**
 * Port to the notices of staff, owned by auth-service, the only place that knows an address
 * (acquisition-owner-lead-queue-ui DS-D16, ADR-009).
 */
public interface StaffNoticePort {

    /**
     * Writes the notice in the transaction of the caller; it is sent later, outside of it.
     *
     * @return false when the person can get none; why is not said
     */
    boolean send(StaffWorkNotice notice);

    /** Everyone who assigns leads and reviews surveys and may sign in, each once. */
    List<String> managerIds();
}
