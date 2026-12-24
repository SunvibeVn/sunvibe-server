package vn.sunvibe.auth.core.domain.repository.auth;

import vn.sunvibe.auth.core.domain.model.auth.EmailNotification;

import java.time.Instant;
import java.util.List;

/**
 * Persistence of notices still to be sent.
 */
public interface EmailNotificationRepository {

    /** Inserts a new notice or updates an existing one. */
    void save(EmailNotification notification);

    /**
     * Claims up to {@code limit} due notices for this worker: locked rows are skipped, so two workers never take one, and
     * the claimed rows move to {@code claimedUntil}, so a worker that dies leaves them for a later run. Needs a
     * transaction, which the caller commits before sending. Notices of new work for staff are left out:
     * {@link #claimDueStaff}.
     */
    List<EmailNotification> claimDue(Instant now, int limit, Instant claimedUntil);

    /**
     * The same for the notices of new work for staff (acquisition-owner-lead-queue-ui DS-D15): those of assigned leads
     * first, then of surveys waiting for a review, then of leads without an assignee; within a kind the oldest first.
     */
    List<EmailNotification> claimDueStaff(Instant now, int limit, Instant claimedUntil);

    /**
     * Makes claimed notices that were not tried due again at {@code dueAt}, so the next claim sees them in their order.
     * A row that is gone, or that another worker claimed since, stays as it is. Needs a transaction.
     */
    void releaseStaff(List<Long> ids, Instant claimedUntil, Instant dueAt);

    /** Deletes the staff notices written before {@code cutoff}, due or not, and says how many. Needs a transaction. */
    int deleteStaffWrittenBefore(Instant cutoff);

    /** How many staff notices are due. */
    int countDueStaff(Instant now);

    void delete(Long id);

}
