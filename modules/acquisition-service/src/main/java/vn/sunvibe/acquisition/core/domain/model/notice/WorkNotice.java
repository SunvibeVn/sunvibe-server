package vn.sunvibe.acquisition.core.domain.model.notice;

import java.util.List;

/**
 * One notice: one kind of new work for one person, with the request codes of its leads in the order in which the work
 * came in. The codes stay out of {@link #toString()}, so out of a log (acquisition-owner-lead-queue-ui DS-25).
 */
public record WorkNotice(String userId, WorkNoticeKind kind, List<String> requestCodes) {

    public WorkNotice {
        requestCodes = List.copyOf(requestCodes);
    }

    @Override
    public String toString() {
        return "WorkNotice[kind=" + kind + ", leads=" + requestCodes.size() + "]";
    }
}
