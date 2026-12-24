package vn.sunvibe.property.core.infrastructure.persistence.adapter.party;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.domain.exception.LandlordPhoneTakenException;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryEntry;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyEntity;
import vn.sunvibe.property.core.infrastructure.persistence.entity.party.LandlordPartyHistoryEntity;
import vn.sunvibe.property.core.infrastructure.persistence.mapper.manual.LandlordPartyEntityMapper;
import vn.sunvibe.property.core.infrastructure.persistence.repository.party.LandlordPartyHistoryJpaRepository;
import vn.sunvibe.property.core.infrastructure.persistence.repository.party.LandlordPartyJpaRepository;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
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
    public List<LandlordStandingFacts> findStandings(Collection<LandlordPartyId> ids) {
        return ids.isEmpty() ? List.of()
                : jpaRepository.findStandings(ids.stream().map(LandlordPartyId::getValue).distinct().toList());
    }

    @Override
    public Optional<LandlordParty> lockById(LandlordPartyId id) {
        return jpaRepository.lockForUpdate(id.getValue()).flatMap(jpaRepository::findById).map(this::read);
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

    private LandlordParty read(LandlordPartyEntity entity) {
        entityManager.detach(entity);
        return mapper.toDomain(entity);
    }

    private LandlordPartyHistoryEntry read(LandlordPartyHistoryEntity entity) {
        entityManager.detach(entity);
        return mapper.toDomain(entity);
    }
}
