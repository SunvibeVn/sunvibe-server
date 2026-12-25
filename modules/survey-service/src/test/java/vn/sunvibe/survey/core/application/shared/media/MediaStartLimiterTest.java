package vn.sunvibe.survey.core.application.shared.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import vn.sunvibe.survey.core.application.exception.media.MediaServerBusyException;

/** The limit of the photo starts one user has in progress (SV-473). */
class MediaStartLimiterTest {

    private final MediaStartLimiter limiter = new MediaStartLimiter(new MediaInstanceSettings("one", 3, 16, 2));

    @Test
    void run_oneTooMany_isABusyServer_andDoesNotBegin() {
        String answer = limiter.run("a", () -> limiter.run("a", () -> {
            MediaServerBusyException refused = assertThrows(MediaServerBusyException.class, () -> limiter.run("a", () -> {
                throw new AssertionError("it began");
            }));
            assertEquals(2, refused.getRetryAfterSeconds());
            return limiter.run("b", () -> "another user");
        }));

        assertEquals("another user", answer);
    }

    @Test
    void run_afterAnEndOrAFailure_takesTheNext() {
        for (int i = 0; i < 3; i++) {
            assertThrows(IllegalStateException.class, () -> limiter.run("a", () -> {
                throw new IllegalStateException("refused by its own rule");
            }));
        }

        assertEquals("next", limiter.run("a", () -> limiter.run("a", () -> "next")));
    }
}
