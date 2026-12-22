package vn.sunvibe.auth.core.application.usecase.user;

import java.util.List;

/**
 * One run of the ID card key rotation. Accounts are user ids, never a number.
 *
 * @param rewritten  accounts now under the active keys
 * @param skipped    accounts in use at that moment, or whose number another account took at that moment; the next pass
 *                   meets them again
 * @param duplicates accounts left as they are, because another live account holds the same number
 * @param unreadable accounts left as they are, because no configured key reads their number
 * @param remaining  accounts not under the active keys after this run; 0 means the retired keys are no longer needed
 * @param passEnded  whether this run reached the last account; the next one starts at the first again
 */
public record IdCardKeyRotationResult(int rewritten, int skipped, List<Duplicate> duplicates, List<String> unreadable,
                                      long remaining, boolean passEnded) {

    /** Two live accounts with one number: {@code holder} has it under the active index key already. */
    public record Duplicate(String account, String holder) {
    }

    public IdCardKeyRotationResult {
        duplicates = List.copyOf(duplicates);
        unreadable = List.copyOf(unreadable);
    }
}
