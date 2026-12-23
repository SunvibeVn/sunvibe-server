package vn.sunvibe.acquisition.core.application.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkKind;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkNotice;
import vn.sunvibe.acquisition.core.application.shared.external.survey.SurveyState;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeKind;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeState;
import vn.sunvibe.acquisition.core.testsupport.InMemoryOwnerLeadActivityRepository;
import vn.sunvibe.acquisition.core.testsupport.InMemoryOwnerLeadRepository;
import vn.sunvibe.acquisition.core.testsupport.InMemoryWorkNoticeStateRepository;
import vn.sunvibe.acquisition.core.testsupport.OwnerLeadFixture;
import vn.sunvibe.acquisition.core.testsupport.RecordingLeadSurveyPort;
import vn.sunvibe.acquisition.core.testsupport.RecordingStaffNoticePort;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkKind.*;

/** acquisition-owner-lead-queue-ui DS-20 to DS-25, DS-27: one run, what it covers and what it writes. */
class WorkNoticeServiceTest {

    /** 12:00 in Vietnam. */
    private static final Instant NOON = Instant.parse("2026-12-24T05:00:00Z");
    private static final Duration SETTLE = Duration.ofMinutes(2);
    private static final String SALE = "SALE-1";
    private static final String LEADER = "LEADER-1";
    private static final int LIMIT = 120;

    private final AtomicReference<Instant> now = new AtomicReference<>(NOON);
    private final InMemoryWorkNoticeStateRepository states = new InMemoryWorkNoticeStateRepository();
    private final InMemoryOwnerLeadRepository leads = new InMemoryOwnerLeadRepository();
    private final InMemoryOwnerLeadActivityRepository activities = new InMemoryOwnerLeadActivityRepository();
    private final RecordingLeadSurveyPort surveys = new RecordingLeadSurveyPort(leads);
    private final RecordingStaffNoticePort notices = new RecordingStaffNoticePort();
    private final Logger logger = (Logger) LoggerFactory.getLogger("vn.sunvibe.acquisition");
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Level levelBefore;
    private long ids;

    @BeforeEach
    void readTheLog() {
        logs.start();
        logger.addAppender(logs);
        // A Spring test of the same run may have raised the level
        levelBefore = logger.getLevel();
        logger.setLevel(Level.DEBUG);
    }

    @AfterEach
    void leaveTheLog() {
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
    }

    private WorkNoticeService service(boolean enabled, int maxPerDay) {
        return new WorkNoticeService(states, activities, leads, surveys, notices, enabled, maxPerDay, now::get);
    }

    private void run() {
        service(true, LIMIT).run();
    }

    @Test
    void run_firstTimeOn_coversFromNow_writesNothing() {
        assigned(SALE, NOON.minus(Duration.ofMinutes(10)));

        run();

        assertTrue(notices.written.isEmpty());
        assertEquals(Optional.of(NOON.minus(SETTLE)), states.stored().coveredUntil());
    }

    /** The database keeps microseconds: a finer time would come back as another one. */
    @Test
    void run_clockWithNanoseconds_storesWholeMicroseconds() {
        now.set(NOON.plusNanos(1_600));

        run();

        assertEquals(Optional.of(NOON.plusNanos(1_000).minus(SETTLE)), states.stored().coveredUntil());
    }

    @Test
    void run_off_forgetsTheTime_thenOn_startsAnew() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        assigned(SALE, NOON.minus(Duration.ofMinutes(10)));

        service(false, LIMIT).run();
        assertEquals(Optional.empty(), states.stored().coveredUntil());
        assertEquals(1, states.saveCount);
        service(false, LIMIT).run();
        assertEquals(1, states.saveCount, "nothing left to forget");

        now.set(NOON.plus(Duration.ofMinutes(15)));
        run();
        now.set(NOON.plus(Duration.ofMinutes(30)));
        run();

        assertTrue(notices.written.isEmpty(), "the work of the time it was off is never announced");
    }

    @Test
    void run_offAndOnBetweenTwoRuns_isNoPause() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        assigned(SALE, NOON.minus(Duration.ofMinutes(10)));

        // No run met the switch while it was off.
        run();

        assertEquals(1, notices.written.size());
    }

    @Test
    void run_fiveDaysWithoutAServer_looksBackThreeDays() {
        covered(NOON.minus(Duration.ofDays(5)));
        assigned(SALE, NOON.minus(Duration.ofDays(3)).minusSeconds(1));
        OwnerLead announced = assigned(SALE, NOON.minus(Duration.ofDays(3)).plusSeconds(1));

        run();

        assertEquals(List.of(new StaffWorkNotice(SALE, LEAD_ASSIGNED, List.of(code(announced)))), notices.written);
    }

    @Test
    void run_secondRun_writesNothing() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        assigned(SALE, NOON.minus(Duration.ofMinutes(10)));
        assigned(SALE, NOON.minus(SETTLE));

        run();
        assertEquals(1, notices.written.size());
        assertEquals(2, notices.written.getFirst().requestCodes().size(), "the end of the time read is part of it");
        now.set(NOON.plus(Duration.ofMinutes(15)));
        run();

        assertEquals(1, notices.written.size());
        assertEquals(Optional.of(now.get().minus(SETTLE)), states.stored().coveredUntil());
    }

    @Test
    void run_slowerClock_endsWithoutChange() {
        covered(NOON);
        assigned(SALE, NOON.minus(Duration.ofMinutes(1)));

        run();

        assertTrue(notices.written.isEmpty());
        assertEquals(Optional.of(NOON), states.stored().coveredUntil());
        assertEquals(0, states.saveCount);
    }

    @Test
    void run_stateTakenByAnother_endsWithoutReading() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        assigned(SALE, NOON.minus(Duration.ofMinutes(10)));
        states.taken = true;

        run();

        assertTrue(notices.written.isEmpty());
        assertEquals(0, states.saveCount);
        assertTrue(activities.newWorkLimits().isEmpty(), "the History is not read");
    }

    @Test
    void run_fiveLeftNineDue_writesFive_assignedFirst_oneWarning() {
        states.save(WorkNoticeState.load(NOON.minus(Duration.ofMinutes(15)), LocalDate.of(2026, 12, 24), 5, 0));
        notices.managers.addAll(List.of("M-1", "M-2", "M-3"));
        unassigned(NOON.minus(Duration.ofMinutes(12)));
        surveySent(SALE, NOON.minus(Duration.ofMinutes(11)));
        for (int i = 1; i <= 3; i++) {
            assigned("SALE-" + i, NOON.minus(Duration.ofMinutes(10)));
        }

        service(true, 10).run();

        assertEquals(List.of(LEAD_ASSIGNED, LEAD_ASSIGNED, LEAD_ASSIGNED, SURVEY_REVIEW_WAITING, SURVEY_REVIEW_WAITING),
                notices.written.stream().map(StaffWorkNotice::kind).toList());
        assertEquals(10, states.stored().notices());
        assertEquals(1, count("over the limit of the day, not announced: 4"));
        assertEquals(1, count("over the limit"));
    }

    @Test
    void run_unassignedAtHalf_otherKindsGoOn() {
        states.save(WorkNoticeState.load(NOON.minus(Duration.ofMinutes(15)), LocalDate.of(2026, 12, 24), 5, 5));
        notices.managers.add(LEADER);
        unassigned(NOON.minus(Duration.ofMinutes(12)));
        surveySent(SALE, NOON.minus(Duration.ofMinutes(11)));
        assigned(SALE, NOON.minus(Duration.ofMinutes(10)));

        service(true, 10).run();

        assertEquals(List.of(LEAD_ASSIGNED, SURVEY_REVIEW_WAITING),
                notices.written.stream().map(StaffWorkNotice::kind).toList());
        assertEquals(5, states.stored().unassignedNotices());
    }

    @Test
    void run_limitReached_writesNothing_nextDayAnnouncesIt() {
        Instant covered = NOON.minus(Duration.ofMinutes(15));
        states.save(WorkNoticeState.load(covered, LocalDate.of(2026, 12, 24), 10, 0));
        OwnerLead lead = assigned(SALE, NOON.minus(Duration.ofMinutes(10)));

        service(true, 10).run();
        assertTrue(notices.written.isEmpty());
        assertEquals(Optional.of(covered), states.stored().coveredUntil());

        // 07:00 of the next day in Vietnam
        now.set(Instant.parse("2026-12-25T00:00:00Z"));
        service(true, 10).run();

        assertEquals(List.of(new StaffWorkNotice(SALE, LEAD_ASSIGNED, List.of(code(lead)))), notices.written);
        assertEquals(1, states.stored().notices());
        assertEquals(LocalDate.of(2026, 12, 25), states.stored().countedOn());
    }

    @Test
    void run_refusedNotice_takesNoPlace_theNextMovesUp() {
        states.save(WorkNoticeState.load(NOON.minus(Duration.ofMinutes(15)), LocalDate.of(2026, 12, 24), 9, 0));
        assigned("SALE-1", NOON.minus(Duration.ofMinutes(10)));
        assigned("SALE-2", NOON.minus(Duration.ofMinutes(9)));
        assigned("SALE-3", NOON.minus(Duration.ofMinutes(8)));
        notices.refused.add("SALE-1");

        service(true, 10).run();

        assertEquals(List.of("SALE-2"), notices.written.stream().map(StaffWorkNotice::userId).toList());
        assertEquals(10, states.stored().notices());
    }

    @Test
    void run_moreThanAPage_goesOnAfterThem() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        Instant first = NOON.minus(Duration.ofMinutes(12));
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < 502; i++) {
            codes.add(code(assigned(SALE, first.plusMillis(i))));
        }

        run();
        assertEquals(codes.subList(0, 500), notices.written.getFirst().requestCodes());
        assertEquals(Optional.of(first.plusMillis(499)), states.stored().coveredUntil());
        run();

        assertEquals(codes, notices.written.stream().flatMap(notice -> notice.requestCodes().stream()).toList());
        assertEquals(Optional.of(NOON.minus(SETTLE)), states.stored().coveredUntil());
        assertEquals(List.of(500, 500), activities.newWorkLimits());
    }

    @Test
    void run_lastTwoMinutes_waitForTheNextRun() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        OwnerLead lead = assigned(SALE, NOON.minus(SETTLE).plusMillis(1));

        run();
        assertTrue(notices.written.isEmpty());

        now.set(NOON.plus(Duration.ofMinutes(15)));
        run();
        assertEquals(List.of(code(lead)), notices.written.getFirst().requestCodes());
    }

    @Test
    void run_surveyState_isAskedOnlyWhereAReviewCanWait() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        notices.managers.add(LEADER);
        OwnerLead waiting = surveySent(SALE, NOON.minus(Duration.ofMinutes(10)));
        surveys.withState(new SurveyState(false, false, true, false));
        entry(OwnerLeadActivityType.CHECKLIST_SUBMITTED, stored(OwnerLeadStatus.QUALIFIED, SALE), SALE, null,
                NOON.minus(Duration.ofMinutes(9)));
        assigned(SALE, NOON.minus(Duration.ofMinutes(8)));

        run();

        assertEquals(List.of(waiting.getId().getValue()),
                surveys.stateQuestions().stream().map(RecordingLeadSurveyPort.Call::leadId).toList());
        assertEquals(1, notices.written.stream().filter(notice -> notice.kind() == SURVEY_REVIEW_WAITING).count());
        assertTrue(leads.lockLog().isEmpty(), "no lead is locked");
    }

    @Test
    void run_surveyDecidedMeanwhile_isNotTold() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        notices.managers.add(LEADER);
        surveySent(SALE, NOON.minus(Duration.ofMinutes(10)));
        surveys.withState(SurveyState.NONE);

        run();

        assertTrue(notices.written.isEmpty());
    }

    @Test
    void run_log_hasNoCodeAndNoId() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        notices.managers.add(LEADER);
        OwnerLead given = assigned(SALE, NOON.minus(Duration.ofMinutes(10)));
        OwnerLead fresh = unassigned(NOON.minus(Duration.ofMinutes(9)));
        assigned("SALE-9", NOON.minus(Duration.ofMinutes(8)));
        notices.refused.add("SALE-9");

        run();

        assertEquals(1, count("assigned=1 reviews=0 unassigned=1; no notice possible: 1"), lines().toString());
        for (String text : List.of("SV-", SALE, LEADER, "SALE-9", given.getId().getValue(), fresh.getId().getValue())) {
            assertEquals(0, count(text), text);
        }
    }

    @Test
    void run_noManager_warnsOnce() {
        covered(NOON.minus(Duration.ofMinutes(15)));
        assigned(SALE, NOON.minus(Duration.ofMinutes(12)));
        run();
        assertEquals(0, count("no such account"), "nothing waits for a manager");

        now.set(NOON.plus(Duration.ofMinutes(15)));
        unassigned(NOON);
        surveySent(SALE, NOON);
        run();

        assertEquals(1, count("no such account"));
    }

    @Test
    void kinds_areTheSameThree() {
        assertEquals(Stream.of(WorkNoticeKind.values()).map(Enum::name).toList(),
                Stream.of(StaffWorkKind.values()).map(Enum::name).toList());
    }

    private void covered(Instant until) {
        states.save(WorkNoticeState.load(until, null, 0, 0));
        states.saveCount = 0;
    }

    private OwnerLead stored(OwnerLeadStatus status, String holder) {
        OwnerLead lead = OwnerLeadFixture.newLead(status, holder, "20194", OwnerLeadFixture.LONG_AGO);
        leads.save(lead);
        return lead;
    }

    private OwnerLead assigned(String holder, Instant at) {
        OwnerLead lead = stored(OwnerLeadStatus.ASSIGNED, holder);
        entry(OwnerLeadActivityType.ASSIGNED, lead, "SOMEBODY", holder, at);
        return lead;
    }

    private OwnerLead unassigned(Instant at) {
        OwnerLead lead = stored(OwnerLeadStatus.NEW, null);
        entry(OwnerLeadActivityType.SUBMITTED, lead, null, null, at);
        return lead;
    }

    private OwnerLead surveySent(String holder, Instant at) {
        OwnerLead lead = stored(OwnerLeadStatus.SURVEY_SCHEDULED, holder);
        entry(OwnerLeadActivityType.CHECKLIST_SUBMITTED, lead, holder, null, at);
        surveys.withState(new SurveyState(false, false, true, false));
        return lead;
    }

    private void entry(OwnerLeadActivityType type, OwnerLead lead, String actor, String to, Instant at) {
        activities.save(OwnerLeadActivity.load(++ids, lead.getId(), type, actor, null, null, null, to, null, null, null, at,
                null, null, null));
    }

    private static String code(OwnerLead lead) {
        return lead.getRequestCode().getValue();
    }

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** The lines of the module's log that hold this text. */
    private long count(String text) {
        return lines().stream().filter(line -> line.contains(text)).count();
    }
}
