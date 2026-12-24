package vn.sunvibe.acquisition.core.domain.repository;

import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeState;

import java.util.Optional;

/** Domain repository of the one {@link WorkNoticeState}. */
public interface WorkNoticeStateDomainRepository {

    /**
     * The state, locked until the transaction of the caller ends; empty when another run holds it, without waiting
     * (acquisition-owner-lead-queue-ui DS-20). Only inside a transaction.
     */
    Optional<WorkNoticeState> lockForRun();

    /** Stores the state that {@link #lockForRun()} gave, in the same transaction. */
    void save(WorkNoticeState state);
}
