package vn.sunvibe.auth.core.infrastructure.persistence.adapter.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.auth.core.domain.model.auth.EmailNotification;
import vn.sunvibe.auth.core.domain.repository.auth.EmailNotificationRepository;
import vn.sunvibe.auth.core.infrastructure.persistence.entity.auth.EmailNotificationEntity;
import vn.sunvibe.auth.core.infrastructure.persistence.repository.auth.EmailNotificationJpaRepository;

import java.time.Instant;
import java.util.List;

/**
 * JPA implementation of {@link EmailNotificationRepository}.
 */
@Service
@RequiredArgsConstructor
public class EmailNotificationRepositoryAdapter implements EmailNotificationRepository {

    private final EmailNotificationJpaRepository jpaRepository;

    @Override
    public void save(EmailNotification notification) {
        EmailNotificationEntity entity = new EmailNotificationEntity();
        entity.setId(notification.getId());
        entity.setUserId(notification.getUserId());
        entity.setKind(notification.getKind());
        entity.setDestination(notification.getDestination());
        entity.setCreatedAt(notification.getCreatedAt());
        entity.setAttempts(notification.getAttempts());
        entity.setNextAttemptAt(notification.getNextAttemptAt());
        entity.setDetail(notification.getDetail());
        jpaRepository.save(entity);
    }

    @Override
    public List<EmailNotification> claimDue(Instant now, int limit, Instant claimedUntil) {
        return claim(jpaRepository.findDueForClaim(now, limit), claimedUntil);
    }

    @Override
    public List<EmailNotification> claimDueStaff(Instant now, int limit, Instant claimedUntil) {
        return claim(jpaRepository.findDueStaffForClaim(now, limit), claimedUntil);
    }

    @Override
    public void releaseStaff(List<Long> ids, Instant claimedUntil, Instant dueAt) {
        jpaRepository.releaseStaff(ids, claimedUntil, dueAt);
    }

    @Override
    public int deleteStaffWrittenBefore(Instant cutoff) {
        return jpaRepository.deleteStaffWrittenBefore(cutoff);
    }

    @Override
    public int countDueStaff(Instant now) {
        return jpaRepository.countDueStaff(now);
    }

    private static List<EmailNotification> claim(List<EmailNotificationEntity> locked, Instant claimedUntil) {
        return locked.stream().map(entity -> {
            entity.setNextAttemptAt(claimedUntil);
            return toDomain(entity);
        }).toList();
    }

    @Override
    public void delete(Long id) {
        jpaRepository.deleteById(id);
    }

    private static EmailNotification toDomain(EmailNotificationEntity e) {
        return EmailNotification.load(e.getId(), e.getUserId(), e.getKind(), e.getDestination(), e.getCreatedAt(),
                e.getAttempts(), e.getNextAttemptAt(), e.getDetail());
    }
}
