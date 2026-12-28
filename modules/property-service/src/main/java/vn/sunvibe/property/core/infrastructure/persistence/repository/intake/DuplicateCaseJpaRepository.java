package vn.sunvibe.property.core.infrastructure.persistence.repository.intake;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.infrastructure.persistence.entity.intake.DuplicateCaseEntity;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** Spring Data access to duplicate cases, used by its adapter only. */
@Repository
public interface DuplicateCaseJpaRepository extends JpaRepository<DuplicateCaseEntity, String> {

    @Query(value = "select id from inventory_duplicate_cases where id = :id for no key update", nativeQuery = true)
    Optional<String> lockForUpdate(@Param("id") String id);

    Optional<DuplicateCaseEntity> findByPairKeyAndStatusNot(String pairKey, CaseStatus status);

    @Query("select c from DuplicateCaseEntity c where c.intakeId = :intakeId or c.candidateIntakeId = :intakeId"
            + " order by c.createdAt, c.id")
    List<DuplicateCaseEntity> findForIntake(@Param("intakeId") String intakeId);

    List<DuplicateCaseEntity> findByCandidatePropertyIdOrderByCreatedAtAscIdAsc(String propertyId);

    @Query("select c from DuplicateCaseEntity c where c.intakeId in :ids or c.candidateIntakeId in :ids"
            + " order by c.createdAt, c.id")
    List<DuplicateCaseEntity> findForIntakes(@Param("ids") Collection<String> ids);

    List<DuplicateCaseEntity> findByCandidatePropertyIdInOrderByCreatedAtAscIdAsc(Collection<String> propertyIds);

    List<DuplicateCaseEntity> findByStatusOrderByCreatedAtAscIdAsc(CaseStatus status);

    /**
     * Each accepted evidence of the waiting intake beside the owner of the other side. It asks for an answer when nobody gave one
     * about these two owners, or when the "same person" that stands was given and new evidence is in force; an answer whose
     * evidence was cancelled is none. The time is the one since when somebody could have answered.
     */
    @Query(value = """
            with pair as (
                select c.id, c.decided_at, c.proceeding_intake_id as winner_id,
                    case when c.proceeding_intake_id = c.intake_id then c.candidate_intake_id else c.intake_id end as waiting_id,
                    coalesce(c.candidate_property_id, winner.result_property_id) as home_id
                from inventory_duplicate_cases c
                left join inventory_intakes winner on winner.id = c.proceeding_intake_id and winner.status = 'COMPLETED'
                where c.status = 'DECIDED' and c.outcome = 'SAME_ASSET'
            ), other_side as (
                select pair.id, pair.decided_at, pair.waiting_id, home.owner_id as user_id,
                    case when home.owner_id is null then (select max(o.party_id) from property_ownerships o
                        where o.property_id = home.id and o.relation_type = 'OWNER' and o.valid_from <= :today
                            and (o.valid_to is null or o.valid_to >= :today) having count(*) = 1) end as party_id,
                    pair.decided_at as known_at
                from pair join properties home on home.id = pair.home_id
                union all
                select pair.id, pair.decided_at, pair.waiting_id, goes.user_id, goes.party_id,
                    case when goes.party_id is null then goes.confirmed_at else (select min(seen.owner_check_at)
                        from inventory_owner_proofs seen where seen.intake_id = goes.intake_id and seen.party_id = goes.party_id
                            and seen.owner_check = 'DONE' and seen.cancelled_at is null) end
                from pair join inventory_owner_proofs goes on goes.intake_id = pair.winner_id
                    and goes.withdrawn_at is null and goes.voided_at is null
                where pair.home_id is null
            ), asked as (
                select other.id, min(case when said.answer is null
                    then greatest(other.decided_at, other.known_at, proof.owner_check_at) else proof.owner_check_at end) as since
                from other_side other
                join inventory_intakes waiting on waiting.id = other.waiting_id
                join inventory_owner_proofs proof on proof.intake_id = other.waiting_id and proof.owner_check = 'DONE'
                    and proof.cancelled_at is null
                left join lateral (select a.answer, a.target_party_id from inventory_case_owner_answers a
                    join inventory_owner_proofs about on about.id = a.waiting_proof_id and about.cancelled_at is null
                    where a.case_id = other.id
                        and a.waiting_user_id is not distinct from proof.user_id
                        and a.waiting_party_id is not distinct from proof.party_id
                        and a.other_user_id is not distinct from other.user_id
                        and a.other_party_id is not distinct from other.party_id
                    order by a.answered_at desc, a.id desc limit 1) said on true
                where other.known_at is not null and num_nonnulls(other.user_id, other.party_id) = 1
                    and num_nonnulls(other.party_id, proof.party_id) > 0
                    and (proof.user_id is distinct from other.user_id or proof.party_id is distinct from other.party_id)
                    and (said.answer is null and (proof.withdrawn_at is null or proof.withdrawn_at >= other.decided_at)
                            and (proof.voided_at is null or proof.voided_at >= other.decided_at)
                        or said.target_party_id is not null and proof.withdrawn_at is null and proof.voided_at is null
                            and waiting.status not in ('COMPLETED', 'ABANDONED'))
                group by other.id
            )
            select c.* from inventory_duplicate_cases c join asked on asked.id = c.id order by asked.since, c.id limit :limit
            """, nativeQuery = true)
    List<DuplicateCaseEntity> findAnswerDueCandidates(@Param("today") LocalDate today, @Param("limit") int limit);
}
