package vn.sunvibe.property.core.infrastructure.persistence.adapter.party;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.domain.exception.LandlordPhoneTakenException;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryEntry;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryType;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneMarks;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyHistoryEntity;
import vn.sunvibe.property.core.infrastructure.persistence.mapper.manual.LandlordPartyEntityMapper;
import vn.sunvibe.property.core.infrastructure.persistence.repository.party.LandlordPartyHistoryJpaRepository;
import vn.sunvibe.property.core.infrastructure.persistence.repository.party.LandlordPartyJpaRepository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Repository Implementation - landlord records and their history. As for intake rows, no entity stays managed. */
@Service
@RequiredArgsConstructor
public class LandlordPartyRepositoryAdapter implements LandlordPartyDomainRepository {

    /** The predicate is spelled as in uq_landlord_parties_phone; the other phone index can only refuse an update. */
    private static final String INSERT = """
            insert into landlord_parties (id, full_name, phone, state, stops, created_by_user_id, name_by_user_id,
                phone_by_user_id, version, created_at, updated_at)
            values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            on conflict (phone) where discarded_at is null do nothing
            """;
    /** A check that was refused or cancelled counts too: what the landlord said about the sender stays said. */
    private static final String LEAD_PHONE_MARKS = """
            select l.id, exists (select 1 from inventory_owner_proofs p where p.lead_id = l.id and p.lead_sent_by = 'STAFF')
                or exists (select 1 from inventory_old_confirmation_answers a where a.lead_id = l.id and a.lead_sent_by = 'STAFF')
                or exists (select 1 from landlord_party_history h
                    where h.lead_id = l.id and (h.lead_sent_by = 'STAFF' or h.type = 'LEAD_SENT_BY_STAFF')) as staff_sent_lead,
                exists (select 1 from landlord_party_history d
                    where d.lead_id = l.id and d.type = 'LEAD_PHONE_DROPPED'
                        and not exists (select 1 from landlord_party_history r
                            where r.party_id = d.party_id and r.lead_id = d.lead_id and r.type = 'LEAD_PHONE_RESTORED'
                                and (r.occurred_at, r.id) > (d.occurred_at, d.id))) as dropped
            from unnest(?::varchar[]) as l(id)
            """;
    /** Of one moment the later id is the newer one, as in the marks above. */
    private static final String DROP_ACTORS = """
            select latest.lead_id, released.actor_user_id from (
                select distinct on (lead_id) id, party_id, lead_id, type, occurred_at from landlord_party_history
                where party_id = ? and type in ('LEAD_PHONE_DROPPED', 'LEAD_PHONE_RESTORED')
                order by lead_id, occurred_at desc, id desc) latest
            join landlord_party_history released on released.party_id = latest.party_id and (released.id = latest.id
                or released.type = 'PHONE_RELEASED' and released.occurred_at >= latest.occurred_at)
            where latest.type = 'LEAD_PHONE_DROPPED'
            """;
    /** The first two conditions are those of idx_landlord_parties_unchecked. */
    private static final String UNUSED = """
            select r.id from landlord_parties r
            where r.checked_at is null and r.discarded_at is null and r.recheck_since is null and r.id > ?
                and not exists (select 1 from inventory_owner_proofs p where p.party_id = r.id
                    and (p.withdrawn_at is null and p.voided_at is null or p.owner_check = 'DONE' and p.cancelled_at is null))
            order by r.id limit ?
            """;
    /** All but the time and the id is spelled as in idx_landlord_parties_to_forget. */
    private static final String TO_FORGET = """
            select id from landlord_parties
            where discarded_at is not null and (full_name is not null or phone is not null) and discarded_at <= ? and id > ?
            order by id limit ?
            """;
    private static final Set<LandlordPartyHistoryType> CONTACT_ACTS = Set.of(LandlordPartyHistoryType.CONTACT_CHANGED,
            LandlordPartyHistoryType.PHONE_RELEASED, LandlordPartyHistoryType.EVIDENCE_CORRECTED);
    private static final Set<LandlordPartyHistoryType> CONTACT_CHANGES = Set.of(LandlordPartyHistoryType.CONTACT_CHANGED,
            LandlordPartyHistoryType.PHONE_RELEASED);
    private static final Set<LandlordPartyHistoryType> FINISHED_RECHECKS = Set.of(LandlordPartyHistoryType.CONTACT_ACCEPTED,
            LandlordPartyHistoryType.CONTACT_KEPT);
    private static final Set<String> PHONE_INDEXES = Set.of("uq_landlord_parties_phone",
            "uq_landlord_parties_pending_phone");

    private final LandlordPartyJpaRepository jpaRepository;
    private final LandlordPartyHistoryJpaRepository historyJpaRepository;
    private final LandlordPartyEntityMapper mapper;
    private final JdbcTemplate jdbc;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public boolean insertIfAbsent(LandlordParty party) {
        return jdbc.update(INSERT, party.getId().getValue(), party.getFullName(), party.getPhone(),
                party.getState().name(), party.getStops(), party.getCreatedByUserId(), party.getNameByUserId(),
                party.getPhoneByUserId(), party.getVersion(), Timestamp.from(party.getCreatedAt()),
                Timestamp.from(party.getUpdatedAt())) == 1;
    }

    @Override
    public Optional<LandlordParty> findById(LandlordPartyId id) {
        return jpaRepository.findById(id.getValue()).map(this::read);
    }

    @Override
    public List<LandlordParty> findByIds(Collection<LandlordPartyId> ids) {
        return ids.isEmpty() ? List.of() : jpaRepository.findAllById(ids.stream().map(LandlordPartyId::getValue).distinct().toList())
                .stream().map(this::read).toList();
    }

    @Override
    public List<LandlordStandingFacts> findStandings(Collection<LandlordPartyId> ids) {
        return ids.isEmpty() ? List.of()
                : jpaRepository.findStandings(ids.stream().map(LandlordPartyId::getValue).distinct().toList());
    }

    @Override
    public Optional<LandlordParty> lockById(LandlordPartyId id) {
        return jpaRepository.lockForUpdate(id.getValue()).flatMap(jpaRepository::findById).map(this::read);
    }

    @Override
    public Optional<LandlordParty> tryLockById(LandlordPartyId id) {
        return jpaRepository.tryLockForUpdate(id.getValue()).flatMap(jpaRepository::findById).map(this::read);
    }

    @Override
    public Optional<LandlordParty> lockForShare(LandlordPartyId id) {
        return jpaRepository.lockForShare(id.getValue()).flatMap(jpaRepository::findById).map(this::read);
    }

    @Override
    public Optional<LandlordParty> findByPhone(String phone) {
        return jpaRepository.findByPhoneAndDiscardedAtIsNull(phone).map(this::read);
    }

    @Override
    public Optional<LandlordParty> findByPendingPhone(String phone) {
        return jpaRepository.findByPendingPhone(phone).map(this::read);
    }

    @Override
    public long discardedWithPhone(String phone) {
        return jpaRepository.countByPhoneAndDiscardedAtIsNotNull(phone);
    }

    @Override
    public void update(LandlordParty party) {
        try {
            entityManager.detach(jpaRepository.saveAndFlush(mapper.toEntity(party)));
        } catch (DataIntegrityViolationException e) {
            if (e.getCause() instanceof ConstraintViolationException violation
                    && PHONE_INDEXES.contains(violation.getConstraintName())) {
                throw new LandlordPhoneTakenException(e);
            }
            throw e;
        }
    }

    @Override
    public void recordHistory(LandlordPartyHistoryEntry entry) {
        LandlordPartyHistoryEntity row = mapper.toEntity(entry);
        entityManager.persist(row);
        entityManager.flush();
        entityManager.detach(row);
    }

    @Override
    public List<LandlordPartyHistoryEntry> findHistory(LandlordPartyId partyId) {
        return historyJpaRepository.findByPartyIdOrderByOccurredAtAscIdAsc(partyId.getValue()).stream()
                .map(this::read).toList();
    }

    @Override
    public List<LandlordPartyHistoryEntry> newestOfType(LandlordPartyId id, LandlordPartyHistoryType type, int limit) {
        return historyJpaRepository.findByPartyIdAndTypeOrderByOccurredAtDescIdDesc(id.getValue(), type, Limit.of(limit)).stream()
                .map(this::read).toList();
    }

    @Override
    public long countOfType(LandlordPartyId id, LandlordPartyHistoryType type) {
        return historyJpaRepository.countByPartyIdAndType(id.getValue(), type);
    }

    @Override
    public Optional<Instant> lastStopAt(LandlordPartyId id) {
        return historyJpaRepository.findLatestOfType(id.getValue(), LandlordPartyHistoryType.STOPPED);
    }

    @Override
    public Optional<Instant> correctionOf(LandlordPartyId id, String proofId) {
        return historyJpaRepository.findLatestAbout(id.getValue(), LandlordPartyHistoryType.EVIDENCE_CORRECTED, proofId);
    }

    @Override
    public Set<String> contactActorsSince(LandlordPartyId id, Instant since) {
        return historyJpaRepository.findActorsSince(id.getValue(), CONTACT_ACTS, since);
    }

    @Override
    public LeadPhoneMarks leadPhoneMarks(String leadId) {
        return leadPhoneMarks(Set.of(leadId)).get(leadId);
    }

    @Override
    public Map<String, LeadPhoneMarks> leadPhoneMarks(Collection<String> leadIds) {
        Map<String, LeadPhoneMarks> marks = new HashMap<>();
        if (!leadIds.isEmpty()) {
            jdbc.query(LEAD_PHONE_MARKS, row -> {
                marks.put(row.getString("id"), new LeadPhoneMarks(row.getBoolean("staff_sent_lead"), row.getBoolean("dropped")));
            }, (Object) leadIds.toArray(String[]::new));
        }
        return marks;
    }

    @Override
    public Map<String, Set<String>> dropActorsByLead(LandlordPartyId id) {
        Map<String, Set<String>> actors = new HashMap<>();
        jdbc.query(DROP_ACTORS, row -> {
            actors.computeIfAbsent(row.getString("lead_id"), lead -> new HashSet<>()).add(row.getString("actor_user_id"));
        }, id.getValue());
        return actors;
    }

    @Override
    public Optional<Instant> lastContactChangeAt(LandlordPartyId id) {
        return historyJpaRepository.findLatestOfTypes(id.getValue(), CONTACT_CHANGES);
    }

    @Override
    public Optional<Instant> lastRecheckAt(LandlordPartyId id) {
        return historyJpaRepository.findLatestOfTypes(id.getValue(), FINISHED_RECHECKS);
    }

    @Override
    public List<String> findUnused(String afterId, int limit) {
        return jdbc.queryForList(UNUSED, String.class, afterId, limit);
    }

    @Override
    public List<String> findToForget(Instant discardedBy, String afterId, int limit) {
        return jdbc.queryForList(TO_FORGET, String.class, Timestamp.from(discardedBy), afterId, limit);
    }

    private LandlordParty read(LandlordPartyEntity entity) {
        entityManager.detach(entity);
        return mapper.toDomain(entity);
    }

    private LandlordPartyHistoryEntry read(LandlordPartyHistoryEntity entity) {
        entityManager.detach(entity);
        return mapper.toDomain(entity);
    }
}
