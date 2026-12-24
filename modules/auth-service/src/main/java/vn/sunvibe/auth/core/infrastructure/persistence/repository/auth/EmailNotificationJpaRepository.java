package vn.sunvibe.auth.core.infrastructure.persistence.repository.auth;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import vn.sunvibe.auth.core.infrastructure.persistence.entity.auth.EmailNotificationEntity;

import java.time.Instant;
import java.util.List;

/**
 * Spring Data access to {@link EmailNotificationEntity}.
 */
public interface EmailNotificationJpaRepository extends JpaRepository<EmailNotificationEntity, Long> {

    /** The names of {@code StaffNoticeKind}: the notices of new work, which have a claim and a share of their own. */
    String STAFF_KINDS = "('LEAD_ASSIGNED', 'SURVEY_REVIEW_WAITING', 'LEAD_UNASSIGNED')";

    /** Named, so a column added later does not change the type of the result under a running server. */
    String COLUMNS = "id, user_id, kind, destination, created_at, attempts, next_attempt_at, detail";

    /** The condition sits on the locked row itself, so a row another worker just moved is not claimed again (SV-093). */
    @Query(value = "select " + COLUMNS + " from auth_email_notifications where next_attempt_at <= :now"
            + " and kind not in " + STAFF_KINDS + " order by next_attempt_at limit :limit for update skip locked", nativeQuery = true)
    List<EmailNotificationEntity> findDueForClaim(@Param("now") Instant now, @Param("limit") int limit);

    /** The same for the staff notices, by kind in their order, then by age (acquisition-owner-lead-queue-ui DS-D15). */
    @Query(value = "select " + COLUMNS + " from auth_email_notifications where next_attempt_at <= :now and kind in " + STAFF_KINDS
            + " order by case kind when 'LEAD_ASSIGNED' then 1 when 'SURVEY_REVIEW_WAITING' then 2 else 3 end,"
            + " created_at, id limit :limit for update skip locked", nativeQuery = true)
    List<EmailNotificationEntity> findDueStaffForClaim(@Param("now") Instant now, @Param("limit") int limit);

    /** Only rows still at the time of that claim: another worker may have claimed a row since. */
    @Modifying
    @Query(value = "update auth_email_notifications set next_attempt_at = :dueAt where id in (:ids)"
            + " and next_attempt_at = :claimedUntil and kind in " + STAFF_KINDS, nativeQuery = true)
    int releaseStaff(@Param("ids") List<Long> ids, @Param("claimedUntil") Instant claimedUntil,
                     @Param("dueAt") Instant dueAt);

    @Modifying
    @Query(value = "delete from auth_email_notifications where created_at < :cutoff and kind in " + STAFF_KINDS,
            nativeQuery = true)
    int deleteStaffWrittenBefore(@Param("cutoff") Instant cutoff);

    @Query(value = "select count(*) from auth_email_notifications where next_attempt_at <= :now and kind in "
            + STAFF_KINDS, nativeQuery = true)
    int countDueStaff(@Param("now") Instant now);

}
