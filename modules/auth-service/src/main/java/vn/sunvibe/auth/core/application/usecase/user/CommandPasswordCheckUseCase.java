package vn.sunvibe.auth.core.application.usecase.user;

/**
 * {@link PasswordReauthenticationUseCase} for a command of another module (ADR-009 ports of property-service and
 * brokerage-service): the same check, count and lock, and a wait for the account's row that ends as the waits of the
 * command do (SV-472).
 */
public interface CommandPasswordCheckUseCase {

    /**
     * Runs in its own short transaction, so it must be called before any transaction of the caller.
     *
     * @throws vn.sunvibe.shared.transaction.ChangeInProgressException when another transaction held the account's row for
     *         too long: whether the password was right is not said, and no wrong one is counted or forgotten
     */
    ReauthenticationResult checkForCommand(String userId, String password);
}
