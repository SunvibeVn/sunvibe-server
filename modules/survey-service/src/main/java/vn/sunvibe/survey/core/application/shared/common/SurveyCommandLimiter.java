package vn.sunvibe.survey.core.application.shared.common;

import org.springframework.stereotype.Component;
import vn.sunvibe.survey.core.application.exception.common.SurveyCommandLimitException;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * The commands of each user that are in progress at the same time (SV-473), all those a person presses together: each of
 * them may hold a database connection for as long as a command may last. The group saves of a checklist have
 * a limit of their own, and so have the starts of photo uploads ({@code MediaStartLimiter}). In memory: each instance
 * counts for itself (SV-017).
 */
@Component
public class SurveyCommandLimiter {

    private final int mostInProgress;
    private final Map<String, Integer> inProgress = new ConcurrentHashMap<>();

    public SurveyCommandLimiter(SurveyCommandSettings settings) {
        this.mostInProgress = settings.inProgress();
    }

    /**
     * Runs a command of the user, which counts until it has its answer.
     *
     * @throws SurveyCommandLimitException 429 when the user has too many in progress; the command did not begin
     */
    public <T> T run(String userId, Supplier<T> command) {
        inProgress.compute(userId, (key, count) -> {
            int before = count == null ? 0 : count;
            if (before >= mostInProgress) {
                throw new SurveyCommandLimitException();
            }
            return before + 1;
        });
        try {
            return command.get();
        } finally {
            inProgress.computeIfPresent(userId, (key, count) -> count == 1 ? null : count - 1);
        }
    }
}
