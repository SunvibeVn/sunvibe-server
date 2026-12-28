package vn.sunvibe.property.core.application.service.intake;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Side;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        return logOf(status, count, checks,
                new CaseListReads(null, null, null, null, null, null, null, null, null, null, () -> { }));
    }

    private static List<ILoggingEvent> logOf(CaseStatus status, int count, CaseAnswerChecks checks, CaseListReads reads) {
        InventoryCaseService service = new InventoryCaseService(null, null, stored(status, count), null, new NoneOpen(), null,
                null, checks, null, null, null, null, reads);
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

    /** A port that gives these answers by the name of the method, and no other. */
    private static <T> T answering(Class<T> port, Map<String, Object> answers) {
        return port.cast(Proxy.newProxyInstance(InventoryCaseListLogTest.class.getClassLoader(), new Class<?>[] {port},
                (proxy, called, args) -> {
                    assertTrue(answers.containsKey(called.getName()), called.getName());
                    return answers.get(called.getName());
                }));
    }

    private static InventoryIntake intake(String id, String survey) {
        return InventoryIntake.load(id, 1, "01LEAD" + id, 1, new IntakeSourceRef(survey, "a".repeat(64), RentalLayout.WHOLE,
                        AssetType.HOUSE, "20194", "1 pho a", null, null), IntakeStatus.OWNER_CONFIRMED, 1L, List.of(), null, List.of(),
                Map.of(), null, null, null, null, null, Instant.EPOCH, Instant.EPOCH);
    }

    /** The surveys of the asking intake, of the one that made the home and of a link: nobody can say who made one of them. */
    @Test
    void list_surveyWithoutVisitors_leftOutAndLogged() {
        SourceVisitorFacts known = new SourceVisitorFacts("01VISITOR", "01VISITOR");
        List<String> surveys = List.of("01ASKED", "01ORIGIN", "01LINKED");
        for (String unknown : surveys) {
            Map<String, SourceVisitorFacts> answers = surveys.stream().filter(survey -> !survey.equals(unknown))
                    .collect(Collectors.toMap(Function.identity(), survey -> known));
            CaseListReads reads = new CaseListReads(answering(InventoryIntakeDomainRepository.class, Map.of(
                    "findByIds", List.of(intake("01INTAKE", "01ASKED"), intake("01MADE", "01ORIGIN")),
                    "findLinkedPlacesOfHomes", List.of(new LinkedPlaceRow("01LINK", "01LEADLINK", "01LINKED", "01HOME", "20194",
                            AssetType.HOUSE, "2 pho b", null, null)))),
                    null, null, null, answering(InventoryReadRepository.class, Map.of("properties", List.of(new PropertyFacts("01HOME",
                            "SV-HOU-000001", "Home", "01OWNER", "HOUSE", null, "20194", "Ward", "1 Pho A", "1 pho a", null, null, 0,
                            "01MADE")))), null, null, null, answering(SourceVisitorPort.class, Map.of("visitors", answers)), null,
                    () -> { });

            List<ILoggingEvent> lines = logOf(CaseStatus.DECIDED, 1,
                    new CaseAnswerChecks(null, null, null, null, null, null, null, null, null), reads);

            assertEquals(List.of("CASE_SIDE_MISSING cases=1 first=[" + item(0).getId() + "]"),
                    lines.stream().map(ILoggingEvent::getFormattedMessage).toList(), unknown);
        }
    }

    private static IntakeLead lead(String id) {
        return new IntakeLead(id, "CODE", "QUALIFIED", "LONG_TERM_RENT", 1, null, Set.of(), "Ward", false);
    }

    /** The survey that each side's intake stands on: the asking one, the one that made the home, and a link. */
    private static final Map<String, String> SURVEY_BY_LEAD =
            Map.of("01LEAD01INTAKE", "01ASKED", "01LEAD01MADE", "01ORIGIN", "01LEADLINK", "01LINKED");

    /** One home with these sides, whose leads nobody holds; this lead stands on a newer survey, and this one survey has no answer. */
    private static CaseListReads sides(String surveyedAgain, String unanswered) {
        Map<String, SourceVisitorFacts> visits = Stream.concat(SURVEY_BY_LEAD.values().stream(), Stream.of("01NEWER"))
                .filter(survey -> !survey.equals(unanswered))
                .collect(Collectors.toMap(Function.identity(), survey -> new SourceVisitorFacts("01VISITOR", "01VISITOR")));
        return new CaseListReads(answering(InventoryIntakeDomainRepository.class, Map.of(
                "findByIds", List.of(intake("01INTAKE", "01ASKED"), intake("01MADE", "01ORIGIN")),
                "findLinkedPlacesOfHomes", List.of(new LinkedPlaceRow("01LINK", "01LEADLINK", "01LINKED", "01HOME", "20194",
                        AssetType.HOUSE, "2 pho b", null, null)))),
                null, null, null, answering(InventoryReadRepository.class, Map.of("properties", List.of(new PropertyFacts("01HOME",
                        "SV-HOU-000001", "Home", "01OWNER", "HOUSE", null, "20194", "Ward", "1 Pho A", "1 pho a", null, null, 0,
                        "01MADE")))), answering(IntakeTrailDomainRepository.class, Map.of("actorsOfLeads", Map.of())),
                answering(IntakeLeadPort.class, Map.of("systemFacts", SURVEY_BY_LEAD.keySet().stream()
                        .collect(Collectors.toMap(Function.identity(), InventoryCaseListLogTest::lead)))),
                answering(SourceStandingPort.class, Map.of("standings", SURVEY_BY_LEAD.entrySet().stream().collect(Collectors.toMap(
                        Map.Entry::getKey, survey -> new SourceStandingFacts(survey.getKey().equals(surveyedAgain) ? "01NEWER"
                                : survey.getValue(), true, null, List.of()))))),
                answering(SourceVisitorPort.class, Map.of("visitors", visits)), null, () -> { });
    }

    private static CaseAnswerChecks checks() {
        return new CaseAnswerChecks(null, null, null, null, null, null, null, null, null);
    }

    /** One side's lead stands on a newer survey than its intake does, and nobody can say who made that one. */
    @Test
    void list_newerSurveyWithoutVisitors_leftOutAndLogged() {
        for (String surveyedAgain : SURVEY_BY_LEAD.keySet()) {
            List<ILoggingEvent> lines = logOf(CaseStatus.DECIDED, 1, checks(), sides(surveyedAgain, "01NEWER"));

            assertEquals(List.of("CASE_SIDE_MISSING cases=1 first=[" + item(0).getId() + "]"),
                    lines.stream().map(ILoggingEvent::getFormattedMessage).toList(), surveyedAgain);
        }
    }

    private static boolean worked(String surveyedAgain, String unanswered) {
        return checks().workedEitherSide(item(0), new IntakeActor(new IntakeViewer(USER, true), false, true, true),
                sides(surveyedAgain, unanswered).of(List.of(item(0))), new HashMap<>());
    }

    /** A survey of which nobody can say who made it, of an intake or the newer one of its lead, counts as made by whoever asks. */
    @Test
    void workedEitherSide_surveyWithoutVisitors_everybody() {
        SURVEY_BY_LEAD.forEach((lead, survey) -> {
            assertFalse(worked(lead, "none"), lead);
            assertTrue(worked(lead, survey), survey);
            assertTrue(worked(lead, "01NEWER"), lead);
        });
    }
}
