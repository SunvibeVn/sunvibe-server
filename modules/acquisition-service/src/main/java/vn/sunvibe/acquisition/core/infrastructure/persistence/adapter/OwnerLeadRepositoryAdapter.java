package vn.sunvibe.acquisition.core.infrastructure.persistence.adapter;

import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadCycle;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntent;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.repository.LeadSearchCriteria;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.PageResult;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadEntity;
import vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual.OwnerLeadEntityMapper;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.OwnerLeadJpaRepository;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Repository Implementation - OwnerLeadRepositoryAdapter
 * <p>
 * Implements the domain OwnerLeadDomainRepository: maps the OwnerLead domain model to OwnerLeadEntity. A lead with a
 * version is saved as an update guarded by that version, so a stale version fails with an optimistic locking error.
 * After a save the aggregate carries the version the database now holds.
 */
@Service
@RequiredArgsConstructor
public class OwnerLeadRepositoryAdapter implements OwnerLeadDomainRepository {

    private final OwnerLeadJpaRepository jpaRepository;
    private final OwnerLeadEntityMapper mapper;

    @Override
    public void save(OwnerLead lead) {
        if (lead == null) {
            throw new IllegalArgumentException("OwnerLead cannot be null");
        }
        // Flush now so the version Hibernate set or bumped is known and can be given back to the aggregate
        OwnerLeadEntity saved = jpaRepository.saveAndFlush(mapper.toEntity(lead));
        lead.markPersisted(saved.getVersion());
    }

    @Override
    public Optional<OwnerLead> findById(OwnerLeadId id) {
        return jpaRepository.findById(id.getValue()).map(mapper::toDomain);
    }

    @Override
    public Optional<OwnerLead> findByIdForShare(OwnerLeadId id) {
        return jpaRepository.findForShareById(id.getValue()).map(mapper::toDomain);
    }

    @Override
    public Optional<OwnerLead> findAssignedByIdForShare(OwnerLeadId id, String assigneeUserId) {
        return jpaRepository.findForShareByIdAndAssignedUserId(id.getValue(), assigneeUserId).map(mapper::toDomain);
    }

    @Override
    public Optional<OwnerLead> findByIdForUpdate(OwnerLeadId id) {
        return jpaRepository.findForNoKeyUpdateById(id.getValue()).map(mapper::toDomain);
    }

    @Override
    public Optional<OwnerLead> findAssignedByIdForUpdate(OwnerLeadId id, String assigneeUserId) {
        return jpaRepository.findForNoKeyUpdateByIdAndAssignedUserId(id.getValue(), assigneeUserId)
                .map(mapper::toDomain);
    }

    @Override
    public List<LeadCycle> findCycles(Collection<OwnerLeadStatus> statuses, String assigneeUserId) {
        // A null would mean "assigned to nobody" to the derived query
        return cycles(jpaRepository.findByStatusInAndAssignedUserId(statuses,
                Objects.requireNonNull(assigneeUserId, "assigneeUserId")));
    }

    @Override
    public List<LeadCycle> findCyclesOf(Collection<OwnerLeadId> ids, Collection<OwnerLeadStatus> statuses,
                                        Optional<String> assigneeUserId) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String[] leadIds = ids.stream().map(OwnerLeadId::getValue).toArray(String[]::new);
        String[] names = statuses.stream().map(OwnerLeadStatus::name).toArray(String[]::new);
        return cycles(assigneeUserId
                .map(assignee -> jpaRepository.findCyclesByIdsAndAssignedUserId(leadIds, names, assignee))
                .orElseGet(() -> jpaRepository.findCyclesByIds(leadIds, names)));
    }

    private static List<LeadCycle> cycles(List<OwnerLeadJpaRepository.CycleRow> rows) {
        return rows.stream().map(row -> new LeadCycle(row.getId(), row.getIntentCycle(), row.getStatus(),
                row.getAssignedUserId(), row.getRequestCode())).toList();
    }

    @Override
    public boolean existsById(OwnerLeadId id) {
        return jpaRepository.existsById(id.getValue());
    }

    @Override
    public boolean hasDuplicates(OwnerLeadId id) {
        return jpaRepository.existsByDuplicateOfLeadId(id.getValue());
    }

    @Override
    public List<OwnerLead> findAllById(Collection<OwnerLeadId> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jpaRepository.findAllById(ids.stream().map(OwnerLeadId::getValue).toList()).stream()
                .map(mapper::toDomain)
                .toList();
    }

    @Override
    public boolean existsByRequestCode(String requestCode) {
        return jpaRepository.existsByRequestCode(requestCode);
    }

    @Override
    public Optional<OwnerLead> findRecentSameSubmission(String phoneNormalized, OwnerLeadIntent intent,
                                                        String wardCode, String addressKey,
                                                        Instant createdAtOrAfter) {
        return jpaRepository
                .findBySubmission(phoneNormalized, intent, wardCode, addressKey, createdAtOrAfter, Limit.of(1))
                .stream()
                .findFirst()
                .map(mapper::toDomain);
    }

    @Override
    public List<OwnerLeadId> findOpenIdsByPhone(String phoneNormalized) {
        return jpaRepository.findIdsByPhoneNormalizedAndStatusIn(phoneNormalized, openStatuses()).stream()
                .map(OwnerLeadId::of)
                .toList();
    }

    @Override
    public PageResult<OwnerLead> search(LeadSearchCriteria criteria, int page, int size) {
        Specification<OwnerLeadEntity> filters = Specification.unrestricted();
        if (criteria.assignedUserId().isPresent()) {
            String assignedUserId = criteria.assignedUserId().get();
            filters = filters.and((root, query, cb) -> cb.equal(root.get("assignedUserId"), assignedUserId));
        }
        if (!criteria.statuses().isEmpty()) {
            filters = filters.and((root, query, cb) -> root.get("status").in(criteria.statuses()));
        }
        if (criteria.wardCode().isPresent()) {
            String wardCode = criteria.wardCode().get();
            filters = filters.and((root, query, cb) -> cb.equal(root.get("wardCode"), wardCode));
        }
        if (criteria.requestCode().isPresent()) {
            String requestCode = criteria.requestCode().get();
            filters = filters.and((root, query, cb) -> cb.equal(root.get("requestCode"), requestCode));
        }
        // JPA takes the offset as an int: a page past the largest one is a page past the end, not an error
        if ((long) page * size > Integer.MAX_VALUE) {
            return new PageResult<>(List.of(), page, size, jpaRepository.count(filters));
        }
        Page<OwnerLeadEntity> found = jpaRepository.findAll(filters.and(overdueFirst(criteria.overdueAsOf())),
                PageRequest.of(page, size));
        return new PageResult<>(found.getContent().stream().map(mapper::toDomain).toList(), page, size,
                found.getTotalElements());
    }

    /**
     * No filter, only the order (acquisition-owner-lead-queue-ui DS-D7): the overdue leads, the longest overdue first,
     * then the others, newest first. An overdue lead leaves its created time out, so two with one next action time
     * stand by id, like two leads created at the same instant; so the pages of one moment never overlap. A
     * {@code Sort} cannot say this; the page request has none, or it would replace this order.
     */
    private static Specification<OwnerLeadEntity> overdueFirst(Instant asOf) {
        return (root, query, cb) -> {
            // The same specification builds the count query, which has no order
            if (query != null && query.getResultType() == OwnerLeadEntity.class) {
                Path<Instant> nextActionAt = root.get("nextActionAt");
                Path<Instant> createdAt = root.get("createdAt");
                Predicate overdue = cb.lessThanOrEqualTo(nextActionAt, asOf);
                Expression<Instant> none = cb.nullLiteral(Instant.class);
                query.orderBy(cb.asc(cb.<Integer>selectCase().when(overdue, 0).otherwise(1)),
                        cb.asc(cb.<Instant>selectCase().when(overdue, nextActionAt).otherwise(none)),
                        cb.desc(cb.<Instant>selectCase().when(overdue, none).otherwise(createdAt)),
                        cb.desc(root.get("id")));
            }
            return null;
        };
    }

    private static List<OwnerLeadStatus> openStatuses() {
        return Arrays.stream(OwnerLeadStatus.values())
                .filter(OwnerLeadStatus::isOpen)
                .toList();
    }
}
