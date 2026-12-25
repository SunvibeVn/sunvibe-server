package vn.sunvibe.survey.core.application.shared.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import vn.sunvibe.survey.core.application.exception.common.SurveyCommandLimitException;

/** SV-473: a user has two commands in progress at the same time here. */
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

    @Test
    void settings_noneInProgress_areRefused() {
        assertThrows(IllegalArgumentException.class, () -> new SurveyCommandSettings(0));
    }

    private <T> T inside(String userId, Supplier<T> command) {
        return limiter.run(userId, command);
    }
}
