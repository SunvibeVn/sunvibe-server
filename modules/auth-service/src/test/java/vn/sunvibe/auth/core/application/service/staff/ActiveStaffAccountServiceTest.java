package vn.sunvibe.auth.core.application.service.staff;

import org.junit.jupiter.api.Test;
import vn.sunvibe.auth.core.application.usecase.staff.ActiveStaffAccount;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.model.user.vo.Password;
import vn.sunvibe.auth.core.domain.model.user.vo.ProfileImage;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.testsupport.AuthTestUsers;
import vn.sunvibe.auth.core.testsupport.InMemoryUserRepository;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Who counts as active Sunvibe staff (auth-roles BR-7; listing-publish E06-S11 spec 5.7, N-7, E06S11-P9): an account
 * that may sign in, is not soft-deleted and holds any staff role. The check and the list hold one rule.
 */
class ActiveStaffAccountServiceTest {

    private static final Instant CREATED = Instant.parse("2026-01-01T00:00:00Z");

    private final InMemoryUserRepository users = new InMemoryUserRepository();
    private final ActiveStaffAccountService service = new ActiveStaffAccountService(users);
    private int accountCounter;

    @Test
    void isActiveStaff_signInAbleStaffRole_true() {
        for (RoleName role : RoleName.STAFF) {
            assertTrue(service.isActiveStaff(account("Staff " + role, UserStatus.ACTIVE, role)), role.name());
        }
        assertTrue(service.isActiveStaff(account("Both", UserStatus.ACTIVE, RoleName.CUSTOMER, RoleName.SALE)));
    }

    @Test
    void isActiveStaff_lockedDeletedNoStaffRoleOrBlank_false() {
        for (String id : inactiveStaff()) {
            assertFalse(service.isActiveStaff(id), id);
        }
        assertFalse(service.isActiveStaff(account("Customer", UserStatus.ACTIVE, RoleName.CUSTOMER)));
        assertFalse(service.isActiveStaff(" "));
        assertFalse(service.isActiveStaff(null));
        assertFalse(service.isActiveStaff("01UNKNOWN00000000000000000"));
    }

    @Test
    void listActiveStaff_lockTerminatedDeletedOrSoftDeleted_leftOut() {
        inactiveStaff();
        account("Customer", UserStatus.ACTIVE, RoleName.CUSTOMER);
        String active = account("Đang làm", UserStatus.ACTIVE, RoleName.LISTING_REVIEWER);

        assertEquals(List.of(new ActiveStaffAccount(active, "Đang làm")), service.listActiveStaff());
    }

    @Test
    void listActiveStaff_fiveHundredOneAccounts_firstFiveHundredInNameOrder() {
        for (int number = 500; number >= 0; number--) {
            account(String.format("Nhan vien %03d", number), UserStatus.ACTIVE, RoleName.SALE);
        }

        List<ActiveStaffAccount> listed = service.listActiveStaff();

        assertEquals(500, listed.size());
        assertEquals("Nhan vien 000", listed.getFirst().fullName());
        assertEquals("Nhan vien 499", listed.getLast().fullName());
        assertEquals(listed.stream().map(ActiveStaffAccount::fullName).sorted().toList(),
                listed.stream().map(ActiveStaffAccount::fullName).toList());
    }

    @Test
    void listActiveStaff_twoStaffRoles_oneEntry() {
        String an = account("Ánh", UserStatus.ACTIVE, RoleName.SALE, RoleName.SALE_LEADER, RoleName.EMPLOYEE);
        String binh = account("Bình", UserStatus.ACTIVE, RoleName.ADMIN);

        assertEquals(List.of(new ActiveStaffAccount(an, "Ánh"), new ActiveStaffAccount(binh, "Bình")),
                service.listActiveStaff());
    }

    /** One staff account per way of leaving: each blocked status, and soft-deleted with its status still ACTIVE. */
    private List<String> inactiveStaff() {
        String locked = account("Khóa", UserStatus.LOCK, RoleName.SALE);
        String terminated = account("Nghỉ", UserStatus.TERMINATED, RoleName.SALE);
        String deleted = account("Xóa", UserStatus.DELETED, RoleName.SALE);
        String softDeleted = account("Xóa mềm", UserStatus.ACTIVE, RoleName.SALE);
        users.findById(UserId.from(softDeleted)).orElseThrow().setDeletedAt(CREATED);
        return List.of(locked, terminated, deleted, softDeleted);
    }

    private String account(String name, UserStatus status, RoleName... roles) {
        Set<String> names = new HashSet<>();
        for (RoleName role : roles) {
            names.add(role.name());
        }
        String id = String.format("01STAFF%019d", ++accountCounter);
        AppUser user = AuthTestUsers.withPhone(UserId.create(id), name, String.format("09%08d", accountCounter), null,
                Password.create("hashed"), ProfileImage.create(null), null, names, CREATED);
        user.setUserStatus(status);
        users.with(user);
        return id;
    }
}
