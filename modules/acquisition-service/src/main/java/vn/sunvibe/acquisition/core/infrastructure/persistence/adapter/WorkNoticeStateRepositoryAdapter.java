package vn.sunvibe.acquisition.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeState;
import vn.sunvibe.acquisition.core.domain.repository.WorkNoticeStateDomainRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual.WorkNoticeStateEntityMapper;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.WorkNoticeStateJpaRepository;

import java.util.Optional;

/**
 * Repository Implementation - WorkNoticeStateRepositoryAdapter
 * <p>
 * Implements the domain WorkNoticeStateDomainRepository over the one row of owner_lead_work_notice_state.
 */
@Service
@RequiredArgsConstructor
public class WorkNoticeStateRepositoryAdapter implements WorkNoticeStateDomainRepository {

    private final WorkNoticeStateJpaRepository jpaRepository;
    private final WorkNoticeStateEntityMapper mapper;

    @Override
    public Optional<WorkNoticeState> lockForRun() {
        return jpaRepository.lockUnlessTaken().map(mapper::toDomain);
    }

    @Override
    public void save(WorkNoticeState state) {
        jpaRepository.save(mapper.toEntity(state));
    }
}
