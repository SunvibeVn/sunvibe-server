package vn.sunvibe.auth.core.application.service.user;

import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.auth.core.application.shared.LoginLockoutPolicy;
import vn.sunvibe.auth.core.application.usecase.user.CommandPasswordCheckUseCase;
import vn.sunvibe.auth.core.application.usecase.user.PasswordReauthenticationUseCase;
import vn.sunvibe.auth.core.application.usecase.user.ReauthenticationResult;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.auth.core.domain.repository.user.UserLoginAttemptRepository;
import vn.sunvibe.shared.time.AppClock;
import vn.sunvibe.shared.transaction.CommandTransaction;
import vn.sunvibe.shared.transaction.LockWaitPort;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Checks the password without a row lock, then writes the counter with a guarded update, last, so the lock of that update
 * is held only until the commit that follows at once.
 */
@Service
@RequiredArgsConstructor
public class PasswordReauthenticationService implements PasswordReauthenticationUseCase, CommandPasswordCheckUseCase {

    private final UserDomainRepository userRepository;
    private final UserLoginAttemptRepository attempts;
    private final PasswordEncoder passwordEncoder;
    private final LoginLockoutPolicy lockoutPolicy;
    private final TransactionTemplate transaction;
    private final CommandTransaction commandTransaction;
    private final LockWaitPort lockWaits;

    @Override
    public ReauthenticationResult check(String userId, String password) {
        return transaction.execute(status -> checkInTransaction(UserId.from(userId), password, () -> { }));
    }

    /**
     * The row is locked after the hash, so it is not held through it, and before the answer to a right password too: a
     * wait that ends early must look the same for both, or it would tell which one it was without a count. The same goes for
     * a row that comes after the time of the transaction, which the limit set next refuses.
     */
    @Override
    public ReauthenticationResult checkForCommand(String userId, String password) {
        UserId id = UserId.from(userId);
        return commandTransaction.run("password check",
                () -> checkInTransaction(id, password, () -> {
                    attempts.lockAccount(id);
                    lockWaits.boundWait();
                }));
    }

    private ReauthenticationResult checkInTransaction(UserId userId, String password, Runnable beforeTheOutcome) {
        Optional<AppUser> account = userRepository.findById(userId);
        if (account.isEmpty()) {
            return ReauthenticationResult.wrong();
        }
        AppUser user = account.get();
        Instant now = AppClock.currentUTC();
        if (user.getReauthLockedUntil() != null && now.isBefore(user.getReauthLockedUntil())) {
            return ReauthenticationResult.locked(Duration.between(now, user.getReauthLockedUntil()));
        }

        boolean right = passwordEncoder.matches(password, user.getPassword().getHashedValue());
        beforeTheOutcome.run();
        if (!right) {
            return countWrong(userId, now);
        }
        if (user.getReauthFailedAttempts() > 0 || user.getReauthLockedUntil() != null) {
            attempts.clearReauthFailures(userId);
        }
        return ReauthenticationResult.ok(user.getCredentialVersion());
    }

    private ReauthenticationResult countWrong(UserId userId, Instant now) {
        Optional<Duration> lock = lockoutPolicy.lockDurationAfter(attempts.incrementReauthFailures(userId));
        if (lock.isEmpty()) {
            return ReauthenticationResult.wrong();
        }
        attempts.lockReauthUntil(userId, now.plus(lock.get()));
        return ReauthenticationResult.locked(lock.get());
    }
}
