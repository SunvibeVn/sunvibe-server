package vn.sunvibe.auth.core.application.service.auth;

import lombok.extern.log4j.Log4j2;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.auth.core.application.exception.auth.SendingMailFailedException;
import vn.sunvibe.auth.core.application.service.staff.StaffNoticeChecks;
import vn.sunvibe.auth.core.application.shared.external.email.EmailServicePort;
import vn.sunvibe.auth.core.application.shared.external.email.MailSendGatePort;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.domain.model.auth.EmailNotification;
import vn.sunvibe.auth.core.domain.model.auth.StaffNoticeDetail;
import vn.sunvibe.auth.core.domain.policy.notice.StaffNoticePolicy;
import vn.sunvibe.auth.core.domain.repository.auth.EmailNotificationRepository;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Sends the notices of new work in the hours, the share and the order of acquisition-owner-lead-queue-ui DS-D11 and
 * DS-D15. Other mail goes first: a call that hears of more of it only clears old rows. One batch at a time in a server.
 * What does not fit waits and is dropped once it is too old; the lead list shows the work all the same.
 */
@Log4j2
@Component
class StaffNoticeSender {

    static final int BATCH_SIZE = 5;
    private static final Duration CLAIM_TIME = Duration.ofMinutes(5);

    private final EmailNotificationRepository notifications;
    private final EmailServicePort emailService;
    private final MailSendGatePort mailGate;
    private final StaffNoticeChecks checks;
    private final NoticeFailureRecorder failures;
    private final TransactionTemplate transaction;
    private final Supplier<Instant> clock;
    private final AtomicBoolean sending = new AtomicBoolean();

    @Autowired
    StaffNoticeSender(EmailNotificationRepository notifications, EmailServicePort emailService, MailSendGatePort mailGate,
                      StaffNoticeChecks checks, NoticeFailureRecorder failures, TransactionTemplate transaction) {
        this(notifications, emailService, mailGate, checks, failures, transaction, AppClock::currentUTC);
    }

    StaffNoticeSender(EmailNotificationRepository notifications, EmailServicePort emailService, MailSendGatePort mailGate,
                      StaffNoticeChecks checks, NoticeFailureRecorder failures, TransactionTemplate transaction,
                      Supplier<Instant> clock) {
        this.notifications = notifications;
        this.emailService = emailService;
        this.mailGate = mailGate;
        this.checks = checks;
        this.failures = failures;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** @param othersWaiting whether more of the other mail may be due */
    void deliver(boolean othersWaiting) {
        Instant now = clock.get();
        dropOld(now);
        if (othersWaiting || !StaffNoticePolicy.mayLeaveAt(now) || !sending.compareAndSet(false, true)) {
            return;
        }
        try {
            if (mailGate.staffShareLeft()) {
                sendBatch(now);
            } else {
                int waiting = notifications.countDueStaff(now);
                if (waiting > 0) {
                    log.warn("auth.mail.staff-held reason=share waiting={}", waiting);
                }
            }
        } finally {
            sending.set(false);
        }
    }

    private void dropOld(Instant now) {
        Integer dropped = transaction.execute(status ->
                notifications.deleteStaffWrittenBefore(StaffNoticePolicy.dropBefore(now)));
        if (dropped != null && dropped > 0) {
            log.warn("auth.mail.staff-dropped reason=age count={}", dropped);
        }
    }

    private void sendBatch(Instant now) {
        // as PostgreSQL stores it: the release compares it
        Instant claimedUntil = now.plus(CLAIM_TIME).truncatedTo(ChronoUnit.MICROS);
        List<EmailNotification> claimed = transaction.execute(status ->
                notifications.claimDueStaff(now, BATCH_SIZE, claimedUntil));
        if (claimed == null) {
            return;
        }
        for (int i = 0; i < claimed.size(); i++) {
            if (!StaffNoticePolicy.mayLeaveAt(clock.get()) || !deliver(claimed.get(i))) {
                List<Long> untried = claimed.subList(i, claimed.size()).stream().map(EmailNotification::getId).toList();
                // due again at once, or the next run would send a later kind before them
                transaction.executeWithoutResult(status -> notifications.releaseStaff(untried, claimedUntil, now));
                return;
            }
        }
    }

    /** @return false when the rest of the batch has to wait too */
    private boolean deliver(EmailNotification notification) {
        StaffNoticeKind kind = StaffNoticeKind.valueOf(notification.getKind());
        Optional<StaffNoticeDetail> detail = StaffNoticeDetail.parse(notification.getDetail());
        if (detail.isEmpty()) {
            return drop(notification, "detail");
        }
        Optional<String> address = transaction.execute(status -> checks.addressFor(notification.getUserId(), kind));
        if (address == null || address.isEmpty()) {
            return drop(notification, "account");
        }
        if (!mailGate.tryEnterStaff()) {
            log.warn("auth.mail.staff-held reason=place");
            return false;
        }
        try {
            if (!mailGate.tryChargeStaff()) {
                log.warn("auth.mail.staff-held reason=share");
                return false;
            }
            emailService.sendStaffNotice(address.get(), kind, detail.get());
            notifications.delete(notification.getId());
        } catch (SendingMailFailedException e) {
            failures.failed(notification, clock.get());
        } finally {
            mailGate.leave();
        }
        return true;
    }

    private boolean drop(EmailNotification notification, String reason) {
        notifications.delete(notification.getId());
        log.warn("auth.mail.staff-dropped reason={} count=1", reason);
        return true;
    }
}
