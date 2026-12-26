package vn.sunvibe.acquisition.core.testsupport;

import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;
import vn.sunvibe.acquisition.core.domain.repository.LeadIntentChangeSlice;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadIntentChangeDomainRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Hand-written fake of the requirement change history; keeps changes in the order they were saved. */
public class InMemoryOwnerLeadIntentChangeRepository implements OwnerLeadIntentChangeDomainRepository {

    private final List<OwnerLeadIntentChange> changes = new ArrayList<>();
    private final List<Integer> newestLimits = new ArrayList<>();
    private final List<Integer> beforeLimits = new ArrayList<>();

    public List<OwnerLeadIntentChange> all() {
        return new ArrayList<>(changes);
    }

    @Override
    public void save(OwnerLeadIntentChange change) {
        changes.add(change);
    }

    /** The limit of each {@link #findNewest} call, in call order. */
    public List<Integer> newestLimits() {
        return new ArrayList<>(newestLimits);
    }

    @Override
    public LeadIntentChangeSlice findNewest(OwnerLeadId leadId, int limit) {
        newestLimits.add(limit);
        List<OwnerLeadIntentChange> newestFirst = newestFirst(leadId);
        return new LeadIntentChangeSlice(newestFirst.stream().limit(limit).toList(), newestFirst.size());
    }

    /** The limit of each {@link #findBefore} call, in call order. */
    public List<Integer> beforeLimits() {
        return new ArrayList<>(beforeLimits);
    }

    @Override
    public List<OwnerLeadIntentChange> findBefore(OwnerLeadId leadId, int beforeCycle, int limit) {
        beforeLimits.add(limit);
        return newestFirst(leadId).stream().filter(change -> change.getNewIntentCycle() < beforeCycle).limit(limit)
                .toList();
    }

    private List<OwnerLeadIntentChange> newestFirst(OwnerLeadId leadId) {
        return changes.stream()
                .filter(change -> change.getLeadId().equals(leadId))
                .sorted(Comparator.comparing(OwnerLeadIntentChange::getNewIntentCycle)
                        .thenComparing(OwnerLeadIntentChange::getId).reversed())
                .toList();
    }
}
