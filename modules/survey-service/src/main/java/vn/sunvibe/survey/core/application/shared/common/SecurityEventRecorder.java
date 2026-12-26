package vn.sunvibe.survey.core.application.shared.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.logging.CorrelationId;
import vn.sunvibe.shared.logging.RequestId;
import vn.sunvibe.survey.core.application.shared.media.MediaClock;
import vn.sunvibe.survey.core.domain.model.security.SecurityAction;
import vn.sunvibe.survey.core.domain.model.security.SecurityOutcome;
import vn.sunvibe.survey.core.domain.model.security.SecurityResourceType;
import vn.sunvibe.survey.core.domain.model.security.SurveySecurityEvent;
import vn.sunvibe.survey.core.domain.repository.media.MediaCountersRepository;
import vn.sunvibe.survey.core.domain.repository.common.SurveySecurityEventDomainRepository;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes the security events of the survey boundary (survey-checklist BR-20, E-2 and spec 4.10, A-24, plan PD-6;
 * survey-media spec A-19, 4.9), each with the client's correlation id and the server's request id.
 * <p>
 * Refusals are deferred while the refused transaction runs, so its rollback cannot remove them, and written by
 * {@link #endRequest()} once the request holds no connection. They are throttled (SV-052): at most one per user,
 * resource, action and outcome a minute, decided under that key's advisory lock in their own READ COMMITTED
 * transaction; a writer that finds the key's lock taken skips, so refusals never queue on it. A failing write is
 * logged with ids only and never changes the answer.
 * <p>
 * Action events (HOLD, RELEASE, SCAN) are written in the caller's transaction, never throttled, so they exist exactly
 * when the action committed.
 */
@Component
public class SecurityEventRecorder {

    private static final Logger log = LoggerFactory.getLogger(SecurityEventRecorder.class);
    /** The refusal events of the request this thread serves, until the request ends; null outside a request. */
    private static final ThreadLocal<List<SurveySecurityEvent>> DEFERRED = new ThreadLocal<>();
    /** survey-media spec A-19: one refusal event of a key a minute. */
    private static final Duration THROTTLE = Duration.ofMinutes(1);

    private final SurveySecurityEventDomainRepository events;
    private final MediaCountersRepository counters;
    private final TransactionTemplate throttledTransaction;
    private final IdGenerator<Long> snowflakes;
    private final MediaClock clock;

    public SecurityEventRecorder(SurveySecurityEventDomainRepository events, MediaCountersRepository counters,
                                 PlatformTransactionManager transactionManager,
                                 @Qualifier("Snowflake") IdGenerator<Long> snowflakes, MediaClock clock) {
        this.events = events;
        this.counters = counters;
        this.throttledTransaction = new TransactionTemplate(transactionManager);
        this.throttledTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.throttledTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.snowflakes = snowflakes;
        this.clock = clock;
    }

    /**
     * A staff caller was refused on an existing resource of the lead (survey-checklist BR-20, survey-media spec A-19):
     * written after completion and only when no event of the same user, resource, action and outcome exists in the last
     * minute. In a request it waits for the end of the request, when the request has released its connection: a refusal
     * never needs a second pooled connection while it holds one, so scripted refusals cannot starve the pool. Any other
     * caller has no such end, so there it is written when the caller's transaction ends.
     */
    public void refusedThrottled(String userId, String leadId, SecurityResourceType resourceType, String resourceId,
                                 SecurityAction action, SecurityOutcome outcome) {
        SurveySecurityEvent event = event(userId, leadId, resourceType, resourceId, action, outcome,
                CorrelationId.current());
        List<SurveySecurityEvent> ofRequest = DEFERRED.get();
        if (ofRequest != null) {
            ofRequest.add(event);
        } else if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    writeThrottled(event);
                }
            });
        } else {
            writeThrottled(event);
        }
    }

    /** The request's filter: from here to {@link #endRequest()} the refusals of this thread wait. */
    public void beginRequest() {
        DEFERRED.set(new ArrayList<>());
    }

    /** The request's filter, after the request, when its last transaction has given the connection back. */
    public void endRequest() {
        try {
            flushDeferred();
        } finally {
            DEFERRED.remove();
        }
    }

    /**
     * Writes the waiting refusal events, each throttled in its own short transaction (survey-media spec A-19). The photo
     * content read, which streams for a while after its transaction, calls it as soon as that transaction has ended.
     */
    public void flushDeferred() {
        List<SurveySecurityEvent> pending = DEFERRED.get();
        if (pending == null || pending.isEmpty()) {
            return;
        }
        List<SurveySecurityEvent> writing = List.copyOf(pending);
        pending.clear();
        writing.forEach(this::writeThrottled);
    }

    /**
     * survey-media spec A-19: an action event (HOLD, RELEASE, SCAN) in the caller's transaction, never throttled; the
     * worker passes its job id as the correlation id.
     */
    public void recordInTransaction(String userId, String leadId, SecurityResourceType resourceType,
                                    String resourceId, SecurityAction action, SecurityOutcome outcome,
                                    String correlationIdOrNull) {
        events.save(event(userId, leadId, resourceType, resourceId, action, outcome,
                correlationIdOrNull == null ? CorrelationId.current() : correlationIdOrNull));
    }

    private SurveySecurityEvent event(String userId, String leadId, SecurityResourceType resourceType,
                                      String resourceId, SecurityAction action, SecurityOutcome outcome,
                                      String correlationIdOrNull) {
        return new SurveySecurityEvent(snowflakes.generateId(), userId, leadId, resourceType, resourceId, action,
                outcome, correlationIdOrNull, clock.now(), RequestId.current());
    }

    private void writeThrottled(SurveySecurityEvent event) {
        try {
            throttledTransaction.executeWithoutResult(status -> {
                // survey-media spec A-19: a writer of the same key holds the lock and writes or finds the event: skip
                String resourceId = throttledResource(event);
                if (counters.tryLockEventKey(event.userId(), event.resourceType(), resourceId, event.action(),
                        event.outcome())
                        && !counters.hasRecentEvent(event.userId(), event.resourceType(), resourceId, event.action(),
                        event.outcome(), event.occurredAt().minus(THROTTLE))) {
                    events.save(event);
                }
            });
        } catch (RuntimeException e) {
            // Ids only: the answer stays the plain 404 or 403 (survey-checklist spec A-24, survey-media spec A-19)
            log.error("Could not write survey security event {} for lead {}", event.id(), event.leadId(), e);
        }
    }

    /**
     * The resource of the throttle key. A checkpoint is {@code <checklistId>:<takeoverNo>} and the caller chooses the
     * number, so all checkpoints of a checklist share its key; else counting numbers up would write a row for each.
     */
    private static String throttledResource(SurveySecurityEvent event) {
        String resourceId = event.resourceId();
        int separator = event.resourceType() == SecurityResourceType.CHECKPOINT ? resourceId.indexOf(':') : -1;
        return separator < 0 ? resourceId : resourceId.substring(0, separator);
    }
}
