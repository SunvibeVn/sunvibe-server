package vn.sunvibe.auth.core.application.service.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.auth.core.application.exception.auth.SendingMailFailedException;
import vn.sunvibe.auth.core.application.service.staff.StaffNoticeChecks;
import vn.sunvibe.auth.core.application.shared.external.audit.AuditEventType;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.domain.model.auth.EmailNotification;
import vn.sunvibe.auth.core.domain.model.auth.StaffNoticeDetail;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** acquisition-owner-lead-queue-ui DS-19, DS-24b, DS-24c, DS-26: what of the staff notices leaves, when and to whom. */
@ExtendWith(OutputCaptureExtension.class)
class StaffNoticeSenderTest {

    /** 12:00 in Vietnam. */
    private static final Instant NOON = Instant.parse("2026-12-24T05:00:00Z");
    /** 21:00 in Vietnam. */
    private static final Instant NINE = Instant.parse("2026-12-24T14:00:00Z");
    private static final String CODE = "SV-7K3M-Q9TX";
    private static final StaffNoticeDetail DETAIL = StaffNoticeDetail.of(List.of(CODE));

    /** Does something before each mail: moves the clock, fails, or waits. */
    private static final class Mails extends RecordingEmailService {
        volatile Runnable before = () -> { };

        @Override
        public void sendStaffNotice(String to, StaffNoticeKind kind, StaffNoticeDetail detail) {
            before.run();
            super.sendStaffNotice(to, kind, detail);
        }
    }

    private final AtomicReference<Instant> now = new AtomicReference<>(NOON);
    private final InMemoryEmailNotificationRepository notifications = new InMemoryEmailNotificationRepository();
    private final InMemoryUserRepository users = new InMemoryUserRepository();
    private final Mails mails = new Mails();
    private final FakeMailGate gate = new FakeMailGate();
    private final RecordingAuditLog audit = new RecordingAuditLog();
    private final StaffNoticeSender sender = new StaffNoticeSender(notifications, mails, gate, new StaffNoticeChecks(users),
            new NoticeFailureRecorder(notifications, audit), new TransactionTemplate(new NoDatabaseTransactions()), now::get);
    private long ids;

    @Test
    void deliver_justBeforeNine_sends_atNineDropsNothingIsSent(CapturedOutput output) {
        String sale = account("sale@example.com", RoleName.SALE);
        now.set(NINE.minusSeconds(1));
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, now.get().minusSeconds(60));

        sender.deliver(false);

        assertEquals(1, mails.sent.size());
        assertEquals("sale@example.com", mails.sent.getFirst().to());
        assertEquals("1 " + CODE, mails.sent.getFirst().code());
        assertTrue(notifications.all().isEmpty(), "sent: the row is gone");
        assertEquals(gate.staffEntered, gate.left);

        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NINE.minus(Duration.ofMinutes(6)));
        now.set(NINE);
        sender.deliver(false);

        assertEquals(1, mails.sent.size(), "nothing leaves from 21:00");
        assertTrue(notifications.all().isEmpty(), "dropped");
        assertTrue(output.getOut().contains("auth.mail.staff-dropped reason=age count=1"), output.getOut());
    }

    @Test
    void deliver_beforeSeven_sendsNothing() {
        now.set(Instant.parse("2026-12-23T23:59:00Z"));
        written(account("sale@example.com", RoleName.SALE), StaffNoticeKind.LEAD_ASSIGNED, now.get().minusSeconds(30));

        sender.deliver(false);

        assertTrue(mails.sent.isEmpty());
        assertEquals(1, notifications.all().size(), "written by a server whose clock runs ahead: it goes at 07:00");
        assertEquals(0, gate.staffEntered);

        now.set(Instant.parse("2026-12-24T00:00:00Z"));
        sender.deliver(false);
        assertEquals(1, mails.sent.size());
    }

    @Test
    void deliver_batchCrossesNine_stops() {
        String sale = account("sale@example.com", RoleName.SALE);
        now.set(NINE.minusSeconds(10));
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, now.get().minusSeconds(60));
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, now.get().minusSeconds(50));
        mails.before = () -> now.set(NINE);

        sender.deliver(false);

        assertEquals(1, mails.sent.size(), "the second one would leave after 21:00");
        assertEquals(1, notifications.all().size());
    }

    @Test
    void deliver_olderThanFourHours_isDropped_alsoWithoutAShare(CapturedOutput output) {
        String sale = account("sale@example.com", RoleName.SALE);
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minus(Duration.ofHours(4)).minusSeconds(1));
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minus(Duration.ofHours(5)));
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minus(Duration.ofHours(4)));
        gate.staffShare = 0;

        sender.deliver(true);

        assertEquals(1, notifications.all().size(), "exactly four hours old stays");
        assertTrue(output.getOut().contains("auth.mail.staff-dropped reason=age count=2"), output.getOut());
    }

    @Test
    void deliver_shareUsedUp_rowsAreNotClaimed() {
        Instant written = NOON.minusSeconds(60);
        written(account("sale@example.com", RoleName.SALE), StaffNoticeKind.LEAD_ASSIGNED, written);
        gate.staffShare = 0;

        sender.deliver(false);

        assertTrue(mails.sent.isEmpty());
        assertEquals(written, notifications.all().getFirst().getNextAttemptAt());
    }

    @Test
    void deliver_shareUsedUp_logsOnceWhenARowWaits_notWithoutOne(CapturedOutput output) {
        gate.staffShare = 0;
        sender.deliver(false);
        assertFalse(output.getOut().contains("staff-held"), output.getOut());

        String sale = account("sale@example.com", RoleName.SALE);
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60));
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60));
        sender.deliver(false);

        assertEquals(1, output.getOut().split("auth.mail.staff-held", -1).length - 1);
        assertTrue(output.getOut().contains("auth.mail.staff-held reason=share waiting=2"), output.getOut());
    }

    @Test
    void deliver_shareEndsInsideABatch_theRestWaits(CapturedOutput output) {
        String sale = account("sale@example.com", RoleName.SALE);
        for (int i = 0; i < 3; i++) {
            written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60));
        }
        gate.staffShare = 1;
        sender.deliver(false);

        assertEquals(1, mails.sent.size());
        assertEquals(2, notifications.all().size());
        assertEquals(gate.staffEntered, gate.left, "the place of the refused one was given back");
        assertEquals(1, output.getOut().split("auth.mail.staff-held reason=share", -1).length - 1);
    }

    @Test
    void deliver_noSecondPlace_endsTheBatch_logsPlace(CapturedOutput output) {
        String sale = account("sale@example.com", RoleName.SALE);
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60));
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(50));
        gate.noSecondPlace = true;

        sender.deliver(false);

        assertTrue(mails.sent.isEmpty());
        assertEquals(0, gate.left, "no place was taken, so none is given back");
        assertEquals(0, gate.staffCharged);
        assertEquals(2, notifications.all().size());
        assertTrue(notifications.all().stream().allMatch(n -> n.getAttempts() == 0), "no failed try");
        assertEquals(1, output.getOut().split("auth.mail.staff-held", -1).length - 1);
        assertTrue(output.getOut().contains("auth.mail.staff-held reason=place"), output.getOut());
    }

    /** The next run takes up the assigned leads again before the older unassigned one. */
    @Test
    void deliver_shareEndsInsideABatch_nextRunKeepsTheOrder() {
        String leader = account("leader@example.com", RoleName.SALE_LEADER);
        for (int i = 0; i < 6; i++) {
            written(leader, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60 - i));
        }
        written(leader, StaffNoticeKind.LEAD_UNASSIGNED, NOON.minusSeconds(600));
        gate.staffShare = 1;
        sender.deliver(false);

        now.set(NOON.plusSeconds(60));
        gate.staffShare = 5;
        sender.deliver(false);

        assertEquals(Set.of("LEAD_ASSIGNED"),
                Set.copyOf(mails.sent.stream().map(RecordingEmailService.Mail::kind).toList()));
        assertTrue(notifications.all().stream().allMatch(n -> n.getAttempts() == 0), "no failed try");
    }

    @Test
    void deliver_noSecondPlace_nextRunKeepsTheOrder() {
        String leader = account("leader@example.com", RoleName.SALE_LEADER);
        for (int i = 0; i < 6; i++) {
            written(leader, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60 - i));
        }
        written(leader, StaffNoticeKind.LEAD_UNASSIGNED, NOON.minusSeconds(600));
        gate.noSecondPlace = true;
        sender.deliver(false);

        now.set(NOON.plusSeconds(60));
        gate.noSecondPlace = false;
        sender.deliver(false);

        assertEquals(Set.of("LEAD_ASSIGNED"),
                Set.copyOf(mails.sent.stream().map(RecordingEmailService.Mail::kind).toList()));
        assertTrue(notifications.all().stream().allMatch(n -> n.getAttempts() == 0), "no failed try");
    }

    @Test
    void deliver_othersWaiting_sendsNoStaffNotice() {
        Instant written = NOON.minusSeconds(60);
        written(account("sale@example.com", RoleName.SALE), StaffNoticeKind.LEAD_ASSIGNED, written);

        sender.deliver(true);

        assertTrue(mails.sent.isEmpty());
        assertEquals(written, notifications.all().getFirst().getNextAttemptAt(), "not claimed");
    }

    @Test
    void deliver_sevenRows_sendsFive_inKindOrder() {
        String leader = account("leader@example.com", RoleName.SALE_LEADER);
        written(leader, StaffNoticeKind.LEAD_UNASSIGNED, NOON.minusSeconds(700));
        written(leader, StaffNoticeKind.LEAD_UNASSIGNED, NOON.minusSeconds(600));
        written(leader, StaffNoticeKind.LEAD_UNASSIGNED, NOON.minusSeconds(500));
        written(leader, StaffNoticeKind.SURVEY_REVIEW_WAITING, NOON.minusSeconds(400));
        written(leader, StaffNoticeKind.SURVEY_REVIEW_WAITING, NOON.minusSeconds(300));
        written(leader, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(200));
        written(leader, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(100));

        sender.deliver(false);

        assertEquals(List.of("LEAD_ASSIGNED", "LEAD_ASSIGNED", "SURVEY_REVIEW_WAITING", "SURVEY_REVIEW_WAITING",
                "LEAD_UNASSIGNED"), mails.sent.stream().map(RecordingEmailService.Mail::kind).toList());
        assertEquals(List.of(NOON.minusSeconds(600), NOON.minusSeconds(500)),
                notifications.all().stream().map(EmailNotification::getCreatedAt).toList());
    }

    @Test
    void deliver_whileABatchIsSent_startsNoSecond() throws Exception {
        String sale = account("sale@example.com", RoleName.SALE);
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60));
        CountDownLatch sending = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        mails.before = () -> {
            sending.countDown();
            awaitQuietly(release);
        };
        Thread first = new Thread(() -> sender.deliver(false));
        first.start();
        assertTrue(sending.await(10, TimeUnit.SECONDS));
        mails.before = () -> { };
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(30));

        sender.deliver(false);

        assertTrue(mails.sent.isEmpty(), "the second call sends nothing while the first batch is on its way");
        release.countDown();
        first.join(10_000);
        assertEquals(1, mails.sent.size());

        sender.deliver(false);
        assertEquals(2, mails.sent.size(), "the first batch is over");
    }

    @Test
    void deliver_lockedOrRoleLostOrNoAddress_isDropped_newAddress_getsIt() {
        String locked = account("locked@example.com", RoleName.SALE);
        String former = account("former@example.com", RoleName.SALE);
        String unverified = account("unverified@example.com", RoleName.SALE);
        String moved = account("before@example.com", RoleName.SALE);
        for (String person : List.of(locked, former, unverified, moved)) {
            written(person, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60));
        }
        user(locked).setUserStatus(UserStatus.LOCK);
        user(former).setUserRoles(new HashSet<>(Set.of("LISTING_REVIEWER")));
        user(unverified).setEmailVerifiedAt(null);
        user(moved).setEmail(Email.create("after@example.com"));

        sender.deliver(false);

        assertEquals(List.of("after@example.com"), mails.sent.stream().map(RecordingEmailService.Mail::to).toList());
        assertTrue(notifications.all().isEmpty());
        assertEquals(1, gate.staffCharged, "a dropped notice costs nothing");
        assertTrue(audit.events.isEmpty(), "dropped, not failed");
    }

    @Test
    void deliver_unreadableDetail_isDropped_othersGoOn() {
        String sale = account("sale@example.com", RoleName.SALE);
        notifications.save(EmailNotification.load(++ids, sale, "LEAD_ASSIGNED", "sale@example.com",
                NOON.minusSeconds(90), 0, NOON.minusSeconds(90), null));
        written(sale, StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60));

        sender.deliver(false);

        assertEquals(1, mails.sent.size());
        assertTrue(notifications.all().isEmpty());
    }

    @Test
    void deliver_failedTry_keepsTheDetail() {
        written(account("sale@example.com", RoleName.SALE), StaffNoticeKind.LEAD_ASSIGNED, NOON.minusSeconds(60));
        mails.before = StaffNoticeSenderTest::mailServerDown;

        sender.deliver(false);

        EmailNotification row = notifications.all().getFirst();
        assertEquals(1, row.getAttempts());
        assertEquals(NOON.plusSeconds(60), row.getNextAttemptAt());
        assertEquals("1 " + CODE, row.getDetail());
        assertEquals(gate.staffEntered, gate.left);
    }

    @Test
    void deliver_givenUp_noCodeInLogAndAudit(CapturedOutput output) {
        now.set(NINE.minusSeconds(30));
        written(account("sale@example.com", RoleName.SALE), StaffNoticeKind.LEAD_ASSIGNED, now.get().minusSeconds(60));
        mails.before = StaffNoticeSenderTest::mailServerDown;

        sender.deliver(false);

        assertTrue(notifications.all().isEmpty(), "the next try would come after 21:00");
        assertEquals(List.of(AuditEventType.EMAIL_NOTICE_FAILED), audit.types());
        assertFalse(audit.last().toString().contains("SV-"), audit.last().toString());
        assertTrue(output.getOut().contains("auth.mail.notice-given-up"), output.getOut());
        assertFalse(output.getAll().contains(CODE), output.getAll());
        assertFalse(output.getAll().contains("sale@example.com"), output.getAll());
    }

    private static void mailServerDown() {
        throw new SendingMailFailedException("down");
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void written(String userId, StaffNoticeKind kind, Instant at) {
        notifications.save(EmailNotification.staffNotice(++ids, userId, kind.name(), "written@example.com", DETAIL, at));
    }

    private AppUser user(String userId) {
        return users.findById(UserId.from(userId)).orElseThrow();
    }

    private String account(String address, RoleName role) {
        String id = "01STAFF" + ++ids;
        AppUser user = AuthTestUsers.withPhone(UserId.from(id), "Staff " + ids, String.format("09%08d", ids),
                Email.create(address), Password.from("hash"), ProfileImage.create(null), null,
                new HashSet<>(Set.of(role.name())), Instant.parse("2026-01-01T00:00:00Z"));
        user.setEmailKey(address);
        user.setEmailVerifiedAt(Instant.parse("2026-01-01T00:00:00Z"));
        user.setUserStatus(UserStatus.ACTIVE);
        users.with(user);
        return id;
    }
}
