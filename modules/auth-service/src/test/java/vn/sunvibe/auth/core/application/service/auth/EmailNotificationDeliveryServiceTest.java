package vn.sunvibe.auth.core.application.service.auth;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.auth.core.application.exception.auth.SendingMailFailedException;
import vn.sunvibe.auth.core.application.service.staff.StaffNoticeChecks;
import vn.sunvibe.auth.core.application.shared.external.audit.AuditEventType;
import vn.sunvibe.auth.core.application.usecase.role.OwnerNoticeKind;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.domain.model.auth.EmailNotification;
import vn.sunvibe.auth.core.domain.model.auth.StaffNoticeDetail;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.model.user.vo.Email;
import vn.sunvibe.auth.core.domain.model.user.vo.Password;
import vn.sunvibe.auth.core.domain.model.user.vo.ProfileImage;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.testsupport.AuthTestUsers;
import vn.sunvibe.auth.core.testsupport.FakeMailGate;
import vn.sunvibe.auth.core.testsupport.InMemoryEmailNotificationRepository;
import vn.sunvibe.auth.core.testsupport.InMemoryUserRepository;
import vn.sunvibe.auth.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.auth.core.testsupport.RecordingAuditLog;
import vn.sunvibe.auth.core.testsupport.RecordingEmailService;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

/** auth-email-access spec 5.6, S-25: the notice is kept until it is sent or given up, and then the address is gone. */
class EmailNotificationDeliveryServiceTest {

    private static final String OLD_ADDRESS = "old@example.com";

    /** A sender that fails while told to, as a mail server that is down. */
    private static final class FailingEmail extends RecordingEmailService {
        boolean down;

        @Override
        public void sendEmailChangedNotice(String to) {
            if (down) {
                throw new SendingMailFailedException("down");
            }
            super.sendEmailChangedNotice(to);
        }

        @Override
        public void sendStaffNotice(String to, StaffNoticeKind kind, StaffNoticeDetail detail) {
            throw new SendingMailFailedException("down");
        }
    }

    private final InMemoryEmailNotificationRepository notifications = new InMemoryEmailNotificationRepository();
    private final FailingEmail email = new FailingEmail();
    private final FakeMailGate gate = new FakeMailGate();
    private final RecordingAuditLog audit = new RecordingAuditLog();
    private final InMemoryUserRepository users = new InMemoryUserRepository();
    private final TransactionTemplate transaction = new TransactionTemplate(new NoDatabaseTransactions());
    private final NoticeFailureRecorder failures = new NoticeFailureRecorder(notifications, audit);
    /** The staff notices of this test live at noon in Vietnam, whenever it runs. */
    private final Instant noon = Instant.parse("2026-12-24T05:00:00Z");
    private final EmailNotificationDeliveryService service = new EmailNotificationDeliveryService(notifications, email, gate,
            failures, new StaffNoticeSender(notifications, email, gate, new StaffNoticeChecks(users), failures, transaction,
            () -> noon), transaction);

    private void aNotice() {
        notifications.save(EmailNotification.emailChanged(1L, "user-1", OLD_ADDRESS, Instant.now().minusSeconds(1)));
    }

    /** property-create intake A-12: an owner notice goes out as its own kind, never as an email-changed notice. */
    @Test
    void notice_ownerKind_sentAsThatKind_rowDeleted() {
        notifications.save(EmailNotification.ownerNotice(2L, "user-2", "OWNER_WITHDRAWN", "owner@example.com",
                Instant.now().minusSeconds(1)));

        service.deliverDue();

        assertEquals("owner@example.com", email.ofKind("OWNER_WITHDRAWN").getFirst().to());
        assertTrue(email.ofKind("EMAIL_CHANGED").isEmpty());
        assertTrue(notifications.all().isEmpty());
    }

    @Test
    void notice_rowDeleted_afterSendAndGiveUp() {
        aNotice();

        service.deliverDue();

        assertEquals(OLD_ADDRESS, email.ofKind("EMAIL_CHANGED").getFirst().to());
        assertTrue(notifications.all().isEmpty(), "sent: the address is not kept");
        assertEquals(gate.entered, gate.left);

        aNotice();
        email.down = true;
        for (int attempt = 0; attempt < 6; attempt++) {
            service.deliverDue();
            notifications.makeDue(Instant.now().minusSeconds(1));
        }

        assertTrue(notifications.all().isEmpty(), "given up: the address is not kept");
    }

    @Test
    void notice_senderFails_bindingKept_retries_thenGivesUp() {
        aNotice();
        email.down = true;

        for (int failure = 1; failure <= 5; failure++) {
            service.deliverDue();
            assertEquals(failure, notifications.all().getFirst().getAttempts());
            assertTrue(notifications.all().getFirst().getNextAttemptAt().isAfter(Instant.now()), "waits for its retry");
            notifications.makeDue(Instant.now().minusSeconds(1));
        }

        service.deliverDue();

        assertTrue(notifications.all().isEmpty(), "given up: the row is deleted, so the address is not kept");
        assertEquals(java.util.List.of(AuditEventType.EMAIL_NOTICE_FAILED), audit.types());
    }

    @Test
    void notice_retrySchedule_isOneFiveThirtyMinutesThenHours() {
        Instant now = Instant.now();
        EmailNotification notice = EmailNotification.emailChanged(1L, "user-1", OLD_ADDRESS, now);

        for (Duration wait : java.util.List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30),
                Duration.ofHours(2), Duration.ofHours(6))) {
            assertTrue(notice.registerFailure(now));
            assertEquals(now.plus(wait), notice.getNextAttemptAt());
        }

        assertFalse(notice.registerFailure(now));
    }

    @Test
    void notice_gateRefused_keepsAttempt() {
        aNotice();
        gate.full = true;

        service.deliverDue();

        assertEquals(0, notifications.all().getFirst().getAttempts());
        assertTrue(email.sent.isEmpty());
        assertEquals(0, gate.left, "no place was taken");
    }

    @Test
    void notice_overBudget_keepsAttempt() {
        aNotice();
        gate.overBudget = true;

        service.deliverDue();

        assertEquals(0, notifications.all().getFirst().getAttempts());
        assertTrue(email.sent.isEmpty());
        assertEquals(gate.entered, gate.left);
    }

    @Test
    void notice_notDueYet_waits() {
        notifications.save(EmailNotification.load(1L, "user-1", EmailNotification.KIND_EMAIL_CHANGED, OLD_ADDRESS,
                Instant.now(), 1, Instant.now().plus(Duration.ofMinutes(5)), null));

        service.deliverDue();

        assertTrue(email.sent.isEmpty());
    }

    /** acquisition-owner-lead-queue-ui DS-26: a row this version does not know stops nothing and costs no mail. */
    @Test
    void notice_unknownKind_isGivenUp_othersGoOn() {
        notifications.save(EmailNotification.load(5L, "user-5", "KIND_OF_A_LATER_VERSION", "later@example.com",
                Instant.now().minusSeconds(60), 0, Instant.now().minusSeconds(60), null));
        aNotice();

        service.deliverDue();

        assertEquals(1, email.sent.size());
        assertEquals(OLD_ADDRESS, email.sent.getFirst().to());
        assertTrue(notifications.all().isEmpty());
        assertEquals(1, gate.charged, "the unknown one was not charged");
        assertEquals(java.util.List.of(AuditEventType.EMAIL_NOTICE_FAILED), audit.types());
    }

    /** Every kind of an owner notice is one the queue knows. */
    @Test
    void notice_everyOwnerKind_isSent() {
        long id = 10;
        for (OwnerNoticeKind kind : OwnerNoticeKind.values()) {
            notifications.save(EmailNotification.ownerNotice(id++, "user-2", kind.name(), "owner@example.com",
                    Instant.now().minusSeconds(1)));
        }

        service.deliverDue();

        assertEquals(OwnerNoticeKind.values().length, email.sent.size());
        assertTrue(audit.events.isEmpty());
    }

    @Test
    void notice_staffMailFails_otherMailsGoOn() {
        AppUser sale = AuthTestUsers.withPhone(UserId.from("user-3"), "Sale", "0900000003", Email.create("sale@example.com"),
                Password.from("hash"), ProfileImage.create(null), null, new java.util.HashSet<>(java.util.Set.of("SALE")), noon);
        sale.setEmailKey("sale@example.com");
        sale.setEmailVerifiedAt(noon);
        sale.setUserStatus(UserStatus.ACTIVE);
        users.with(sale);
        notifications.save(EmailNotification.staffNotice(3L, "user-3", "LEAD_ASSIGNED", "sale@example.com",
                StaffNoticeDetail.of(java.util.List.of("SV-7K3M-Q9TX")), noon.minusSeconds(60)));
        aNotice();

        service.deliverDue();

        assertEquals(OLD_ADDRESS, email.ofKind("EMAIL_CHANGED").getFirst().to());
        assertEquals(1, notifications.all().size(), "the staff notice waits for its next try");
        assertEquals(1, notifications.all().getFirst().getAttempts());
        assertEquals(noon.plusSeconds(60), notifications.all().getFirst().getNextAttemptAt());
    }

    /** acquisition-owner-lead-queue-ui DS-24b: a full batch of other mail means that more of it may wait. */
    @Test
    void notice_fullBatchOfOtherMail_staffNoticesWait() {
        for (long id = 100; id < 100 + EmailNotificationDeliveryService.BATCH_SIZE; id++) {
            notifications.save(EmailNotification.emailChanged(id, "user-1", OLD_ADDRESS, Instant.now().minusSeconds(1)));
        }
        notifications.save(EmailNotification.staffNotice(3L, "user-3", "LEAD_ASSIGNED", "sale@example.com",
                StaffNoticeDetail.of(java.util.List.of("SV-7K3M-Q9TX")), noon.minusSeconds(60)));

        service.deliverDue();

        assertEquals(noon.minusSeconds(60), notifications.all().getFirst().getNextAttemptAt(), "not claimed");
        assertEquals(1, notifications.all().size());
    }
}
