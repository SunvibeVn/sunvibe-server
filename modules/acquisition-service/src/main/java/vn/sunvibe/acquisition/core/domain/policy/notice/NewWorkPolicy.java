package vn.sunvibe.acquisition.core.domain.policy.notice;

import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNotice;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeKind;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Who is told about which new work (acquisition-owner-lead-queue-ui DS-D8, DS-D9, DS-D12). The History says what
 * happened; the leads as they are now say whether it is still true. Nobody is told what they did themselves.
 */
public final class NewWorkPolicy {

    private static final Set<OwnerLeadActivityType> GIVEN = EnumSet.of(OwnerLeadActivityType.AUTO_ASSIGNED,
            OwnerLeadActivityType.ASSIGNED, OwnerLeadActivityType.REASSIGNED);

    private NewWorkPolicy() {
    }

    /**
     * The notices in the order in which they are written: by kind, within a kind by person, the codes in the order of
     * their entries, a lead once.
     *
     * @param entries             the History entries of new work, oldest first
     * @param leads               those leads as they are now, by id; one that is missing is not announced
     * @param leadsAwaitingReview the ids of the leads whose current survey is still submitted
     * @param managerIds          who assigns leads and reviews surveys
     */
    public static List<WorkNotice> noticesFor(List<OwnerLeadActivity> entries, Map<String, OwnerLead> leads,
                                              Set<String> leadsAwaitingReview, List<String> managerIds) {
        List<WorkNotice> notices = new ArrayList<>(assigned(entries, leads));
        Map<String, String> reviews = reviews(entries, leads, leadsAwaitingReview);
        for (String manager : managerIds) {
            List<String> codes = new ArrayList<>();
            reviews.forEach((leadId, sender) -> {
                OwnerLead lead = leads.get(leadId);
                if (!manager.equals(sender) && !manager.equals(lead.getAssignedUserId())) {
                    codes.add(codeOf(lead));
                }
            });
            add(notices, manager, WorkNoticeKind.SURVEY_REVIEW_WAITING, codes);
        }
        List<String> unassigned = unassigned(entries, leads).stream().map(id -> codeOf(leads.get(id))).toList();
        for (String manager : managerIds) {
            add(notices, manager, WorkNoticeKind.LEAD_UNASSIGNED, unassigned);
        }
        return List.copyOf(notices);
    }

    /** Whether there is work that only a manager can be told about. */
    public static boolean needsAManager(List<OwnerLeadActivity> entries, Map<String, OwnerLead> leads,
                                        Set<String> leadsAwaitingReview) {
        return !reviews(entries, leads, leadsAwaitingReview).isEmpty() || !unassigned(entries, leads).isEmpty();
    }

    /** Whether a survey of the lead can wait for a review in this status, as in the review queue. */
    public static boolean canAwaitReview(OwnerLead lead) {
        return lead.getStatus() == OwnerLeadStatus.SURVEY_SCHEDULED || lead.getStatus() == OwnerLeadStatus.ON_HOLD;
    }

    private static List<WorkNotice> assigned(List<OwnerLeadActivity> entries, Map<String, OwnerLead> leads) {
        Map<String, OwnerLeadActivity> latest = new LinkedHashMap<>();
        for (OwnerLeadActivity entry : entries) {
            String leadId = entry.getLeadId().getValue();
            OwnerLead lead = leads.get(leadId);
            if (GIVEN.contains(entry.getType()) && lead != null && lead.getStatus().isOpen()
                    && lead.getAssignedUserId() != null && lead.getAssignedUserId().equals(entry.getToAssigneeId())) {
                latest.remove(leadId);
                latest.put(leadId, entry);
            }
        }
        Map<String, List<String>> codesByHolder = new LinkedHashMap<>();
        latest.forEach((leadId, entry) -> {
            String holder = entry.getToAssigneeId();
            if (!holder.equals(entry.getActorUserId())) {
                codesByHolder.computeIfAbsent(holder, id -> new ArrayList<>()).add(codeOf(leads.get(leadId)));
            }
        });
        return codesByHolder.entrySet().stream()
                .map(holder -> new WorkNotice(holder.getKey(), WorkNoticeKind.LEAD_ASSIGNED, holder.getValue()))
                .toList();
    }

    /** The leads that wait for a review, each with the person who sent its survey last. */
    private static Map<String, String> reviews(List<OwnerLeadActivity> entries, Map<String, OwnerLead> leads,
                                               Set<String> leadsAwaitingReview) {
        Map<String, String> senders = new LinkedHashMap<>();
        for (OwnerLeadActivity entry : entries) {
            String leadId = entry.getLeadId().getValue();
            OwnerLead lead = leads.get(leadId);
            if (entry.getType() == OwnerLeadActivityType.CHECKLIST_SUBMITTED && lead != null && canAwaitReview(lead)
                    && leadsAwaitingReview.contains(leadId)) {
                senders.put(leadId, entry.getActorUserId());
            }
        }
        return senders;
    }

    private static Set<String> unassigned(List<OwnerLeadActivity> entries, Map<String, OwnerLead> leads) {
        Set<String> ids = new LinkedHashSet<>();
        for (OwnerLeadActivity entry : entries) {
            OwnerLead lead = leads.get(entry.getLeadId().getValue());
            if (entry.getType() == OwnerLeadActivityType.SUBMITTED && lead != null
                    && lead.getStatus() == OwnerLeadStatus.NEW) {
                ids.add(entry.getLeadId().getValue());
            }
        }
        return ids;
    }

    private static void add(List<WorkNotice> notices, String userId, WorkNoticeKind kind, List<String> codes) {
        if (!codes.isEmpty()) {
            notices.add(new WorkNotice(userId, kind, codes));
        }
    }

    private static String codeOf(OwnerLead lead) {
        return Objects.requireNonNull(lead, "lead").getRequestCode().getValue();
    }
}
