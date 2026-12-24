package vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual;

import org.springframework.stereotype.Component;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeState;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.WorkNoticeStateEntity;

/** Mapper to convert between WorkNoticeState and the only row of its table. */
@Component
public class WorkNoticeStateEntityMapper {

    public WorkNoticeState toDomain(WorkNoticeStateEntity entity) {
        return WorkNoticeState.load(entity.getCoveredUntil(), entity.getCountedOn(), entity.getNotices(),
                entity.getUnassignedNotices());
    }

    public WorkNoticeStateEntity toEntity(WorkNoticeState state) {
        return WorkNoticeStateEntity.builder()
                .id(WorkNoticeStateEntity.ONLY_ID)
                .coveredUntil(state.coveredUntil().orElse(null))
                .countedOn(state.countedOn())
                .notices(state.notices())
                .unassignedNotices(state.unassignedNotices())
                .build();
    }
}
