package vn.sunvibe.acquisition.core.domain.model.lead;

import org.junit.jupiter.api.Test;
import vn.sunvibe.acquisition.core.domain.exception.InvalidLeadCommandException;
import vn.sunvibe.acquisition.core.domain.exception.InvalidLeadTransitionException;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus.*;
import static vn.sunvibe.acquisition.core.testsupport.OwnerLeadFixture.LONG_AGO;
import static vn.sunvibe.acquisition.core.testsupport.OwnerLeadFixture.lead;

/**
 * Status changes of a lead: the transition table of acquisition module brief BR-3 (Q9-7), closing rules (Q9-8).
 */
class OwnerLeadStatusChangeTest {

    private static final String ASSIGNEE = "01JUSERAAAAAAAAAAAAAAAAAAA";
    private static final Instant NEXT_ACTION = Instant.parse("2026-11-01T09:00:00Z");
    private static final List<OwnerLeadStatus> CLOSING = List.of(DUPLICATE, REJECTED, WITHDRAWN);

    /**
     * The table of acquisition module brief BR-3, written out per source state, with the survey row of
     * survey-schedule BR-3 (survey-schedule spec 4.3): SURVEY_SCHEDULED is never a manual target.
     */
    private static final Map<OwnerLeadStatus, List<OwnerLeadStatus>> TABLE = Map.of(
            NEW, CLOSING,
            ASSIGNED, List.of(CONTACTED, ON_HOLD, DUPLICATE, REJECTED, WITHDRAWN),
            CONTACTED, List.of(ON_HOLD, DUPLICATE, REJECTED, WITHDRAWN),
            ON_HOLD, List.of(CONTACTED, DUPLICATE, REJECTED, WITHDRAWN),
            SURVEY_SCHEDULED, List.of(ON_HOLD, DUPLICATE, REJECTED, WITHDRAWN),
            QUALIFIED, List.of(ON_HOLD, DUPLICATE, REJECTED, WITHDRAWN));

    private static List<OwnerLeadStatus> tableFor(OwnerLeadStatus from) {
        return TABLE.getOrDefault(from, List.of());
    }

    @Test
    void allowedNextStatuses_newLead_isTheThreeClosingStates() {
        assertEquals(CLOSING, lead(NEW, null).allowedNextStatuses());
    }

    @Test
    void changeStatus_everyPair_matchesTheBr3Table() {
        for (OwnerLeadStatus from : OwnerLeadStatus.values()) {
            for (OwnerLeadStatus to : OwnerLeadStatus.values()) {
                OwnerLead lead = lead(from, ASSIGNEE);
                String pair = from + " -> " + to;
                assertEquals(tableFor(from), lead.allowedNextStatuses(), "allowed of " + from);

                if (tableFor(from).contains(to)) {
                    LeadChange change = lead.changeStatus(to, "reason", OwnerLeadId.generate(), null, null, null);
                    assertEquals(to, lead.getStatus(), pair);
                    assertEquals(OwnerLeadActivityType.STATUS_CHANGED, change.type(), pair);
                } else {
                    InvalidLeadTransitionException ex = assertThrows(InvalidLeadTransitionException.class,
                            () -> lead.changeStatus(to, "reason", OwnerLeadId.generate(), null, null, null), pair);
                    assertEquals(from, ex.getFrom(), pair);
                    assertEquals(to, ex.getTo(), pair);
                    assertEquals(tableFor(from), ex.getAllowed(), pair);
                    assertEquals(from, lead.getStatus(), pair);
                }
            }
        }
    }

    @Test
    void allowedNextStatuses_closedAndUnusedStates_isEmpty() {
        for (OwnerLeadStatus status : List.of(DUPLICATE, REJECTED, WITHDRAWN, VALIDATING,
                AGREEMENT_PENDING, ONBOARDED)) {
            assertEquals(List.of(), lead(status, ASSIGNEE).allowedNextStatuses(), status.name());
        }
    }

    /** survey-schedule BR-3, B-2 (W15-14): survey work is only put on hold or closed by hand. */
    @Test
    void surveyScheduled_allowsHoldAndClosingOnly() {
        assertEquals(List.of(ON_HOLD, DUPLICATE, REJECTED, WITHDRAWN),
                lead(SURVEY_SCHEDULED, ASSIGNEE).allowedNextStatuses());

        for (OwnerLeadStatus from : List.of(ASSIGNED, CONTACTED, ON_HOLD, SURVEY_SCHEDULED)) {
            OwnerLead lead = lead(from, ASSIGNEE);
            InvalidLeadTransitionException ex = assertThrows(InvalidLeadTransitionException.class,
                    () -> lead.changeStatus(SURVEY_SCHEDULED, null, null, null, null, null), from.name());
            assertEquals(SURVEY_SCHEDULED, ex.getTo());
            assertEquals(tableFor(from), ex.getAllowed(), from.name());
        }
    }

    @Test
    void changeStatus_surveyScheduledToOnHold_keepsTheOptionalNote() {
        OwnerLead lead = lead(SURVEY_SCHEDULED, ASSIGNEE);

        LeadChange change = lead.changeStatus(ON_HOLD, null, null, "x".repeat(2000), null, null);

        assertEquals(ON_HOLD, lead.getStatus());
        assertEquals(SURVEY_SCHEDULED, change.fromStatus());
        assertEquals(2000, change.note().length());
    }

    @Test
    void changeStatus_closeWithoutReason_throwsOnReason() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        for (String reason : new String[]{null, "", "   ", "x".repeat(501)}) {
            InvalidLeadCommandException ex = assertThrows(InvalidLeadCommandException.class,
                    () -> lead.changeStatus(REJECTED, reason, null, null, null, null));
            assertEquals("reason", ex.getField());
        }
        assertEquals(ASSIGNED, lead.getStatus());
        assertNull(lead.getCloseReason());
    }

    @Test
    void changeStatus_closeWithFiveHundredCharReason_succeeds() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        lead.changeStatus(REJECTED, "x".repeat(500), null, null, null, null);

        assertEquals(REJECTED, lead.getStatus());
        assertEquals(500, lead.getCloseReason().length());
    }

    @Test
    void changeStatus_duplicateWithoutOf_throwsOnDuplicateOfLeadId() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        InvalidLeadCommandException ex = assertThrows(InvalidLeadCommandException.class,
                () -> lead.changeStatus(DUPLICATE, "same owner", null, null, null, null));

        assertEquals("duplicateOfLeadId", ex.getField());
        assertEquals(ASSIGNED, lead.getStatus());
    }

    @Test
    void changeStatus_duplicateOfItself_throwsOnDuplicateOfLeadId() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        InvalidLeadCommandException ex = assertThrows(InvalidLeadCommandException.class,
                () -> lead.changeStatus(DUPLICATE, "same owner", lead.getId(), null, null, null));

        assertEquals("duplicateOfLeadId", ex.getField());
        assertEquals(ASSIGNED, lead.getStatus());
    }

    @Test
    void changeStatus_duplicateOfAnotherLead_storesIt() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);
        OwnerLeadId other = OwnerLeadId.generate();

        lead.changeStatus(DUPLICATE, "same owner", other, null, null, null);

        assertEquals(DUPLICATE, lead.getStatus());
        assertEquals(other, lead.getDuplicateOfLeadId());
    }

    @Test
    void changeStatus_rejectedWithDuplicateOf_doesNotStoreIt() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        lead.changeStatus(REJECTED, "not a fit", OwnerLeadId.generate(), null, null, null);

        assertNull(lead.getDuplicateOfLeadId());
    }

    @Test
    void changeStatus_closing_clearsNextActionAtAndStoresReason() {
        OwnerLead lead = lead(CONTACTED, ASSIGNEE, NEXT_ACTION, 3L);

        lead.changeStatus(WITHDRAWN, "  owner changed  \n mind ", null, null,
                Instant.parse("2026-12-01T09:00:00Z"), null);

        assertEquals(WITHDRAWN, lead.getStatus());
        assertEquals("owner changed mind", lead.getCloseReason());
        assertNull(lead.getNextActionAt());
    }

    @Test
    void changeStatus_toContacted_keepsNextActionAtWhenNoneGiven() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE, NEXT_ACTION, 3L);

        lead.changeStatus(CONTACTED, null, null, null, null, null);

        assertEquals(CONTACTED, lead.getStatus());
        assertEquals(NEXT_ACTION, lead.getNextActionAt());
    }

    @Test
    void changeStatus_withNextActionAt_setsIt() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE, NEXT_ACTION, 3L);
        Instant later = Instant.parse("2026-12-01T09:00:00Z");

        LeadChange change = lead.changeStatus(ON_HOLD, null, null, "waiting for the owner", later, null);

        assertEquals(later, lead.getNextActionAt());
        assertEquals(later, change.nextActionAt());
        assertEquals("waiting for the owner", change.note());
    }

    /** acquisition-owner-lead-queue-ui DS-7: a move to another open status ends the call-back the person saw. */
    @Test
    void changeStatus_openTargetWithEndedTime_clearsItAndRecordsIt() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE, NEXT_ACTION, 3L);

        LeadChange change = lead.changeStatus(CONTACTED, null, null, null, null, NEXT_ACTION);

        assertNull(lead.getNextActionAt());
        assertEquals(NEXT_ACTION, change.completedNextActionAt());
        assertNull(change.nextActionAt());
    }

    /** acquisition-owner-lead-queue-ui DS-7: another call-back than the one the person saw stays. */
    @Test
    void changeStatus_openTargetWithAnotherEndedTime_keepsTheLead() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE, NEXT_ACTION, 3L);

        LeadChange change = lead.changeStatus(CONTACTED, null, null, null, null, NEXT_ACTION.minusSeconds(60));

        assertEquals(CONTACTED, lead.getStatus());
        assertEquals(NEXT_ACTION, lead.getNextActionAt());
        assertNull(change.completedNextActionAt());
    }

    /** acquisition-owner-lead-queue-ui DS-8, DS-11: closing ends the call-back by itself, as before, and names none. */
    @Test
    void changeStatus_closingWithEndedTime_ignoresIt() {
        OwnerLead lead = lead(CONTACTED, ASSIGNEE, NEXT_ACTION, 3L);

        LeadChange change = lead.changeStatus(REJECTED, "not a fit", null, null, null, NEXT_ACTION);

        assertEquals(REJECTED, lead.getStatus());
        assertNull(lead.getNextActionAt());
        assertNull(change.completedNextActionAt());
    }

    @Test
    void changeStatus_returnsStatusChangedWithFromAndTo() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        LeadChange change = lead.changeStatus(CONTACTED, null, null, null, null, null);

        assertEquals(OwnerLeadActivityType.STATUS_CHANGED, change.type());
        assertEquals(ASSIGNED, change.fromStatus());
        assertEquals(CONTACTED, change.toStatus());
        assertNull(change.fromAssigneeId());
        assertNull(change.toAssigneeId());
        assertNull(change.note());
    }

    @Test
    void changeStatus_realChange_movesUpdatedAtAndLeavesVersion() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        lead.changeStatus(CONTACTED, null, null, null, null, null);

        assertTrue(lead.getUpdatedAt().isAfter(LONG_AGO));
        assertEquals(3L, lead.getVersion());
    }

    @Test
    void changeStatus_failedChange_leavesUpdatedAtAlone() {
        OwnerLead lead = lead(NEW, null);

        assertThrows(InvalidLeadTransitionException.class,
                () -> lead.changeStatus(CONTACTED, null, null, null, null, null));

        assertEquals(LONG_AGO, lead.getUpdatedAt());
    }

    @Test
    void changeStatus_noteGiven_isStoredTrimmedInTheChange() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        LeadChange change = lead.changeStatus(CONTACTED, null, null, "  called, no answer  ", null, null);

        assertEquals("called, no answer", change.note());
    }

    @Test
    void changeStatus_multiLineNote_keepsInnerNewlinesAndSpacesInNfc() {
        LeadChange change = lead(ASSIGNED, ASSIGNEE).changeStatus(CONTACTED, null, null,
                "  Line one\n  cafe\u0301   two\n\nend  ", null, null);

        assertEquals("Line one\n  caf\u00e9   two\n\nend", change.note());
    }

    @Test
    void changeStatus_blankOrOver2000Note_throwsOnNote() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        for (String note : new String[]{"", "   ", "x".repeat(2001)}) {
            InvalidLeadCommandException ex = assertThrows(InvalidLeadCommandException.class,
                    () -> lead.changeStatus(CONTACTED, null, null, note, null, null));
            assertEquals("note", ex.getField());
        }
        assertEquals(ASSIGNED, lead.getStatus());
    }

    @Test
    void changeStatus_nullTarget_throwsOnToStatus() {
        InvalidLeadCommandException ex = assertThrows(InvalidLeadCommandException.class,
                () -> lead(ASSIGNED, ASSIGNEE).changeStatus(null, null, null, null, null, null));

        assertEquals("toStatus", ex.getField());
    }

    @Test
    void changeStatus_closedLead_throwsWithEmptyAllowed() {
        for (OwnerLeadStatus closed : CLOSING) {
            OwnerLead lead = lead(closed, ASSIGNEE);

            InvalidLeadTransitionException ex = assertThrows(InvalidLeadTransitionException.class,
                    () -> lead.changeStatus(CONTACTED, null, null, null, null, null));

            assertEquals(closed, ex.getFrom());
            assertEquals(CONTACTED, ex.getTo());
            assertEquals(List.of(), ex.getAllowed());
        }
    }

    @Test
    void changeStatus_invalidReason_messageNeverContainsTheSubmittedValue() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        InvalidLeadCommandException ex = assertThrows(InvalidLeadCommandException.class,
                () -> lead.changeStatus(REJECTED, "secret-reason-" + "x".repeat(600), null, null, null, null));

        assertFalse(ex.getMessage().contains("secret-reason"));
    }

    /**
     * acquisition-owner-lead-queue C-17, SV-003: a lead that other leads name as their original does not become a
     * duplicate itself; the refusal lists the lead's other next statuses and leaves the lead as it was.
     */
    @Test
    void checkMayBecomeDuplicate_withDuplicates_refusesDuplicateAndListsTheOtherStatuses() {
        for (OwnerLeadStatus from : List.of(NEW, ASSIGNED, CONTACTED, ON_HOLD, SURVEY_SCHEDULED, QUALIFIED)) {
            OwnerLead lead = lead(from, ASSIGNEE);

            InvalidLeadTransitionException ex = assertThrows(InvalidLeadTransitionException.class,
                    () -> lead.checkMayBecomeDuplicate(true), from.name());

            assertEquals(from, ex.getFrom(), from.name());
            assertEquals(DUPLICATE, ex.getTo(), from.name());
            assertEquals(tableFor(from).stream().filter(status -> status != DUPLICATE).toList(), ex.getAllowed(),
                    from.name());
            assertEquals(from, lead.getStatus(), from.name());
            assertNull(lead.getDuplicateOfLeadId(), from.name());
        }
        InvalidLeadTransitionException assigned = assertThrows(InvalidLeadTransitionException.class,
                () -> lead(ASSIGNED, ASSIGNEE).checkMayBecomeDuplicate(true));
        assertEquals(List.of(CONTACTED, ON_HOLD, REJECTED, WITHDRAWN), assigned.getAllowed());
    }

    /** SV-003: a lead nobody names as its original is closed as a duplicate by the table, as before. */
    @Test
    void checkMayBecomeDuplicate_withoutDuplicates_leavesTheCloseToTheTable() {
        OwnerLead lead = lead(ASSIGNED, ASSIGNEE);

        lead.checkMayBecomeDuplicate(false);
        lead.changeStatus(DUPLICATE, "reason", OwnerLeadId.generate(), null, null, null);

        assertEquals(DUPLICATE, lead.getStatus());
    }

    /** SV-003: a closed lead that other leads name as their original may move nowhere, as changeStatus would say. */
    @Test
    void checkMayBecomeDuplicate_closedLeadWithDuplicates_allowsNothing() {
        for (OwnerLeadStatus closed : List.of(REJECTED, WITHDRAWN)) {
            InvalidLeadTransitionException ex = assertThrows(InvalidLeadTransitionException.class,
                    () -> lead(closed, ASSIGNEE).checkMayBecomeDuplicate(true), closed.name());

            assertEquals(DUPLICATE, ex.getTo(), closed.name());
            assertEquals(List.of(), ex.getAllowed(), closed.name());
        }
    }

    /** checklist submission spec 4.8, S-15: from QUALIFIED only hold and the closing statuses. */
    @Test
    void qualified_manualTargets_onlyHoldAndClosing() {
        assertEquals(List.of(ON_HOLD, DUPLICATE, REJECTED, WITHDRAWN),
                lead(QUALIFIED, ASSIGNEE).allowedNextStatuses());
    }

    /** checklist submission spec I-4: only a PASSED decision or a resume makes a lead QUALIFIED. */
    @Test
    void noManualMove_toQualified() {
        for (OwnerLeadStatus status : OwnerLeadStatus.values()) {
            assertFalse(lead(status, ASSIGNEE).allowedNextStatuses().contains(QUALIFIED), status.name());
        }
    }
}
