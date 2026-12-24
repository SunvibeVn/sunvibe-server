package vn.sunvibe.acquisition.core.testsupport;

import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeState;
import vn.sunvibe.acquisition.core.domain.repository.WorkNoticeStateDomainRepository;

import java.util.Optional;

/** Hand-written fake of the one state row; keeps a copy like a database, so a change counts only once it is saved. */
public class InMemoryWorkNoticeStateRepository implements WorkNoticeStateDomainRepository {

    private WorkNoticeState row = WorkNoticeState.load(null, null, 0, 0);
    /** Another run holds the row. */
    public boolean taken;
    public int saveCount;

    /** The row as stored now. */
    public WorkNoticeState stored() {
        return copy(row);
    }

    @Override
    public Optional<WorkNoticeState> lockForRun() {
        return taken ? Optional.empty() : Optional.of(copy(row));
    }

    @Override
    public void save(WorkNoticeState state) {
        saveCount++;
        row = copy(state);
    }

    private static WorkNoticeState copy(WorkNoticeState state) {
        return WorkNoticeState.load(state.coveredUntil().orElse(null), state.countedOn(), state.notices(),
                state.unassignedNotices());
    }
}
