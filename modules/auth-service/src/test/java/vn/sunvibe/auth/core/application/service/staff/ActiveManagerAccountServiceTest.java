package vn.sunvibe.auth.core.application.service.staff;

import org.junit.jupiter.api.Test;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.model.user.vo.Password;
import vn.sunvibe.auth.core.domain.model.user.vo.ProfileImage;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.testsupport.AuthTestUsers;
import vn.sunvibe.auth.core.testsupport.InMemoryUserRepository;

import java.time.Instant;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Who may act as a manager now (property-create paper-owner spec 4.6, 7.5): SALES_MANAGER, ADMIN and SUPER_ADMIN accounts
 * that may sign in and are not soft-deleted (auth-roles BR-7).
 */
class ActiveManagerAccountServiceTest {

    private static final Instant CREATED = Instant.parse("2026-01-01T00:00:00Z");

    private final InMemoryUserRepository users = new InMemoryUserRepository();
    private final ActiveManagerAccountService service = new ActiveManagerAccountService(users);
    private int accountCounter;

    @Test
    void activeManagers_threeRolesOnly() {
        Map<RoleName, String> accounts = new EnumMap<>(RoleName.class);
        for (RoleName role : RoleName.values()) {
            accounts.put(role, account(UserStatus.ACTIVE, role));
        }

        Set<String> managers = service.activeManagers();

        assertEquals(Set.of(accounts.get(RoleName.SALES_MANAGER), accounts.get(RoleName.ADMIN),
                accounts.get(RoleName.SUPER_ADMIN)), managers);
        assertThrows(UnsupportedOperationException.class, () -> managers.add("01OTHER"));
    }

    @Test
    void activeManagers_blockedOrDeleted_leftOut() {
        account(UserStatus.LOCK, RoleName.SALES_MANAGER);
        account(UserStatus.TERMINATED, RoleName.ADMIN);
        account(UserStatus.DELETED, RoleName.SUPER_ADMIN);
        String softDeleted = account(UserStatus.ACTIVE, RoleName.SALES_MANAGER);
        users.findById(UserId.from(softDeleted)).orElseThrow().setDeletedAt(CREATED);
        String active = account(UserStatus.ACTIVE, RoleName.SALES_MANAGER);

        assertEquals(Set.of(active), service.activeManagers());
    }

    @Test
    void activeManagers_twoRoles_onceOnly() {
        String both = account(UserStatus.ACTIVE, RoleName.SALES_MANAGER, RoleName.ADMIN);

        assertEquals(Set.of(both), service.activeManagers());
    }

    @Test
    void activeManagers_501Accounts_answers500() {
        for (int number = 0; number <= ActiveManagerAccountService.MAX_LISTED_MANAGERS; number++) {
            account(UserStatus.ACTIVE, RoleName.ADMIN);
        }

        assertEquals(501, users.findSignInAbleByAnyRole(Set.of("ADMIN"), 1000).size());
        assertEquals(500, service.activeManagers().size());
    }

    private String account(UserStatus status, RoleName... roles) {
        Set<String> names = new HashSet<>();
        for (RoleName role : roles) {
            names.add(role.name());
        }
        String id = String.format("01MANAGER%017d", ++accountCounter);
        AppUser user = AuthTestUsers.withPhone(UserId.create(id), "Manager " + accountCounter,
                String.format("09%08d", accountCounter), null, Password.create("hashed"), ProfileImage.create(null), null,
                names, CREATED);
        user.setUserStatus(status);
        users.with(user);
        return id;
    }
}
