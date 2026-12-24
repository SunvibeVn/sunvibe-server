package vn.sunvibe.acquisition.core.domain.policy.notice;

import org.junit.jupiter.api.Test;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNotice;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeKind;
import vn.sunvibe.acquisition.core.testsupport.OwnerLeadFixture;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType.*;
import static vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeKind.*;

/** acquisition-owner-lead-queue-ui DS-15 to DS-18, DS-24, DS-25: who is told about which new work. */
class NewWorkPolicyTest {

    private static final Instant T0 = Instant.parse("2026-12-24T02:00:00Z");
    private static final String SALE = "SALE-1";
    private static final String OTHER_SALE = "SALE-2";
    private static final String LEADER = "LEADER-1";
    private static final String MANAGER = "MANAGER-1";
    private static final List<String> MANAGERS = List.of(LEADER, MANAGER);

    private final List<OwnerLeadActivity> entries = new ArrayList<>();
    private final Map<String, OwnerLead> leads = new HashMap<>();
    private final Set<String> awaitingReview = new HashSet<>();

    @Test
    void assigned_twentyAtOnce_oneNoticeInEntryOrder() {
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            OwnerLead lead = lead(OwnerLeadStatus.ASSIGNED, SALE);
            given(ASSIGNED, lead, LEADER, SALE);
            codes.add(code(lead));
        }

        assertEquals(List.of(new WorkNotice(SALE, LEAD_ASSIGNED, codes)), notices());
    }

    @Test
    void assigned_automatic_andReassigned_toTheHolder() {
        OwnerLead automatic = lead(OwnerLeadStatus.ASSIGNED, SALE);
        given(AUTO_ASSIGNED, automatic, null, SALE);
        OwnerLead moved = lead(OwnerLeadStatus.CONTACTED, OTHER_SALE);
        given(ASSIGNED, moved, LEADER, SALE);
        given(REASSIGNED, moved, LEADER, OTHER_SALE);

        assertEquals(List.of(new WorkNotice(SALE, LEAD_ASSIGNED, List.of(code(automatic))),
                new WorkNotice(OTHER_SALE, LEAD_ASSIGNED, List.of(code(moved)))), notices());
    }

    @Test
    void assigned_twiceToTheSamePerson_isToldOnce() {
        OwnerLead lead = lead(OwnerLeadStatus.ASSIGNED, SALE);
        given(ASSIGNED, lead, LEADER, SALE);
        given(REASSIGNED, lead, LEADER, OTHER_SALE);
        given(REASSIGNED, lead, MANAGER, SALE);

        assertEquals(List.of(new WorkNotice(SALE, LEAD_ASSIGNED, List.of(code(lead)))), notices());
    }

    @Test
    void assigned_byOneself_isNotTold() {
        given(ASSIGNED, lead(OwnerLeadStatus.ASSIGNED, LEADER), LEADER, LEADER);

        assertEquals(List.of(), notices());
    }

    @Test
    void assigned_takenAgainByOneself_isNotTold() {
        OwnerLead lead = lead(OwnerLeadStatus.ASSIGNED, LEADER);
        given(ASSIGNED, lead, MANAGER, LEADER);
        given(REASSIGNED, lead, MANAGER, SALE);
        given(REASSIGNED, lead, LEADER, LEADER);

        assertEquals(List.of(), notices());
    }

    @Test
    void assigned_movedOnOrClosed_isNotTold() {
        given(ASSIGNED, lead(OwnerLeadStatus.ASSIGNED, OTHER_SALE), LEADER, SALE);
        given(ASSIGNED, lead(OwnerLeadStatus.REJECTED, SALE), LEADER, SALE);
        given(ASSIGNED, lead(OwnerLeadStatus.ONBOARDED, SALE), LEADER, SALE);
        given(ASSIGNED, lead(OwnerLeadStatus.NEW, null), LEADER, SALE);
        OwnerLead gone = lead(OwnerLeadStatus.ASSIGNED, SALE);
        given(ASSIGNED, gone, LEADER, SALE);
        leads.remove(gone.getId().getValue());

        assertEquals(List.of(), notices());
    }

    @Test
    void unassigned_everyManager_once() {
        OwnerLead one = lead(OwnerLeadStatus.NEW, null);
        OwnerLead two = lead(OwnerLeadStatus.NEW, null);
        entry(SUBMITTED, one, null, null);
        entry(SUBMITTED, two, null, null);

        List<String> codes = List.of(code(one), code(two));
        assertEquals(List.of(new WorkNotice(LEADER, LEAD_UNASSIGNED, codes), new WorkNotice(MANAGER, LEAD_UNASSIGNED, codes)),
                notices());
        assertTrue(NewWorkPolicy.needsAManager(entries, leads, awaitingReview));
    }

    @Test
    void unassigned_assignedMeanwhile_isNotTold() {
        entry(SUBMITTED, lead(OwnerLeadStatus.ASSIGNED, SALE), null, null);
        entry(SUBMITTED, lead(OwnerLeadStatus.DUPLICATE, null), null, null);

        assertEquals(List.of(), notices());
        assertFalse(NewWorkPolicy.needsAManager(entries, leads, awaitingReview));
    }

    @Test
    void review_notTheLastSenderNorTheHolder() {
        OwnerLead ofASale = lead(OwnerLeadStatus.SURVEY_SCHEDULED, SALE);
        sent(ofASale, SALE);
        OwnerLead ofTheLeader = lead(OwnerLeadStatus.ON_HOLD, LEADER);
        sent(ofTheLeader, SALE);
        OwnerLead sentByTheManager = lead(OwnerLeadStatus.SURVEY_SCHEDULED, SALE);
        sent(sentByTheManager, MANAGER);

        assertEquals(List.of(
                new WorkNotice(LEADER, SURVEY_REVIEW_WAITING, List.of(code(ofASale), code(sentByTheManager))),
                new WorkNotice(MANAGER, SURVEY_REVIEW_WAITING, List.of(code(ofASale), code(ofTheLeader)))), notices());
    }

    @Test
    void review_sentTwice_latestSenderCounts() {
        OwnerLead lead = lead(OwnerLeadStatus.SURVEY_SCHEDULED, SALE);
        sent(lead, LEADER);
        sent(lead, MANAGER);

        assertEquals(List.of(new WorkNotice(LEADER, SURVEY_REVIEW_WAITING, List.of(code(lead)))), notices());
    }

    @Test
    void review_decidedOrLeadClosed_isNotTold() {
        OwnerLead decided = lead(OwnerLeadStatus.SURVEY_SCHEDULED, SALE);
        sent(decided, SALE);
        awaitingReview.remove(decided.getId().getValue());
        sent(lead(OwnerLeadStatus.QUALIFIED, SALE), SALE);
        sent(lead(OwnerLeadStatus.WITHDRAWN, SALE), SALE);

        assertEquals(List.of(), notices());
        assertFalse(NewWorkPolicy.needsAManager(entries, leads, awaitingReview));
    }

    @Test
    void order_ofKinds() {
        entry(SUBMITTED, lead(OwnerLeadStatus.NEW, null), null, null);
        sent(lead(OwnerLeadStatus.SURVEY_SCHEDULED, SALE), SALE);
        given(ASSIGNED, lead(OwnerLeadStatus.ASSIGNED, SALE), LEADER, SALE);

        assertEquals(List.of(LEAD_ASSIGNED, SURVEY_REVIEW_WAITING, SURVEY_REVIEW_WAITING, LEAD_UNASSIGNED, LEAD_UNASSIGNED),
                notices().stream().map(WorkNotice::kind).toList());
        assertEquals(List.of(LEAD_ASSIGNED, SURVEY_REVIEW_WAITING, LEAD_UNASSIGNED), List.of(WorkNoticeKind.values()));
    }

    @Test
    void notice_toString_namesNoCode() {
        String text = new WorkNotice(SALE, LEAD_ASSIGNED, List.of("SV-7K3M-Q9TX", "SV-7K3M-Q9TY")).toString();

        assertFalse(text.contains("SV-"), text);
        assertFalse(text.contains(SALE), text);
        assertTrue(text.contains("2"), text);
    }

    private List<WorkNotice> notices() {
        return NewWorkPolicy.noticesFor(entries, leads, awaitingReview, MANAGERS);
    }

    private OwnerLead lead(OwnerLeadStatus status, String holder) {
        OwnerLead lead = OwnerLeadFixture.newLead(status, holder, "20194", T0);
        leads.put(lead.getId().getValue(), lead);
        return lead;
    }

    private void given(OwnerLeadActivityType type, OwnerLead lead, String actor, String to) {
        entry(type, lead, actor, to);
    }

    private void sent(OwnerLead lead, String actor) {
        entry(CHECKLIST_SUBMITTED, lead, actor, null);
        awaitingReview.add(lead.getId().getValue());
    }

    private void entry(OwnerLeadActivityType type, OwnerLead lead, String actor, String to) {
        long id = entries.size() + 1L;
        entries.add(OwnerLeadActivity.load(id, lead.getId(), type, actor, null, null, null, to, null, null, null,
                T0.plusSeconds(id), null, null, null));
    }

    private static String code(OwnerLead lead) {
        return lead.getRequestCode().getValue();
    }
}
