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

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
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

    private static final String LEADS_WITH_WAITING_PAPER = """
            select distinct lead_id from inventory_owner_proofs
            where party_id is not null and owner_check = 'REQUIRED' and withdrawn_at is null and voided_at is null and lead_id > ?
            order by lead_id limit ?
            """;
    /**
     * When evidence p of the record r was over. Its counter is the number of stops before it, so the next entry of a stop is the
     * one that killed it. The clean-up line of scripts/ops/landlord-path-status.sql asks the same.
     */
    private static final String ENDED_AT = """
            least(p.withdrawn_at, p.voided_at, case when p.party_stops < r.stops then (
                select h.occurred_at from landlord_party_history h where h.party_id = p.party_id and h.type = 'STOPPED'
                order by h.occurred_at, h.id offset p.party_stops limit 1) end)
            """;
    private static final String ENDS = "select p.id, " + ENDED_AT + """
             as ended_at from inventory_owner_proofs p join landlord_parties r on r.id = p.party_id
            where p.id = any (?)
            """;
    /** Nothing is over before it was recorded, which keeps the read on idx_inventory_owner_proofs_typed_recorded_at. */
    private static final String OVER_WITH_TYPED = """
            select p.id from inventory_owner_proofs p join landlord_parties r on r.id = p.party_id
            where p.typed_phone is not null and (p.withdrawn_at is not null or p.voided_at is not null) and p.id > ?
                and p.recorded_at <= ? and\s""" + ENDED_AT + """
             <= ?
            order by p.id limit ?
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
    public Optional<OwnerProof> tryLockById(String id) {
        return jpaRepository.tryLockForUpdate(id).flatMap(jpaRepository::findById).map(this::read);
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

    @Override
    public List<String> findLeadsWithWaitingPaper(String afterLeadId, int limit) {
        return jdbc.queryForList(LEADS_WITH_WAITING_PAPER, String.class, afterLeadId, limit);
    }

    @Override
    public Map<String, Instant> findEnds(Collection<String> ids) {
        Map<String, Instant> ends = new HashMap<>();
        if (!ids.isEmpty()) {
            jdbc.query(ENDS, row -> {
                Timestamp endedAt = row.getTimestamp("ended_at");
                if (endedAt != null) {
                    ends.put(row.getString("id"), endedAt.toInstant());
                }
            }, (Object) ids.toArray(String[]::new));
        }
        return ends;
    }

    @Override
    public List<String> findOverWithTyped(Instant overBy, String afterId, int limit) {
        Timestamp by = Timestamp.from(overBy);
        return jdbc.queryForList(OVER_WITH_TYPED, String.class, afterId, by, by, limit);
    }

    private OwnerProof read(OwnerProofEntity entity) {
        entityManager.detach(entity);
        return mapper.toDomain(entity);
    }
}
