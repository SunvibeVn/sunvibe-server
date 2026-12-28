package vn.sunvibe.acquisition.core.testsupport;

import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.repository.LeadActivitySlice;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadActivityDomainRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Hand-written fake of the lead history; keeps activities in the order they were saved. */
public class InMemoryOwnerLeadActivityRepository implements OwnerLeadActivityDomainRepository {

    private final List<OwnerLeadActivity> activities = new ArrayList<>();
    private final List<List<String>> latestLookups = new ArrayList<>();
    private final List<Integer> pageLimits = new ArrayList<>();
    private final List<Integer> newWorkLimits = new ArrayList<>();

    public List<OwnerLeadActivity> all() {
        return new ArrayList<>(activities);
    }

    @Override
    public Map<OwnerLeadId, Set<String>> findAssigneeIds(Collection<OwnerLeadId> leadIds) {
        Map<OwnerLeadId, Set<String>> assignees = new java.util.HashMap<>();
        for (OwnerLeadActivity activity : activities) {
            if (leadIds.contains(activity.getLeadId())) {
                for (String id : new String[]{activity.getFromAssigneeId(), activity.getToAssigneeId()}) {
                    if (id != null) {
                        assignees.computeIfAbsent(activity.getLeadId(), key -> new LinkedHashSet<>()).add(id);
                    }
                }
            }
        }
        return assignees;
    }

    @Override
    public Set<String> findStaffIds(OwnerLeadId leadId) {
        Set<String> ids = new LinkedHashSet<>();
        for (OwnerLeadActivity activity : activities) {
            if (activity.getLeadId().equals(leadId)) {
                for (String id : new String[]{activity.getActorUserId(), activity.getFromAssigneeId(),
                        activity.getToAssigneeId()}) {
                    if (id != null) {
                        ids.add(id);
                    }
                }
            }
        }
        return ids;
    }

    /** The lead ids of each {@link #findLatestOccurredAt} call, in call order. */
    public List<List<String>> latestLookups() {
        return new ArrayList<>(latestLookups);
    }

    @Override
    public void save(OwnerLeadActivity activity) {
        activities.add(activity);
    }

    @Override
    public Optional<OwnerLeadActivity> findById(long id) {
        return activities.stream().filter(activity -> activity.getId() == id).findFirst();
    }

    private List<OwnerLeadActivity> oldestFirst(OwnerLeadId leadId) {
        return activities.stream()
                .filter(activity -> activity.getLeadId().equals(leadId))
                .sorted(Comparator.comparing(OwnerLeadActivity::getOccurredAt).thenComparing(OwnerLeadActivity::getId))
                .toList();
    }

    /** The limit of each {@link #findNewestFirst} call, in call order. */
    public List<Integer> pageLimits() {
        return new ArrayList<>(pageLimits);
    }

    @Override
    public LeadActivitySlice findNewestFirst(OwnerLeadId leadId, Long beforeIdOrNull, int limit) {
        pageLimits.add(limit);
        List<OwnerLeadActivity> newestFirst = oldestFirst(leadId).reversed();
        int from = 0;
        if (beforeIdOrNull != null) {
            int cursor = newestFirst.stream().map(OwnerLeadActivity::getId).toList().indexOf(beforeIdOrNull);
            from = cursor < 0 ? newestFirst.size() : cursor + 1;
        }
        return new LeadActivitySlice(newestFirst.stream().skip(from).limit(limit).toList(), newestFirst.size());
    }

    @Override
    public Map<OwnerLeadId, Instant> findLatestOccurredAt(Collection<OwnerLeadId> leadIds) {
        latestLookups.add(leadIds.stream().map(OwnerLeadId::getValue).toList());
        return activities.stream()
                .filter(activity -> leadIds.contains(activity.getLeadId()))
                .collect(Collectors.toMap(OwnerLeadActivity::getLeadId, OwnerLeadActivity::getOccurredAt,
                        (left, right) -> left.isAfter(right) ? left : right));
    }

    @Override
    public Optional<Instant> findLatestOccurredAtOfStatus(OwnerLeadId leadId, OwnerLeadStatus toStatus) {
        return activities.stream()
                .filter(activity -> activity.getLeadId().equals(leadId) && activity.getToStatus() == toStatus)
                .map(OwnerLeadActivity::getOccurredAt)
                .max(Comparator.naturalOrder());
    }

    /** The limit of each {@link #findNewWork} call, in call order. */
    public List<Integer> newWorkLimits() {
        return new ArrayList<>(newWorkLimits);
    }

    @Override
    public List<OwnerLeadActivity> findNewWork(Instant after, Instant upTo, int limit) {
        newWorkLimits.add(limit);
        Set<OwnerLeadActivityType> types = EnumSet.of(OwnerLeadActivityType.SUBMITTED, OwnerLeadActivityType.AUTO_ASSIGNED,
                OwnerLeadActivityType.ASSIGNED, OwnerLeadActivityType.REASSIGNED,
                OwnerLeadActivityType.CHECKLIST_SUBMITTED);
        List<OwnerLeadActivity> found = activities.stream()
                .filter(activity -> types.contains(activity.getType()) && activity.getOccurredAt().isAfter(after)
                        && !activity.getOccurredAt().isAfter(upTo))
                .sorted(Comparator.comparing(OwnerLeadActivity::getOccurredAt).thenComparing(OwnerLeadActivity::getId))
                .toList();
        if (found.size() <= limit) {
            return found;
        }
        Instant last = found.get(limit - 1).getOccurredAt();
        return found.stream().filter(activity -> !activity.getOccurredAt().isAfter(last)).toList();
    }
}
