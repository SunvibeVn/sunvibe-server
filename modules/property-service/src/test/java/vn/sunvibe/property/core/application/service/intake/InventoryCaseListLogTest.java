package vn.sunvibe.property.core.application.service.intake;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Side;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** One line in the log says how many cases the staff list read, and one how many it left out because a side is missing. */
class InventoryCaseListLogTest {

    private static final String USER = "01READER";

    private static DuplicateCase item(int number) {
        String id = String.format("01CASE%05d", number);
        return DuplicateCase.open(id, "01INTAKE", "01HOME", null, "P:" + id, "scope", null, CaseSignal.ADDRESS,
                Instant.parse("2026-12-24T02:00:00Z"));
    }

    /** Answers so many cases for this status and for no other question. */
    private static DuplicateCaseDomainRepository stored(CaseStatus status, int count) {
        List<DuplicateCase> items = IntStream.range(0, count).mapToObj(InventoryCaseListLogTest::item).toList();
        return (DuplicateCaseDomainRepository) Proxy.newProxyInstance(InventoryCaseListLogTest.class.getClassLoader(),
                new Class<?>[] {DuplicateCaseDomainRepository.class}, (proxy, called, args) -> {
                    assertEquals("findByStatus", called.getName());
                    assertEquals(status, args[0]);
                    return items;
                });
    }

    /** No case has a side that stands, so none of them is open by the rule. */
    private static final class NoneOpen extends IntakeEvaluator {

        private NoneOpen() {
            super(null, null, null, null, null, null, null, null, null);
        }

        @Override
        CaseFacts caseFacts(DuplicateCase item, CaseReads reads) {
            return new CaseFacts(item, new Side(item.getIntakeId(), false, false, null, null), null, null);
        }
    }

    /** The reader worked a side of every case, so the page needs no row. */
    private static final class AllWorked extends CaseAnswerChecks {

        private AllWorked() {
            super(null, null, null, null, null, null, null, null, null);
        }

        @Override
        boolean sidesKnown(DuplicateCase item, CaseReads reads) {
            return true;
        }

        @Override
        boolean workedEitherSide(DuplicateCase item, IntakeActor actor, CaseReads reads, Map<String, Boolean> workedByLead) {
            return true;
        }
    }

    /** No case has both of its sides. */
    private static final class SideMissing extends CaseAnswerChecks {

        private SideMissing() {
            super(null, null, null, null, null, null, null, null, null);
        }

        @Override
        boolean sidesKnown(DuplicateCase item, CaseReads reads) {
            return false;
        }
    }

    private static List<ILoggingEvent> logOf(CaseStatus status, int count) {
        return logOf(status, count, new AllWorked());
    }

    private static List<ILoggingEvent> logOf(CaseStatus status, int count, CaseAnswerChecks checks) {
        InventoryCaseService service = new InventoryCaseService(null, null, stored(status, count), null, new NoneOpen(), null,
                null, checks, null, null, null, null,
                new CaseListReads(null, null, null, null, null, null, null, null, null, null, () -> { }));
        Logger logger = (Logger) LoggerFactory.getLogger(InventoryCaseService.class);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        logger.addAppender(log);
        try {
            assertEquals(0, service.list(new IntakeActor(new IntakeViewer(USER, true), false, true, true), status.name(), 0, 20)
                    .totalElements());
        } finally {
            logger.detachAppender(log);
        }
        return log.list;
    }

    /** The whole line is compared: it holds no id of a case or a person. */
    @Test
    void list_fromAThousandCasesOn_oneLineWithStatusAndCount() {
        for (CaseStatus status : List.of(CaseStatus.OPEN, CaseStatus.DECIDED)) {
            for (int count : List.of(1000, 1001)) {
                List<ILoggingEvent> lines = logOf(status, count);
                assertEquals(List.of("CASE_LIST_SIZE status=" + status + " cases=" + count),
                        lines.stream().map(ILoggingEvent::getFormattedMessage).toList());
                assertEquals(Level.INFO, lines.getFirst().getLevel());
            }
            assertEquals(List.of(), logOf(status, 999));
        }
    }

    /** The whole line is compared: the count and the ids of cases, twenty at most. The parts of a long list share the line. */
    @Test
    void list_casesWithoutASide_oneWarningWithCountAndFirstIds() {
        for (int count : List.of(1, 20, 21, 501)) {
            List<ILoggingEvent> lines = logOf(CaseStatus.DECIDED, count, new SideMissing());
            List<String> first = IntStream.range(0, Math.min(count, 20)).mapToObj(number -> item(number).getId()).toList();
            assertEquals(List.of("CASE_SIDE_MISSING cases=" + count + " first=" + first),
                    lines.stream().map(ILoggingEvent::getFormattedMessage).toList());
            assertEquals(Level.WARN, lines.getFirst().getLevel());
        }
        assertEquals(List.of(), logOf(CaseStatus.OPEN, 1, new SideMissing()), "a case that reads closed is not in the list anyway");
    }
}
