package vn.sunvibe.survey.core.application.shared.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import vn.sunvibe.survey.core.application.exception.media.MediaServerBusyException;

/** The limit of the photo starts one user has in progress (SV-473). */
@ExtendWith(OutputCaptureExtension.class)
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

    /** SV-488: the line names what was refused, so that it is not taken for a command. */
    @Test
    void run_refused_leavesALineInTheLog(CapturedOutput output) {
        limiter.run("a", () -> limiter.run("a", () -> assertThrows(MediaServerBusyException.class,
                () -> limiter.run("a", () -> 1))));

        assertEquals(1, output.getOut().lines().filter(line -> line.contains("WARN") && line.contains("A photo upload start"
                + " was refused: its user has 2 in progress, the most allowed (correlationId=")).count(), output.getOut());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 11, Integer.MAX_VALUE})
    void settings_startsOutsideOneToTen_areRefused(int starts) {
        assertEquals("app.survey.media.starts-in-progress is 1 to 10.", assertThrows(IllegalArgumentException.class,
                () -> new MediaInstanceSettings("one", 3, 16, starts)).getMessage());
    }

    @Test
    void settings_tenStarts_areTaken() {
        assertEquals(10, new MediaInstanceSettings("one", 3, 16, 10).startsPerUser());
    }
}
