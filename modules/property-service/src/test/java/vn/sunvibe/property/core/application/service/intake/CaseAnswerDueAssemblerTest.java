package vn.sunvibe.property.core.application.service.intake;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The cases that wait for an answer are read up to a limit (property-create paper-owner spec PL-39). */
class CaseAnswerDueAssemblerTest {

    private static final int LIMIT = 3;

    private static DuplicateCase item(String id) {
        return DuplicateCase.open(id, "01INTAKE", "01HOME", null, "P:" + id, "scope", null, CaseSignal.ADDRESS,
                Instant.parse("2026-12-24T02:00:00Z"));
    }

    /** Answers these candidates when it is asked for {@link #LIMIT} of them. */
    private static DuplicateCaseDomainRepository candidates(List<DuplicateCase> answer) {
        return (DuplicateCaseDomainRepository) Proxy.newProxyInstance(CaseAnswerDueAssemblerTest.class.getClassLoader(),
                new Class<?>[] {DuplicateCaseDomainRepository.class}, (proxy, called, args) -> {
                    assertEquals("findAnswerDueCandidates", called.getName());
                    assertEquals(LIMIT, args[1]);
                    return answer;
                });
    }

    /** By the rule, the second case has its answer. */
    private static final class Rule extends IntakeEvaluator {

        private Rule() {
            super(null, null, null, null, null, null, null, null, null);
        }

        @Override
        boolean answerDue(DuplicateCase item, CaseReads reads) {
            return !item.getId().equals("01SECOND");
        }
    }

    private static List<ILoggingEvent> logOf(List<String> candidates, List<String> due) {
        Logger logger = (Logger) LoggerFactory.getLogger(CaseAnswerDueAssembler.class);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        logger.addAppender(log);
        try {
            List<DuplicateCase> read = new CaseAnswerDueAssembler(candidates(candidates.stream()
                    .map(CaseAnswerDueAssemblerTest::item).toList()), new Rule(), new CaseListReads(null, null, null, null, null,
                    null, null, null, null, null, () -> { })).due(LIMIT);
            assertEquals(due, read.stream().map(DuplicateCase::getId).toList());
        } finally {
            logger.detachAppender(log);
        }
        return log.list;
    }

    @Test
    void answerDue_limit_warns() {
        List<ILoggingEvent> atTheLimit = logOf(List.of("01THIRD", "01SECOND", "01FIRST"), List.of("01THIRD", "01FIRST"));
        assertEquals(1, atTheLimit.size());
        assertEquals(Level.WARN, atTheLimit.getFirst().getLevel());
        String line = atTheLimit.getFirst().getFormattedMessage();
        assertTrue(line.contains(String.valueOf(LIMIT)), line);
        assertFalse(Stream.of("01THIRD", "01SECOND", "01FIRST", "01INTAKE", "01HOME").anyMatch(line::contains), line);

        assertEquals(List.of(), logOf(List.of("01SECOND", "01FIRST"), List.of("01FIRST")));
    }
}
