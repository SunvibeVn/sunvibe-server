package vn.sunvibe.auth.core.infrastructure.scheduling;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import vn.sunvibe.auth.core.application.usecase.user.IdCardKeyRotationResult;
import vn.sunvibe.auth.core.application.usecase.user.IdCardKeyRotationUseCase;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** The switch of the ID card key rotation and the line an operator waits for (scripts/ops/README.md section 15). */
@ExtendWith(OutputCaptureExtension.class)
class IdCardKeyRotationJobTest {

    private static final IdCardKeyRotationResult DONE = new IdCardKeyRotationResult(2, 0, List.of(), List.of(), 0, true);

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(IdCardKeyRotationUseCase.class, () -> () -> DONE)
            .withUserConfiguration(IdCardKeyRotationJob.class);

    @Test
    void context_noSwitch_noJob() {
        context.run(started -> assertEquals(0, started.getBeansOfType(IdCardKeyRotationJob.class).size()));
    }

    @Test
    void context_switchOn_job() {
        context.withPropertyValues("app.crypto.id-card-rotation.enabled=true")
                .run(started -> assertEquals(1, started.getBeansOfType(IdCardKeyRotationJob.class).size()));
    }

    @Test
    void rewriteNextBatch_nothingLeft_logsRemainingZero(CapturedOutput output) {
        new IdCardKeyRotationJob(() -> DONE).rewriteNextBatch();

        assertTrue(output.getAll().contains(
                "ID_CARD_KEY_ROTATION rewritten=2 skipped=0 duplicates=0 unreadable=0 remaining=0 passEnded=true"));
        assertFalse(output.getAll().contains("ID_CARD_KEY_ROTATION_LEFT"));
    }

    @Test
    void rewriteNextBatch_rowsLeftBehind_namesAFewAccounts(CapturedOutput output) {
        List<String> many = IntStream.range(100, 150).mapToObj(n -> "account-" + n).toList();
        List<IdCardKeyRotationResult.Duplicate> pair = List.of(new IdCardKeyRotationResult.Duplicate("account-1", "account-2"));

        new IdCardKeyRotationJob(() -> new IdCardKeyRotationResult(0, 0, pair, many, 51, true)).rewriteNextBatch();

        assertTrue(output.getAll().contains("ID_CARD_KEY_ROTATION_LEFT reason=duplicate count=1 users=[account-1=account-2]"));
        assertTrue(output.getAll().contains("ID_CARD_KEY_ROTATION_LEFT reason=unreadable count=50 users=[account-100, "));
        assertTrue(output.getAll().contains("account-119]"));
        assertFalse(output.getAll().contains("account-120"), "one line may not grow with the number of rows");
    }
}
