package vn.sunvibe.survey.core.application.shared.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.sunvibe.survey.core.application.exception.media.MediaServerBusyException;
import vn.sunvibe.survey.core.application.shared.common.SurveyCommandLimiter;
import vn.sunvibe.survey.core.testsupport.CapturedLog;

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

    /** SV-488: the line names what was refused, so that it is not taken for a command. */
    @Test
    void run_refused_leavesALineInTheLog() {
        try (CapturedLog log = new CapturedLog(SurveyCommandLimiter.class)) {
            limiter.run("a", () -> limiter.run("a", () -> assertThrows(MediaServerBusyException.class,
                    () -> limiter.run("a", () -> 1))));

            assertEquals(List.of("WARN A photo upload start was refused: its user has 2 in progress, the most allowed"
                    + " (correlationId=null)"), log.lines());
        }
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
