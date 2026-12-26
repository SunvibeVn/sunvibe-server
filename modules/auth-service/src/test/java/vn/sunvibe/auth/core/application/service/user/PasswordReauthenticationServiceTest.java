package vn.sunvibe.auth.core.application.service.user;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.auth.core.application.shared.LoginLockoutPolicy;
import vn.sunvibe.auth.core.application.usecase.user.ReauthenticationResult;
import vn.sunvibe.auth.core.application.usecase.user.ReauthenticationResult.Outcome;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.vo.Password;
import vn.sunvibe.auth.core.domain.model.user.vo.ProfileImage;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.testsupport.AuthTestUsers;
import vn.sunvibe.auth.core.testsupport.InMemoryUserRepository;
import vn.sunvibe.auth.core.testsupport.LockWaitsOfAFake;
import vn.sunvibe.auth.core.testsupport.NoDatabaseTransactions;
import vn.sunvibe.shared.transaction.ChangeInProgressException;
import vn.sunvibe.shared.transaction.CommandTransaction;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** auth-email-access D4-12, S-21, S-44: its own counter, with the policy of the login lock. */
class PasswordReauthenticationServiceTest {

    private static final String USER_ID = "01ARZ3NDEKTSV4RRFFQ69G5FAV";
    private static final String PASSWORD = "Right@Pass1";

    private int hashes;
    private final PasswordEncoder encoder = new PasswordEncoder() {
        @Override
        public String encode(CharSequence rawPassword) {
            return "hashed:" + rawPassword;
        }

        @Override
        public boolean matches(CharSequence rawPassword, String encodedPassword) {
            hashes++;
            users.calls.add("hash");
            return encode(rawPassword).equals(encodedPassword);
        }
    };

    private final LockWaitsOfAFake lockWaits = new LockWaitsOfAFake();
    private AppUser user;
    private InMemoryUserRepository users;
    private PasswordReauthenticationService service;

    @BeforeEach
    void setUp() {
        user = AuthTestUsers.withPhone(UserId.create(USER_ID), "Nguyen Van A", "0912345678", null,
                Password.create("hashed:" + PASSWORD), ProfileImage.create(null), null, new HashSet<>(), Instant.now());
        user.setCredentialVersion(3);
        users = new InMemoryUserRepository().with(user);
        service = new PasswordReauthenticationService(users, users, encoder,
                new LoginLockoutPolicy(5, Duration.ofMinutes(15), Duration.ofHours(24)),
                new TransactionTemplate(new NoDatabaseTransactions()),
                new CommandTransaction(lockWaits, new NoDatabaseTransactions()), lockWaits);
    }

    @Test
    void reauth_returnsResult_throwsNothing() {
        assertEquals(new ReauthenticationResult(Outcome.OK, 3, null), service.check(USER_ID, PASSWORD));
        assertEquals(Outcome.WRONG, service.check(USER_ID, "wrong").outcome());
        assertEquals(Outcome.WRONG, service.check("01UNKNOWN00000000000000000", PASSWORD).outcome());
    }

    @Test
    void reauth_wrongPassword_counted_onItsOwnCounter() {
        service.check(USER_ID, "wrong");

        assertEquals(1, user.getReauthFailedAttempts());
        assertEquals(0, user.getFailedLoginAttempts(), "the login counter is another one");
    }

    @Test
    void reauth_fifthWrong_locks() {
        for (int i = 0; i < 4; i++) {
            assertEquals(Outcome.WRONG, service.check(USER_ID, "wrong").outcome());
        }

        ReauthenticationResult fifth = service.check(USER_ID, "wrong");

        assertEquals(Outcome.LOCKED, fifth.outcome());
        assertEquals(Duration.ofMinutes(15), fifth.lockedFor());
        assertNotNull(user.getReauthLockedUntil());
    }

    @Test
    void reauth_whileLocked_refusedWithoutAHash() {
        user.setReauthLockedUntil(Instant.now().plus(Duration.ofMinutes(10)));

        ReauthenticationResult result = service.check(USER_ID, PASSWORD);

        assertEquals(Outcome.LOCKED, result.outcome());
        assertTrue(result.lockedFor().compareTo(Duration.ZERO) > 0);
        assertEquals(0, hashes);
    }

    @Test
    void reauth_rightPassword_clearsTheCounter() {
        service.check(USER_ID, "wrong");
        user.setReauthLockedUntil(Instant.now().minus(Duration.ofMinutes(1)));

        assertEquals(Outcome.OK, service.check(USER_ID, PASSWORD).outcome());

        assertEquals(0, user.getReauthFailedAttempts());
        assertNull(user.getReauthLockedUntil());
    }

    /** D4-12: a stranger's login lock cannot stop a bind from an open session. */
    @Test
    void reauth_loginLock_doesNotStopIt() {
        user.setLockedUntil(Instant.now().plus(Duration.ofHours(1)));
        user.setFailedLoginAttempts(5);

        assertEquals(Outcome.OK, service.check(USER_ID, PASSWORD).outcome());
    }

    // ==================== for a command of another module (SV-472) ====================

    @Test
    void forCommand_answersCountsAndLocksAsTheOther() {
        assertEquals(Outcome.WRONG, service.checkForCommand("01UNKNOWN00000000000000000", PASSWORD).outcome());
        for (int i = 0; i < 4; i++) {
            assertEquals(Outcome.WRONG, service.checkForCommand(USER_ID, "wrong").outcome());
        }
        assertEquals(new ReauthenticationResult(Outcome.OK, 3, null), service.checkForCommand(USER_ID, PASSWORD));
        assertEquals(0, user.getReauthFailedAttempts());

        for (int i = 0; i < 4; i++) {
            service.checkForCommand(USER_ID, "wrong");
        }
        assertEquals(ReauthenticationResult.locked(Duration.ofMinutes(15)), service.checkForCommand(USER_ID, "wrong"));
        assertEquals(0, user.getFailedLoginAttempts());
    }

    /** The same refusal for both, or it would tell the right one from a wrong one that nobody counts. */
    @ParameterizedTest
    @ValueSource(strings = {PASSWORD, "wrong"})
    void forCommand_accountHeld_saysNothingOfThePassword_andTouchesNoCount(String password) {
        user.setReauthFailedAttempts(4);
        users.accountHeld = true;

        assertThrows(ChangeInProgressException.class, () -> service.checkForCommand(USER_ID, password));

        assertEquals(4, user.getReauthFailedAttempts());
        assertNull(user.getReauthLockedUntil());
        assertEquals(List.of("hash", "lock-account"), users.calls, "the row is not held through the hash");
    }

    /** The row came at last, after the time of the transaction: one answer for both again. */
    @ParameterizedTest
    @ValueSource(strings = {PASSWORD, "wrong"})
    void forCommand_timeOverWithTheRow_saysNothingOfThePassword_andTouchesNoCount(String password) {
        lockWaits.timeOver = true;

        assertThrows(ChangeInProgressException.class, () -> service.checkForCommand(USER_ID, password));

        assertEquals(0, user.getReauthFailedAttempts());
        assertEquals(List.of("hash", "lock-account"), users.calls);
    }

    @Test
    void forCommand_whileLocked_refusedWithoutAWait() {
        user.setReauthLockedUntil(Instant.now().plus(Duration.ofMinutes(10)));
        users.accountHeld = true;

        assertEquals(Outcome.LOCKED, service.checkForCommand(USER_ID, PASSWORD).outcome());
        assertEquals(List.of(), users.calls);
    }

    @Test
    void reauth_isNoCommand() {
        service.check(USER_ID, PASSWORD);
        service.check(USER_ID, "wrong");

        assertEquals(List.of("hash", "hash", "count-wrong"), users.calls);
    }
}
