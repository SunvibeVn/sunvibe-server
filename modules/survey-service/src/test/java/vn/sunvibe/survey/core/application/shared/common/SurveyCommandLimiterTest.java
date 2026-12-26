package vn.sunvibe.survey.core.application.shared.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import vn.sunvibe.survey.core.application.exception.common.SurveyCommandLimitException;

/** SV-473: a user has two commands in progress at the same time here. */
@ExtendWith(OutputCaptureExtension.class)
class SurveyCommandLimiterTest {

    private static final String A = "01JSALEAAAAAAAAAAAAAAAAAAA";
    private static final String B = "01JSALEBBBBBBBBBBBBBBBBBBB";

    private final SurveyCommandLimiter limiter = new SurveyCommandLimiter(new SurveyCommandSettings(2));

    @Test
    void run_thirdInProgress_isRefusedAndDoesNotBegin_andAnotherUserIsNot() {
        AtomicInteger begun = new AtomicInteger();

        String answer = inside(A, () -> inside(A, () -> {
            assertEquals(2, assertThrows(SurveyCommandLimitException.class,
                    () -> limiter.run(A, begun::incrementAndGet)).getRetryAfterSeconds());
            return limiter.run(B, () -> "of B");
        }));

        assertEquals("of B", answer);
        assertEquals(0, begun.get());
    }

    @Test
    void run_afterCommandsThatEndedOrFailedOrWereRefused_hasRoomForTwoAgain() {
        IllegalStateException failure = new IllegalStateException("the command's own");
        for (int i = 0; i < 5; i++) {
            limiter.run(A, () -> 1);
            assertSame(failure, assertThrows(IllegalStateException.class, () -> limiter.run(A, () -> {
                throw failure;
            })));
        }
        inside(A, () -> inside(A, () -> assertThrows(SurveyCommandLimitException.class, () -> limiter.run(A, () -> 1))));

        assertEquals("both", inside(A, () -> inside(A, () -> "both")));
        assertThrows(SurveyCommandLimitException.class,
                () -> inside(A, () -> inside(A, () -> inside(A, () -> "three"))));
    }

    /** SV-488: one line for operations, without the user. */
    @Test
    void run_refused_leavesALineInTheLog(CapturedOutput output) {
        inside(A, () -> inside(A, () -> assertThrows(SurveyCommandLimitException.class, () -> limiter.run(A, () -> 1))));

        List<String> lines = output.getOut().lines().filter(line -> line.contains("WARN")).toList();
        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.getFirst().contains("A survey command was refused: its user has 2 in progress, the most allowed"
                + " (correlationId="), lines.toString());
        assertFalse(output.getAll().contains(A));
    }

    /** More than half of the connections of an instance would be no limit (SV-488). */
    @ParameterizedTest
    @ValueSource(ints = {Integer.MIN_VALUE, 0, 11, Integer.MAX_VALUE})
    void settings_outsideOneToTen_areRefused(int inProgress) {
        assertEquals("app.survey.command.in-progress is 1 to 10.", assertThrows(IllegalArgumentException.class,
                () -> new SurveyCommandSettings(inProgress)).getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10})
    void settings_oneToTen_areTaken(int inProgress) {
        assertEquals(inProgress, new SurveyCommandSettings(inProgress).inProgress());
    }

    private <T> T inside(String userId, Supplier<T> command) {
        return limiter.run(userId, command);
    }
}
