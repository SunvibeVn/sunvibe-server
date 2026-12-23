package vn.sunvibe.acquisition.core.application.shared.external.notice;

import java.util.List;

/**
 * One notice as it leaves the module: who, which kind of work and the request codes of its leads, nothing else about a
 * lead (acquisition-owner-lead-queue-ui DS-25). The codes stay out of {@link #toString()}, so out of a log.
 */
public record StaffWorkNotice(String userId, StaffWorkKind kind, List<String> requestCodes) {

    public StaffWorkNotice {
        requestCodes = List.copyOf(requestCodes);
    }

    @Override
    public String toString() {
        return "StaffWorkNotice[kind=" + kind + ", leads=" + requestCodes.size() + "]";
    }
}
