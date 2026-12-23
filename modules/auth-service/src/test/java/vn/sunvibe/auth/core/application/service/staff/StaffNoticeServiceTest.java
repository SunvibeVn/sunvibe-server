package vn.sunvibe.auth.core.application.service.staff;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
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
import vn.sunvibe.auth.core.testsupport.InMemoryEmailNotificationRepository;
import vn.sunvibe.auth.core.testsupport.InMemoryUserRepository;

import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** acquisition-owner-lead-queue-ui DS-15, DS-16, DS-23, DS-25: who gets a notice of new work, and what may stand in it. */
@ExtendWith(OutputCaptureExtension.class)
class StaffNoticeServiceTest {

    private static final Instant CREATED = Instant.parse("2026-01-01T00:00:00Z");
    private static final String CODE = "SV-7K3M-Q9TX";

    private final InMemoryUserRepository users = new InMemoryUserRepository();
    private final InMemoryEmailNotificationRepository notifications = new InMemoryEmailNotificationRepository();
    private final AtomicLong ids = new AtomicLong();
    private final StaffNoticeService service = new StaffNoticeService(users, new StaffNoticeChecks(users), notifications,
            ids::incrementAndGet);
    private int accountCounter;

    @Test
    void notify_eachKind_onlyForItsRoles() {
        Map<StaffNoticeKind, Set<RoleName>> expected = new EnumMap<>(StaffNoticeKind.class);
        expected.put(StaffNoticeKind.LEAD_ASSIGNED, Set.of(RoleName.SALE, RoleName.SALE_LEADER, RoleName.SALES_MANAGER));
        expected.put(StaffNoticeKind.SURVEY_REVIEW_WAITING, Set.of(RoleName.SALE_LEADER, RoleName.SALES_MANAGER));
        expected.put(StaffNoticeKind.LEAD_UNASSIGNED, Set.of(RoleName.SALE_LEADER, RoleName.SALES_MANAGER));

        for (StaffNoticeKind kind : StaffNoticeKind.values()) {
            for (RoleName role : RoleName.values()) {
                String account = account(UserStatus.ACTIVE, role);
                assertEquals(expected.get(kind).contains(role), service.notifyStaff(account, kind, List.of(CODE)),
                        kind + " for " + role);
            }
            assertFalse(service.notifyStaff(account(UserStatus.ACTIVE), kind, List.of(CODE)), kind + " without a role");
        }
        assertEquals(7, notifications.all().size());
    }

    @Test
    void notify_noVerifiedAddress_orLocked_orUnknown_orMalformedId_isFalseWithoutAThrow() {
        String unverified = account(UserStatus.ACTIVE, RoleName.SALE);
        user(unverified).setEmailVerifiedAt(null);
        String deleted = account(UserStatus.ACTIVE, RoleName.SALE);
        user(deleted).setUserStatus(UserStatus.DELETED);

        for (String userId : Arrays.asList(unverified, deleted, account(UserStatus.LOCK, RoleName.SALE),
                account(UserStatus.TERMINATED, RoleName.SALE), "01NOBODY", "", "  ", null, "x".repeat(400))) {
            assertFalse(service.notifyStaff(userId, StaffNoticeKind.LEAD_ASSIGNED, List.of(CODE)));
        }
        assertTrue(notifications.all().isEmpty());
    }

    @Test
    void notify_codesOfAnotherForm_areLeftOut(CapturedOutput output) {
        String sale = account(UserStatus.ACTIVE, RoleName.SALE);

        assertTrue(service.notifyStaff(sale, StaffNoticeKind.LEAD_ASSIGNED, Arrays.asList("0901234567", "012345678901",
                CODE + "\n", "Hello", CODE.toLowerCase(java.util.Locale.ROOT), "SV-7K3M-Q9T1", null, CODE, CODE)));

        assertEquals("1 " + CODE, notifications.all().getFirst().getDetail());
        assertTrue(output.getOut().contains("codes-left-out count=7"), output.getOut());
    }

    @Test
    void notify_onlyWrongCodes_writesNothing() {
        String sale = account(UserStatus.ACTIVE, RoleName.SALE);

        assertFalse(service.notifyStaff(sale, StaffNoticeKind.LEAD_ASSIGNED, List.of("0901234567")));
        assertFalse(service.notifyStaff(sale, StaffNoticeKind.LEAD_ASSIGNED, List.of()));

        assertTrue(notifications.all().isEmpty());
    }

    @Test
    void notify_twentyCodes_oneRowDueAtOnce() {
        String sale = account(UserStatus.ACTIVE, RoleName.SALE);
        List<String> codes = IntStream.range(0, 20)
                .mapToObj(i -> "SV-7K3M-Q9T" + "23456789ABCDEFGHJKLM".charAt(i)).toList();

        assertTrue(service.notifyStaff(sale, StaffNoticeKind.LEAD_ASSIGNED, codes));

        assertEquals(1, notifications.all().size());
        EmailNotification row = notifications.all().getFirst();
        assertEquals("LEAD_ASSIGNED", row.getKind());
        assertEquals(sale, row.getUserId());
        assertEquals(user(sale).getEmail().getValue(), row.getDestination());
        assertEquals(StaffNoticeDetail.of(codes).text(), row.getDetail());
        assertEquals(row.getCreatedAt(), row.getNextAttemptAt());
        assertEquals(0, row.getAttempts());
    }

    @Test
    void managers_eachOnce_onlyWhoMaySignIn() {
        String leader = account(UserStatus.ACTIVE, RoleName.SALE_LEADER);
        String both = account(UserStatus.ACTIVE, RoleName.SALE_LEADER, RoleName.SALES_MANAGER);
        account(UserStatus.ACTIVE, RoleName.SALE);
        account(UserStatus.ACTIVE, RoleName.ADMIN);
        account(UserStatus.LOCK, RoleName.SALES_MANAGER);
        user(account(UserStatus.ACTIVE, RoleName.SALES_MANAGER)).setDeletedAt(CREATED);

        List<String> managers = service.listLeadManagerIds();

        assertEquals(2, managers.size());
        assertEquals(Set.of(leader, both), Set.copyOf(managers));
    }

    @Test
    void managers_moreThanTheLimit_isCutAndSaid(CapturedOutput output) {
        for (int i = 0; i < StaffNoticeService.MAX_LISTED_MANAGERS; i++) {
            account(UserStatus.ACTIVE, RoleName.SALES_MANAGER);
        }
        assertEquals(500, service.listLeadManagerIds().size());
        assertFalse(output.getOut().contains("limit"), "exactly the limit is a whole list");

        account(UserStatus.ACTIVE, RoleName.SALES_MANAGER);

        assertEquals(500, service.listLeadManagerIds().size());
        assertTrue(output.getOut().contains("limit of 500"), output.getOut());
    }

    @Test
    void log_ofANotice_hasNumbersOnly(CapturedOutput output) {
        String sale = account(UserStatus.ACTIVE, RoleName.SALE);

        service.notifyStaff(sale, StaffNoticeKind.LEAD_ASSIGNED, List.of(CODE, "0901234567"));
        service.notifyStaff("01NOBODY", StaffNoticeKind.LEAD_ASSIGNED, List.of(CODE));

        for (String text : List.of(sale, "01NOBODY", CODE, "0901234567", user(sale).getEmail().getValue())) {
            assertFalse(output.getAll().contains(text), text);
        }
        assertTrue(output.getOut().contains("count=1"), output.getOut());
    }

    /** The notice must commit with the run that announces it, never on its own. */
    @Test
    void notify_needsTheTransactionOfItsCaller() throws Exception {
        assertEquals(Propagation.MANDATORY, StaffNoticeService.class
                .getMethod("notifyStaff", String.class, StaffNoticeKind.class, List.class)
                .getAnnotation(Transactional.class).propagation());
    }

    private AppUser user(String userId) {
        return users.findById(UserId.from(userId)).orElseThrow();
    }

    private String account(UserStatus status, RoleName... roles) {
        accountCounter++;
        String id = "01STAFF" + accountCounter;
        AppUser user = AuthTestUsers.withPhone(UserId.from(id), "Staff " + accountCounter,
                "09" + String.format("%08d", accountCounter), Email.create("staff" + accountCounter + "@example.com"),
                Password.from("hash"), ProfileImage.create(null), null,
                new HashSet<>(Arrays.stream(roles).map(Enum::name).toList()), CREATED);
        user.setEmailKey(user.getEmail().getValue());
        user.setEmailVerifiedAt(CREATED);
        user.setUserStatus(status);
        users.with(user);
        return id;
    }
}
