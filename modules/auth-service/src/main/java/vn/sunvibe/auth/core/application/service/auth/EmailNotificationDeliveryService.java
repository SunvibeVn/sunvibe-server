package vn.sunvibe.auth.core.application.service.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.auth.core.application.exception.auth.SendingMailFailedException;
import vn.sunvibe.auth.core.application.usecase.auth.EmailNotificationDeliveryUseCase;
import vn.sunvibe.auth.core.application.usecase.role.OwnerNoticeKind;
import vn.sunvibe.auth.core.application.shared.external.email.EmailServicePort;
import vn.sunvibe.auth.core.application.shared.external.email.MailSendGatePort;
import vn.sunvibe.auth.core.domain.model.auth.EmailNotification;
import vn.sunvibe.auth.core.domain.repository.auth.EmailNotificationRepository;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

/**
 * A claimed notice moves {@value #CLAIM_MINUTES} minutes ahead and the claim commits before the first send, so no
 * connection waits on SMTP and a worker that dies leaves its rows for a later run. A refusal of the mail gate is no
 * failed attempt: the claim alone brings the notice back. A kind that this version does not know, written by a later one, is
 * given up without a place or a mail of the budget. The notices of new work for staff come last, and only when no more
 * of the other mail may wait (acquisition-owner-lead-queue-ui DS-D15).
 */
@Service
@RequiredArgsConstructor
public class EmailNotificationDeliveryService implements EmailNotificationDeliveryUseCase {

    static final int BATCH_SIZE = 20;
    private static final int CLAIM_MINUTES = 5;

    private final EmailNotificationRepository notifications;
    private final EmailServicePort emailService;
    private final MailSendGatePort mailGate;
    private final NoticeFailureRecorder failures;
    private final StaffNoticeSender staffNotices;
    private final TransactionTemplate transaction;

    @Override
    public void deliverDue() {
        Instant now = AppClock.currentUTC();
        List<EmailNotification> claimed = transaction.execute(status ->
                notifications.claimDue(now, BATCH_SIZE, now.plus(Duration.ofMinutes(CLAIM_MINUTES))));
        if (claimed != null) {
            claimed.forEach(this::deliver);
            staffNotices.deliver(claimed.size() == BATCH_SIZE);
        }
    }

    private void deliver(EmailNotification notification) {
        if (!isKnown(notification.getKind())) {
            failures.giveUp(notification);
            return;
        }
        if (!mailGate.tryEnter()) {
            return;
        }
        try {
            if (!mailGate.tryCharge()) {
                return;
            }
            send(notification);
            notifications.delete(notification.getId());
        } catch (SendingMailFailedException e) {
            failures.failed(notification, AppClock.currentUTC());
        } finally {
            mailGate.leave();
        }
    }

    private static boolean isKnown(String kind) {
        return EmailNotification.KIND_EMAIL_CHANGED.equals(kind)
                || Stream.of(OwnerNoticeKind.values()).anyMatch(known -> known.name().equals(kind));
    }

    private void send(EmailNotification notification) {
        if (EmailNotification.KIND_EMAIL_CHANGED.equals(notification.getKind())) {
            emailService.sendEmailChangedNotice(notification.getDestination());
        } else {
            emailService.sendOwnerNotice(notification.getDestination(), notification.getKind(),
                    notification.getCreatedAt());
        }
    }
}
