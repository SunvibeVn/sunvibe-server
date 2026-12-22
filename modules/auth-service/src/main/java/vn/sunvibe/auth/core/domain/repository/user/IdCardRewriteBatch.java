package vn.sunvibe.auth.core.domain.repository.user;

import vn.sunvibe.auth.core.domain.model.user.vo.UserId;

import java.util.List;

/**
 * What one batch of an ID card key rotation did (SV-223).
 *
 * @param rewritten  accounts now under the active keys
 * @param skipped    accounts another transaction held or changed meanwhile, or whose number another account took
 *                   meanwhile; the next pass meets them again
 * @param duplicates accounts left as they are: another live account holds the same number under the active index key
 * @param unreadable accounts left as they are: no configured key reads their number
 * @param last       the account the next batch starts after; null when this batch reached the end
 */
public record IdCardRewriteBatch(int rewritten, int skipped, List<Duplicate> duplicates, List<UserId> unreadable,
                                 UserId last) {

    /** Two live accounts with one number: {@code holder} has it under the active index key already. */
    public record Duplicate(UserId account, UserId holder) {
    }

    public IdCardRewriteBatch {
        duplicates = List.copyOf(duplicates);
        unreadable = List.copyOf(unreadable);
    }
}
