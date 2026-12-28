package vn.sunvibe.acquisition.core.application.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.acquisition.core.application.query.ConsentView;
import vn.sunvibe.acquisition.core.application.query.DuplicateCandidateView;
import vn.sunvibe.acquisition.core.application.query.IntentChangeView;
import vn.sunvibe.acquisition.core.application.query.LeadActivityPageView;
import vn.sunvibe.acquisition.core.application.query.LeadActivityView;
import vn.sunvibe.acquisition.core.application.query.LeadIntentChangePageView;
import vn.sunvibe.acquisition.core.application.query.LeadListQuery;
import vn.sunvibe.acquisition.core.application.query.LeadScope;
import vn.sunvibe.acquisition.core.application.query.OwnerLeadDetail;
import vn.sunvibe.acquisition.core.application.query.OwnerLeadSummary;
import vn.sunvibe.acquisition.core.application.shared.LeadVisibility;
import vn.sunvibe.acquisition.core.application.shared.StaffNames;
import vn.sunvibe.acquisition.core.application.shared.external.staff.LeadAssigneeDirectoryPort;
import vn.sunvibe.acquisition.core.application.usecase.OwnerLeadQueryUseCase;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentRecord;
import vn.sunvibe.acquisition.core.domain.model.lead.GeoPoint;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadAccess;
import vn.sunvibe.acquisition.core.domain.model.lead.LeadViewer;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.model.log.OwnerLeadAccessLog;
import vn.sunvibe.acquisition.core.domain.repository.ConsentRecordDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.DuplicateCandidateDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.LeadSearchCriteria;
import vn.sunvibe.acquisition.core.domain.repository.LeadActivitySlice;
import vn.sunvibe.acquisition.core.domain.repository.LeadIntentChangeSlice;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadAccessLogDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadActivityDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadIntentChangeDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.PageResult;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Use Case Implementation - OwnerLeadQueryService
 * <p>
 * Lists and opens owner leads for staff. Every lookup goes through {@link LeadVisibility}; duplicate candidates are
 * counted and shown only when the viewer can see them (acquisition-owner-lead-queue C-17). Opening a lead, or a page
 * of its History or of its older requirement changes, writes one access-log row in the same transaction
 * (acquisition-owner-lead-queue BR-7, survey-schedule BR-5); listing writes nothing. Staff names
 * (acquisition-owner-lead-queue-ui C-18) are looked up once per answer, only for ids of rows the viewer may see.
 */
@Service
@Transactional
public class OwnerLeadQueryService implements OwnerLeadQueryUseCase {

    /** Rows of one page of the History (history-pages spec HP-D2). */
    static final int HISTORY_PAGE_SIZE = 50;
    /** Requirement changes the detail carries, and those of one older page (intent-changes-limit spec IC-D1, IC-D3). */
    static final int INTENT_CHANGES_SHOWN = 20;
    /** Names no row: generated ids are positive. */
    private static final long NO_ROW = -1;

    private final OwnerLeadDomainRepository leads;
    private final OwnerLeadActivityDomainRepository activities;
    private final OwnerLeadIntentChangeDomainRepository intentChanges;
    private final OwnerLeadAccessLogDomainRepository accessLogs;
    private final DuplicateCandidateDomainRepository duplicateCandidates;
    private final ConsentRecordDomainRepository consents;
    private final LeadVisibility visibility;
    private final StaffNames staffNames;
    private final IdGenerator<Long> idGenerator;

    public OwnerLeadQueryService(OwnerLeadDomainRepository leads, OwnerLeadActivityDomainRepository activities,
                                 OwnerLeadIntentChangeDomainRepository intentChanges,
                                 OwnerLeadAccessLogDomainRepository accessLogs,
                                 DuplicateCandidateDomainRepository duplicateCandidates,
                                 ConsentRecordDomainRepository consents, LeadVisibility visibility,
                                 LeadAssigneeDirectoryPort assigneeDirectory,
                                 @Qualifier("Snowflake") IdGenerator<Long> idGenerator) {
        this.leads = leads;
        this.activities = activities;
        this.intentChanges = intentChanges;
        this.accessLogs = accessLogs;
        this.duplicateCandidates = duplicateCandidates;
        this.consents = consents;
        this.visibility = visibility;
        this.staffNames = new StaffNames(assigneeDirectory);
        this.idGenerator = idGenerator;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<OwnerLeadSummary> list(LeadViewer viewer, LeadListQuery query) {
        // acquisition-owner-lead-queue BR-1: a SALE sees only the leads assigned to them, whatever scope was asked for.
        // acquisition-owner-lead-queue-ui C-27: only a viewer of everything, asking for scope all, may pick the
        // assignee; the value of the request never replaces the own id of a SALE.
        Optional<String> assignee;
        if (viewer.access() == LeadAccess.OWN || query.scope() == LeadScope.MINE) {
            assignee = Optional.of(viewer.userId());
        } else if (query.scope() == LeadScope.ALL) {
            assignee = Optional.ofNullable(query.assigneeUserIdOrNull());
        } else {
            assignee = Optional.empty();
        }
        Set<OwnerLeadStatus> statuses = query.statuses();
        if (query.scope() == LeadScope.UNASSIGNED) {
            // Unassigned means status NEW; a status filter without NEW leaves nothing to show
            if (!statuses.isEmpty() && !statuses.contains(OwnerLeadStatus.NEW)) {
                return new PageResult<>(List.of(), query.page(), query.size(), 0);
            }
            statuses = Set.of(OwnerLeadStatus.NEW);
        }
        PageResult<OwnerLead> page = leads.search(
                new LeadSearchCriteria(assignee, statuses, Optional.ofNullable(query.wardCodeOrNull()),
                        Optional.ofNullable(query.requestCodeOrNull()), AppClock.currentUTC()),
                query.page(), query.size());

        List<OwnerLeadId> ids = page.items().stream().map(OwnerLead::getId).toList();
        Set<OwnerLeadId> withCandidate = ids.isEmpty() ? Set.of()
                : duplicateCandidates.leadIdsWithVisibleCandidate(ids, LeadVisibility.candidateViewer(viewer));
        // One name lookup for the whole page, only for assignees of leads the viewer already sees
        Map<String, String> names = staffNames
                .lookup(page.items().stream().map(OwnerLead::getAssignedUserId).toList());
        // acquisition-owner-lead-queue-ui C-49: one grouped activity query for the whole page, none for an empty one
        Map<OwnerLeadId, Instant> latest = ids.isEmpty() ? Map.of() : activities.findLatestOccurredAt(ids);
        List<OwnerLeadSummary> items = page.items().stream()
                .map(lead -> OwnerLeadSummary.of(lead, withCandidate.contains(lead.getId()), names,
                        latest.get(lead.getId())))
                .toList();
        return new PageResult<>(items, page.page(), page.size(), page.totalElements());
    }

    @Override
    public OwnerLeadDetail get(LeadViewer viewer, String leadId) {
        OwnerLead lead = visibility.requireVisible(viewer, leadId);
        recordAccess(viewer, lead);

        List<DuplicateCandidateView> candidates = duplicateCandidates
                .findVisibleCandidates(lead.getId(), LeadVisibility.candidateViewer(viewer)).stream()
                .map(DuplicateCandidateView::of)
                .toList();
        // acquisition-owner-lead-queue C-17: the lead this one repeats is named only when the viewer can see it
        String duplicateOf = lead.getDuplicateOfLeadId() == null ? null
                : visibility.findVisible(viewer, lead.getDuplicateOfLeadId().getValue())
                        .map(original -> original.getId().getValue())
                        .orElse(null);
        ConsentRecord consent = consents.findById(lead.getConsentRecordId())
                .orElseThrow(() -> new IllegalStateException("The consent record of a lead is missing."));
        LeadIntentChangeSlice newest = intentChanges.findNewest(lead.getId(), INTENT_CHANGES_SHOWN);
        List<OwnerLeadIntentChange> changes = newest.items().reversed();
        // One name lookup for the assignee and the requirement changes the answer carries
        List<String> staffIds = new ArrayList<>();
        staffIds.add(lead.getAssignedUserId());
        changes.forEach(change -> staffIds.add(change.getActorUserId()));
        Map<String, String> names = staffNames.lookup(staffIds);
        List<IntentChangeView> changeViews = changes.stream().map(change -> IntentChangeView.of(change, names))
                .toList();
        return detail(lead, candidates, duplicateOf, consent, changeViews, newest.totalElements(), names);
    }

    @Override
    public LeadActivityPageView history(LeadViewer viewer, String leadId, String cursorOrNull) {
        OwnerLead lead = visibility.requireVisible(viewer, leadId);
        recordAccess(viewer, lead);

        // One row more than the page tells whether an older one exists
        LeadActivitySlice slice = activities.findNewestFirst(lead.getId(), rowIdOf(cursorOrNull),
                HISTORY_PAGE_SIZE + 1);
        boolean hasMore = slice.items().size() > HISTORY_PAGE_SIZE;
        List<OwnerLeadActivity> rows = hasMore ? slice.items().subList(0, HISTORY_PAGE_SIZE) : slice.items();
        Map<String, String> names = staffNames.lookup(rows.stream()
                .flatMap(row -> StaffNames.idsOf(row).stream())
                .toList());
        return new LeadActivityPageView(rows.stream().map(row -> LeadActivityView.of(row, names)).toList(),
                slice.totalElements(), hasMore, hasMore ? rows.getLast().getId().toString() : null);
    }

    @Override
    public LeadIntentChangePageView intentChanges(LeadViewer viewer, String leadId, int beforeCycle) {
        OwnerLead lead = visibility.requireVisible(viewer, leadId);
        recordAccess(viewer, lead);

        // One row more than the page tells whether an older one exists
        List<OwnerLeadIntentChange> found = intentChanges.findBefore(lead.getId(), beforeCycle,
                INTENT_CHANGES_SHOWN + 1);
        boolean hasMore = found.size() > INTENT_CHANGES_SHOWN;
        List<OwnerLeadIntentChange> rows = hasMore ? found.subList(0, INTENT_CHANGES_SHOWN) : found;
        Map<String, String> names = staffNames.lookup(rows.stream().map(OwnerLeadIntentChange::getActorUserId)
                .toList());
        return new LeadIntentChangePageView(rows.stream().map(change -> IntentChangeView.of(change, names)).toList(),
                hasMore);
    }

    /** A cursor is the id of a row in digits; more digits than an id can have name no row, like an unknown id. */
    private static Long rowIdOf(String cursorOrNull) {
        if (cursorOrNull == null) {
            return null;
        }
        try {
            return Long.valueOf(cursorOrNull);
        } catch (NumberFormatException tooLarge) {
            return NO_ROW;
        }
    }

    /** acquisition-owner-lead-queue BR-7: who read the data of a lead, and when. */
    private void recordAccess(LeadViewer viewer, OwnerLead lead) {
        accessLogs.save(OwnerLeadAccessLog.create(idGenerator.generateId(), lead.getId(), viewer.userId(),
                AppClock.currentUTC()));
    }

    private static OwnerLeadDetail detail(OwnerLead lead, List<DuplicateCandidateView> candidates,
                                          String duplicateOf, ConsentRecord consent,
                                          List<IntentChangeView> intentChanges, long intentChangesTotal,
                                          Map<String, String> names) {
        OwnerLeadDetail.AskingPriceView price = lead.getAskingPrice()
                .map(p -> new OwnerLeadDetail.AskingPriceView(p.getAmount(), p.getCurrency(), p.getUnit()))
                .orElse(null);
        return new OwnerLeadDetail(lead.getId().getValue(), lead.getRequestCode().getValue(), lead.getStatus(),
                lead.getIntent(), lead.getContactName(), lead.getProvinceCode(), lead.getWardCode(),
                lead.getWardName(), lead.getPropertyType(), lead.getAssignedUserId(),
                StaffNames.nameOf(names, lead.getAssignedUserId()), lead.getNextActionAt(), !candidates.isEmpty(),
                lead.getCreatedAt(), lead.getVersion(), lead.getPhone().getValue(), lead.getEmail(),
                lead.getAddressDetail(), lead.getGeoPoint().map(GeoPoint::getLatitude).orElse(null),
                lead.getGeoPoint().map(GeoPoint::getLongitude).orElse(null), price, lead.getAvailableFrom(),
                lead.getNotes(), lead.getPreferredCallbackTime(), lead.getSource(), duplicateOf,
                lead.getCloseReason(), new ConsentView(consent.getNoticeVersion(), consent.getAcceptedAt()),
                candidates, intentChanges, intentChangesTotal);
    }
}
