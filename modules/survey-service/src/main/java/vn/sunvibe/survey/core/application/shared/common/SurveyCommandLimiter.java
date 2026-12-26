package vn.sunvibe.survey.core.application.shared.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import vn.sunvibe.shared.logging.CorrelationId;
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

    private static final Logger log = LoggerFactory.getLogger(SurveyCommandLimiter.class);

    private final String what;
    private final int mostInProgress;
    private final Map<String, Integer> inProgress = new ConcurrentHashMap<>();

    @Autowired
    public SurveyCommandLimiter(SurveyCommandSettings settings) {
        this("survey command", settings);
    }

    /** @param what what the log calls the thing that is counted, after "A " */
    public SurveyCommandLimiter(String what, SurveyCommandSettings settings) {
        this.what = what;
        this.mostInProgress = settings.inProgress();
    }

    /**
     * Runs a command of the user, which counts until it has its answer.
     *
     * @throws SurveyCommandLimitException 429 when the user has too many in progress; the command did not begin
     */
    public <T> T run(String userId, Supplier<T> command) {
        begin(userId);
        try {
            return command.get();
        } finally {
            inProgress.computeIfPresent(userId, (key, count) -> count == 1 ? null : count - 1);
        }
    }

    private void begin(String userId) {
        try {
            inProgress.compute(userId, (key, count) -> {
                int before = count == null ? 0 : count;
                if (before >= mostInProgress) {
                    throw new SurveyCommandLimitException();
                }
                return before + 1;
            });
        } catch (SurveyCommandLimitException e) {
            log.warn("A {} was refused: its user has {} in progress, the most allowed (correlationId={})", what,
                    mostInProgress, CorrelationId.current());
            throw e;
        }
    }
}
