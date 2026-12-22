package vn.sunvibe.auth.core.application.service.user;

import org.junit.jupiter.api.Test;
import vn.sunvibe.auth.core.application.usecase.user.IdCardKeyRotationResult;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.repository.user.IdCardKeyRotationRepository;
import vn.sunvibe.auth.core.domain.repository.user.IdCardRewriteBatch;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The order of the batches of an ID card key rotation (SV-223); what one batch writes is tested on PostgreSQL. */
class IdCardKeyRotationServiceTest {

    private static final UserId FIFTH = UserId.from("5");
    private static final UserId NINTH = UserId.from("9");

    private final ScriptedRepository repository = new ScriptedRepository();
    private final IdCardKeyRotationService service = new IdCardKeyRotationService(repository);

    @Test
    void execute_batchBeforeTheEnd_nextRunGoesOnAfterIt() {
        repository.batches.add(new IdCardRewriteBatch(500, 0, List.of(), List.of(), FIFTH));
        repository.batches.add(new IdCardRewriteBatch(500, 0, List.of(), List.of(), NINTH));
        repository.batches.add(new IdCardRewriteBatch(1, 0, List.of(), List.of(), null));

        assertFalse(service.execute().passEnded());
        assertFalse(service.execute().passEnded());
        assertTrue(service.execute().passEnded());

        assertEquals(Arrays.asList(null, FIFTH, NINTH), repository.startedAfter);
    }

    /** A row skipped in one pass, because a sign-in held it, is met again in the next. */
    @Test
    void execute_afterTheEnd_startsOver() {
        repository.batches.add(new IdCardRewriteBatch(500, 1, List.of(), List.of(), FIFTH));
        repository.batches.add(new IdCardRewriteBatch(3, 0, List.of(), List.of(), null));
        repository.batches.add(new IdCardRewriteBatch(1, 0, List.of(), List.of(), null));

        service.execute();
        service.execute();
        service.execute();

        assertEquals(Arrays.asList(null, FIFTH, null), repository.startedAfter);
    }

    @Test
    void execute_batchFails_nextRunTakesTheSameBatchAgain() {
        repository.batches.add(new IdCardRewriteBatch(500, 0, List.of(), List.of(), FIFTH));
        service.execute();

        assertThrows(IllegalStateException.class, service::execute);
        repository.batches.add(new IdCardRewriteBatch(2, 0, List.of(), List.of(), null));
        service.execute();

        assertEquals(Arrays.asList(null, FIFTH, FIFTH), repository.startedAfter);
    }

    @Test
    void execute_rowsLeftBehind_reportsTheirAccountsAndWhatRemains() {
        repository.batches.add(new IdCardRewriteBatch(4, 1, List.of(new IdCardRewriteBatch.Duplicate(FIFTH, NINTH)), List.of(NINTH), null));
        repository.remaining = 3;

        IdCardKeyRotationResult result = service.execute();

        assertEquals(new IdCardKeyRotationResult(4, 1, List.of(new IdCardKeyRotationResult.Duplicate("5", "9")), List.of("9"),
                3, true), result);
    }

    private static final class ScriptedRepository implements IdCardKeyRotationRepository {

        private final Deque<IdCardRewriteBatch> batches = new ArrayDeque<>();
        private final List<UserId> startedAfter = new ArrayList<>();
        private long remaining;

        @Override
        public IdCardRewriteBatch rewriteAfter(UserId after, int limit) {
            startedAfter.add(after);
            if (batches.isEmpty()) {
                throw new IllegalStateException("the database is away");
            }
            return batches.poll();
        }

        @Override
        public long countUnderOtherKeys() {
            return remaining;
        }
    }
}
