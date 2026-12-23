package vn.sunvibe.auth.core.application.service.user;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import vn.sunvibe.auth.core.application.usecase.user.IdCardKeyRotationResult;
import vn.sunvibe.auth.core.application.usecase.user.IdCardKeyRotationUseCase;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.repository.user.IdCardKeyRotationRepository;
import vn.sunvibe.auth.core.domain.repository.user.IdCardRewriteBatch;

import java.util.List;

/**
 * One batch per run, so a run never holds the scheduler thread for long. Not {@code @Transactional} on purpose: each
 * account changes in a statement of its own, and a duplicate must not undo the accounts before it.
 * <p>
 * The place in the pass lives in memory only. A restart begins a new pass, which meets just the accounts that are not
 * under the active keys, and accounts that cannot be moved do not keep the ones after them waiting.
 */
@Service
@RequiredArgsConstructor
public class IdCardKeyRotationService implements IdCardKeyRotationUseCase {

    /** Accounts per run. */
    static final int BATCH_SIZE = 500;

    private final IdCardKeyRotationRepository repository;

    /** The last account of the run before; null at the start of a pass. */
    private UserId last;

    @Override
    public synchronized IdCardKeyRotationResult execute() {
        IdCardRewriteBatch batch = repository.rewriteAfter(last, BATCH_SIZE);
        last = batch.last();
        List<IdCardKeyRotationResult.Duplicate> duplicates = batch.duplicates().stream()
                .map(pair -> new IdCardKeyRotationResult.Duplicate(pair.account().getValue(), pair.holder().getValue()))
                .toList();
        List<String> unreadable = batch.unreadable().stream().map(UserId::getValue).toList();
        return new IdCardKeyRotationResult(batch.rewritten(), batch.skipped(), duplicates, unreadable,
                repository.countUnderOtherKeys(), last == null);
    }
}
