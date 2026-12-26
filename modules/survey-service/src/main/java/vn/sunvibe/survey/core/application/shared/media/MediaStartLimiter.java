package vn.sunvibe.survey.core.application.shared.media;

import java.util.function.Supplier;

import org.springframework.stereotype.Component;
import vn.sunvibe.survey.core.application.exception.common.SurveyCommandLimitException;
import vn.sunvibe.survey.core.application.exception.media.MediaServerBusyException;
import vn.sunvibe.survey.core.application.shared.common.SurveyCommandLimiter;
import vn.sunvibe.survey.core.application.shared.common.SurveyCommandSettings;

/**
 * The photo records and the starts of photo uploads of each user that are in progress at the same time, counted together
 * and apart from the commands a person presses (SV-473). An upload counts until it has its body slots, which have a limit
 * of their own. One too many is told that the server is busy, which the web app sends again by itself.
 */
@Component
public class MediaStartLimiter {

    private final SurveyCommandLimiter starts;

    public MediaStartLimiter(MediaInstanceSettings instance) {
        this.starts = new SurveyCommandLimiter("photo upload start",
                new SurveyCommandSettings(instance.startsPerUser()));
    }

    /**
     * Runs a start of the user, which counts until it ends.
     *
     * @throws MediaServerBusyException 503 when the user has too many in progress; this one did not begin
     */
    public <T> T run(String userId, Supplier<T> start) {
        try {
            return starts.run(userId, start);
        } catch (SurveyCommandLimitException e) {
            throw new MediaServerBusyException(e.getRetryAfterSeconds(), e);
        }
    }
}
