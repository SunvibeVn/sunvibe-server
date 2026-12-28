package vn.sunvibe.property.core.infrastructure.persistence.adapter.intake;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.OwnerProofEntity;
import vn.sunvibe.property.core.infrastructure.persistence.mapper.manual.IntakeEntityMapper;
import vn.sunvibe.property.core.infrastructure.persistence.repository.intake.OwnerProofJpaRepository;
import vn.sunvibe.property.core.infrastructure.persistence.repository.intake.OwnerProofJpaRepository.LeadTimeRow;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Repository Implementation - owner proofs. As for intake rows, no entity stays managed. */
@Service
@RequiredArgsConstructor
public class OwnerProofRepositoryAdapter implements OwnerProofDomainRepository {

    /** One statement, so parallel wrong entries all count (property-create intake spec S-8); a phrase past the limit is ended by its count. */
    private static final String COUNT_WRONG_PHRASE = """
            update inventory_owner_proofs
               set phrase_failed_attempts = phrase_failed_attempts + 1
             where id = ? and phrase_hash is not null and phrase_failed_attempts < ?
            returning phrase_failed_attempts
            """;

    /** The id of no proof. */
    private static final String NO_ID = "";

    private final OwnerProofJpaRepository jpaRepository;
    private final IntakeEntityMapper mapper;
    private final JdbcTemplate jdbc;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public void save(OwnerProof proof) {
        entityManager.detach(jpaRepository.saveAndFlush(mapper.toEntity(proof)));
    }

    @Override
    public Optional<OwnerProof> findById(String id) {
        return jpaRepository.findById(id).map(this::read);
    }

    @Override
    public Optional<OwnerProof> lockById(String id) {
        return jpaRepository.lockForUpdate(id).flatMap(jpaRepository::findById).map(this::read);
    }

    @Override
    public Optional<OwnerProof> findInForce(String intakeId) {
        return jpaRepository.findByIntakeIdAndWithdrawnAtIsNullAndVoidedAtIsNull(intakeId).map(this::read);
    }

    @Override
    public List<OwnerProof> findInForceOf(Collection<String> intakeIds) {
        return intakeIds.isEmpty() ? List.of()
                : jpaRepository.findByIntakeIdInAndWithdrawnAtIsNullAndVoidedAtIsNull(intakeIds).stream().map(this::read).toList();
    }

    @Override
    public boolean paperProofOnRow(String intakeId) {
        return jpaRepository.existsByIntakeIdAndPartyIdIsNotNull(intakeId);
    }

    @Override
    public boolean acceptanceCounts(String partyId) {
        return jpaRepository.existsByPartyIdAndOwnerCheckAndCancelledAtIsNull(partyId, OwnerCheckState.DONE);
    }

    @Override
    public boolean inForceNames(String partyId, String exceptProofIdOrNull) {
        return jpaRepository.existsByPartyIdAndWithdrawnAtIsNullAndVoidedAtIsNullAndIdNot(partyId,
                exceptProofIdOrNull == null ? NO_ID : exceptProofIdOrNull);
    }

    @Override
    public Set<String> recordsInForceOnLead(String leadId) {
        return Set.copyOf(jpaRepository.findRecordsInForceOnLead(leadId));
    }

    @Override
    public Optional<OwnerProof> latestPaperOnRow(String intakeId) {
        return jpaRepository.findFirstByIntakeIdAndPartyIdIsNotNullOrderByRecordedAtDescIdDesc(intakeId).map(this::read);
    }

    @Override
    public Optional<OwnerProof> latestPaperOnLead(String leadId) {
        return jpaRepository.findFirstByLeadIdAndPartyIdIsNotNullOrderByRecordedAtDescIdDesc(leadId).map(this::read);
    }

    @Override
    public Optional<Instant> firstCheckNotBy(String partyId, Set<String> userIds) {
        return jpaRepository.findFirstCheckNotBy(partyId, userIds);
    }

    @Override
    public Optional<OwnerProof> findOnLead(String leadId, String proofId) {
        return jpaRepository.findByIdAndLeadId(proofId, leadId).map(this::read);
    }

    @Override
    public Optional<Instant> latestAccountWithdrawal(String leadId) {
        return jpaRepository.findLatestAccountWithdrawal(leadId);
    }

    @Override
    public Map<String, Instant> latestAccountWithdrawals(Collection<String> leadIds) {
        return leadIds.isEmpty() ? Map.of() : jpaRepository.findLatestAccountWithdrawals(leadIds).stream()
                .collect(Collectors.toMap(LeadTimeRow::getLeadId, LeadTimeRow::getLatestAt));
    }

    @Override
    public boolean anyPaperOnLead(String leadId) {
        return jpaRepository.existsByLeadIdAndPartyIdIsNotNull(leadId);
    }

    @Override
    public List<OwnerProof> findByPartyId(String partyId) {
        return jpaRepository.findByPartyId(partyId).stream().map(this::read).toList();
    }

    @Override
    public long refusedOfRecorder(String userId) {
        return jpaRepository.countByRecordedByUserIdAndOwnerCheck(userId, OwnerCheckState.REFUSED);
    }

    @Override
    public long otherIntakesWithFileReference(String fileReference, String intakeId) {
        return jpaRepository.countOtherIntakes(fileReference, intakeId);
    }

    @Override
    public Optional<OwnerProof> findByRequestId(String requestId) {
        return jpaRepository.findByRequestId(requestId).map(this::read);
    }

    @Override
    public List<OwnerProof> findByLeadId(String leadId) {
        return jpaRepository.findByLeadId(leadId).stream().map(this::read).toList();
    }

    @Override
    public List<OwnerProof> findByLeadIds(Collection<String> leadIds) {
        if (leadIds.size() > MAX_LEADS) {
            throw new IllegalArgumentException("At most " + MAX_LEADS + " leads are read at once.");
        }
        return leadIds.isEmpty() ? List.of() : jpaRepository.findByLeadIds(leadIds).stream().map(this::read).toList();
    }

    @Override
    public List<OwnerProof> findByIds(Collection<String> ids) {
        return ids.isEmpty() ? List.of() : jpaRepository.findByIdIn(ids).stream().map(this::read).toList();
    }

    @Override
    public List<OwnerProof> findAcceptedByLeadIds(Collection<String> leadIds) {
        return leadIds.isEmpty() ? List.of()
                : jpaRepository.findAcceptedByLeadIds(leadIds).stream().map(this::read).toList();
    }

    @Override
    public List<OwnerProof> findByUserId(String userId) {
        return jpaRepository.findByUserIdOrderByConfirmedAtAscIdAsc(userId).stream().map(this::read).toList();
    }

    @Override
    public List<OwnerProof> findByRequestCreator(String creatorUserId) {
        return jpaRepository.findByRequestCreator(creatorUserId).stream().map(this::read).toList();
    }

    @Override
    public int countWrongPhrase(String id, int limit) {
        List<Integer> attempts = jdbc.queryForList(COUNT_WRONG_PHRASE, Integer.class, id, limit);
        return attempts.isEmpty() ? 0 : attempts.getFirst();
    }

    private OwnerProof read(OwnerProofEntity entity) {
        entityManager.detach(entity);
        return mapper.toDomain(entity);
    }
}
