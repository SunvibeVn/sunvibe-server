package vn.sunvibe.auth.core.application.service.auth;

import lombok.RequiredArgsConstructor;
import lombok.extern.log4j.Log4j2;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.shared.external.audit.AuditEventType;
import vn.sunvibe.auth.core.application.shared.external.audit.AuditLogPort;
import vn.sunvibe.auth.core.application.shared.external.audit.AuthAuditEvent;
import vn.sunvibe.auth.core.domain.model.auth.EmailNotification;
import vn.sunvibe.auth.core.domain.repository.auth.EmailNotificationRepository;

import java.time.Instant;

/**
 * What becomes of a notice that could not be handed over: a later try, or the end with a log line and an audit event.
 * Neither names its address or its codes (acquisition-owner-lead-queue-ui DS-25).
 */
@Log4j2
@Component
@RequiredArgsConstructor
class NoticeFailureRecorder {

    private final EmailNotificationRepository notifications;
    private final AuditLogPort auditLog;

    /** Counts the failed try and keeps the notice for the next one, or gives it up after the last. */
    void failed(EmailNotification notification, Instant now) {
        if (notification.registerFailure(now)) {
            notifications.save(notification);
            return;
        }
        giveUp(notification);
    }

    /** Ends the notice; its row, with the address, is deleted. */
    void giveUp(EmailNotification notification) {
        log.warn("auth.mail.notice-given-up user={}", notification.getUserId());
        auditLog.record(AuthAuditEvent.of(AuditEventType.EMAIL_NOTICE_FAILED, notification.getUserId(), null,
                "attempts=" + notification.getAttempts()));
        notifications.delete(notification.getId());
    }
}
