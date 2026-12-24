package vn.sunvibe.acquisition.core.application.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffNoticePort;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkKind;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkNotice;
import vn.sunvibe.acquisition.core.application.shared.external.survey.LeadSurveyPort;
import vn.sunvibe.acquisition.core.application.usecase.WorkNoticeUseCase;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNotice;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeKind;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeState;
import vn.sunvibe.acquisition.core.domain.policy.notice.NewWorkPolicy;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadActivityDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.WorkNoticeStateDomainRepository;
import vn.sunvibe.shared.time.AppClock;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * A run is one transaction under the lock of the state row (acquisition-owner-lead-queue-ui spec 9.2): the notices, the
 * counts of the day and the time read so far commit together or not at all, so a failure is announced by the next run and
 * nothing twice. It catches nothing for that reason. No lead is locked. The log has numbers only (DS-25).
 */
@Slf4j
@Service
public class WorkNoticeService implements WorkNoticeUseCase {

    /** An entry gets its time before its transaction commits; the wait lets slow ones arrive. */
    private static final Duration SETTLE_TIME = Duration.ofMinutes(2);
    /** After an outage, older work is left to the lead list (DS-D13). */
    private static final Duration LONGEST_LOOK_BACK = Duration.ofDays(3);
    static final int PAGE_SIZE = 500;
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    private final WorkNoticeStateDomainRepository states;
    private final OwnerLeadActivityDomainRepository activities;
    private final OwnerLeadDomainRepository leads;
    private final LeadSurveyPort surveys;
    private final StaffNoticePort notices;
    private final boolean enabled;
    private final int maxPerDay;
    private final Supplier<Instant> clock;

    @Autowired
    public WorkNoticeService(WorkNoticeStateDomainRepository states, OwnerLeadActivityDomainRepository activities,
                             OwnerLeadDomainRepository leads, LeadSurveyPort surveys, StaffNoticePort notices,
                             @Value("${app.acquisition.work-notice.enabled:false}") boolean enabled,
                             @Value("${app.acquisition.work-notice.max-per-day:120}") int maxPerDay) {
        this(states, activities, leads, surveys, notices, enabled, maxPerDay, AppClock::currentUTC);
    }

    WorkNoticeService(WorkNoticeStateDomainRepository states, OwnerLeadActivityDomainRepository activities,
                      OwnerLeadDomainRepository leads, LeadSurveyPort surveys, StaffNoticePort notices, boolean enabled,
                      int maxPerDay, Supplier<Instant> clock) {
        this.states = states;
        this.activities = activities;
        this.leads = leads;
        this.surveys = surveys;
        this.notices = notices;
        this.enabled = enabled;
        this.maxPerDay = maxPerDay;
        this.clock = clock;
    }

    @Transactional
    @Override
    public void run() {
        states.lockForRun().ifPresent(this::run);
    }

    private void run(WorkNoticeState state) {
        // as PostgreSQL stores it, so the time read back is the time compared
        Instant now = clock.get().truncatedTo(ChronoUnit.MICROS);
        Instant end = now.minus(SETTLE_TIME);
        if (!enabled) {
            if (state.coveredUntil().isPresent()) {
                state.stop();
                states.save(state);
            }
            return;
        }
        if (state.coveredUntil().isEmpty()) {
            state.coverUntil(end);
            states.save(state);
            return;
        }
        state.startDay(now.atZone(VIETNAM).toLocalDate());
        if (state.isFull(maxPerDay)) {
            return;
        }
        Instant start = later(state.coveredUntil().get(), now.minus(LONGEST_LOOK_BACK));
        if (!end.isAfter(start)) {
            return;
        }
        List<OwnerLeadActivity> entries = activities.findNewWork(start, end, PAGE_SIZE);
        if (!entries.isEmpty()) {
            announce(entries, state);
        }
        state.coverUntil(entries.size() < PAGE_SIZE ? end : entries.getLast().getOccurredAt());
        states.save(state);
    }

    private void announce(List<OwnerLeadActivity> entries, WorkNoticeState state) {
        Set<OwnerLeadId> ids = entries.stream().map(OwnerLeadActivity::getLeadId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, OwnerLead> now = new HashMap<>();
        leads.findAllById(ids).forEach(lead -> now.put(lead.getId().getValue(), lead));
        Set<String> awaitingReview = awaitingReview(entries, now);
        List<String> managers = notices.managerIds();
        if (managers.isEmpty() && NewWorkPolicy.needsAManager(entries, now, awaitingReview)) {
            log.warn("New work waits for a sales leader or manager, but no such account may sign in");
        }

        Map<WorkNoticeKind, Integer> written = new EnumMap<>(WorkNoticeKind.class);
        int refused = 0;
        int overTheLimit = 0;
        for (WorkNotice notice : NewWorkPolicy.noticesFor(entries, now, awaitingReview, managers)) {
            if (!state.mayWrite(notice.kind(), maxPerDay)) {
                overTheLimit++;
            } else if (notices.send(new StaffWorkNotice(notice.userId(), StaffWorkKind.valueOf(notice.kind().name()),
                    notice.requestCodes()))) {
                state.wrote(notice.kind());
                written.merge(notice.kind(), 1, Integer::sum);
            } else {
                refused++;
            }
        }
        log.info("Work notices written: assigned={} reviews={} unassigned={}; no notice possible: {}",
                written.getOrDefault(WorkNoticeKind.LEAD_ASSIGNED, 0),
                written.getOrDefault(WorkNoticeKind.SURVEY_REVIEW_WAITING, 0),
                written.getOrDefault(WorkNoticeKind.LEAD_UNASSIGNED, 0), refused);
        if (overTheLimit > 0) {
            log.warn("Work notices over the limit of the day, not announced: {}", overTheLimit);
        }
    }

    /** The leads whose survey is still submitted; asked only for those whose status allows it (DS-D12). */
    private Set<String> awaitingReview(List<OwnerLeadActivity> entries, Map<String, OwnerLead> now) {
        return entries.stream()
                .filter(entry -> entry.getType() == OwnerLeadActivityType.CHECKLIST_SUBMITTED)
                .map(entry -> entry.getLeadId().getValue())
                .distinct()
                .filter(id -> now.containsKey(id) && NewWorkPolicy.canAwaitReview(now.get(id)))
                .filter(id -> surveys.surveyState(id, now.get(id).getIntentCycle()).hasSubmitted())
                .collect(Collectors.toSet());
    }

    private static Instant later(Instant one, Instant other) {
        return one.isAfter(other) ? one : other;
    }
}
