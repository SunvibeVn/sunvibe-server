package vn.sunvibe.acquisition.core.infrastructure.persistence.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.repository.LeadAssigneeRow;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadScalarRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.OwnerLeadJpaRepository;

import java.util.Optional;

/** Repository Implementation - scalar queries only, so no {@code OwnerLeadEntity} is loaded. */
@Service
@RequiredArgsConstructor
public class OwnerLeadScalarRepositoryAdapter implements OwnerLeadScalarRepository {

    private final OwnerLeadJpaRepository jpaRepository;

    @Override
    public Optional<LeadAssigneeRow> findAssignee(OwnerLeadId id) {
        return jpaRepository.findAssigneeRowById(id.getValue());
    }

    @Override
    public Optional<String> findPhone(OwnerLeadId id) {
        return jpaRepository.findPhoneNormalizedById(id.getValue());
    }
}
