package vn.sunvibe.auth.core.domain.repository.user;

import vn.sunvibe.auth.core.domain.model.user.vo.UserId;

/**
 * Moves stored ID card numbers to the active keys (SV-223). Soft-deleted accounts count too: their number is still stored.
 */
public interface IdCardKeyRotationRepository {

    /**
     * Rewrites, in the order of their ids, at most {@code limit} accounts whose number or hash is not under the active
     * keys. Each account changes in one statement of its own, number and hash together, so a stop at any moment leaves
     * every account whole. It waits for no row lock and never overwrites a number that changed after it was read.
     *
     * @param after the account to start after; null to start at the first
     */
    IdCardRewriteBatch rewriteAfter(UserId after, int limit);

    /** How many accounts hold a number or a hash that is not under the active keys. */
    long countUnderOtherKeys();
}
