package vn.sunvibe.survey.core.application.service.checklist;

import org.junit.jupiter.api.Test;
import vn.sunvibe.survey.core.application.command.common.BasisInput;
import vn.sunvibe.survey.core.application.command.checklist.StartChecklistCommand;
import vn.sunvibe.survey.core.application.command.checklist.TakeOverChecklistCommand;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistNotFoundException;
import vn.sunvibe.survey.core.application.query.checklist.ChecklistMediaView;
import vn.sunvibe.survey.core.application.query.checklist.ChecklistView;
import vn.sunvibe.survey.core.application.query.checklist.CheckpointView;
import vn.sunvibe.survey.core.application.query.checklist.ReviewQueueItem;
import vn.sunvibe.survey.core.application.shared.external.lead.OwnerFormFacts;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyAppointment;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyIntent;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistGroup;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklist;
import vn.sunvibe.survey.core.domain.model.media.EvidenceCategory;
import vn.sunvibe.survey.core.domain.model.media.MediaPlacement;
import vn.sunvibe.survey.core.domain.model.media.PauseReason;
import vn.sunvibe.survey.core.domain.model.log.AccessResourceType;
import vn.sunvibe.survey.core.domain.model.log.SurveyAccessLog;
import vn.sunvibe.survey.core.domain.model.security.SecurityAction;
import vn.sunvibe.survey.core.domain.model.security.SecurityOutcome;
import vn.sunvibe.survey.core.domain.model.security.SecurityResourceType;
import vn.sunvibe.survey.core.domain.model.security.SurveySecurityEvent;
import vn.sunvibe.survey.core.domain.policy.checklist.MissingItem;
import vn.sunvibe.survey.core.domain.policy.checklist.MissingProblem;
import vn.sunvibe.survey.core.domain.policy.checklist.ReadOnlyReason;
import vn.sunvibe.survey.core.domain.policy.checklist.Readiness;
import vn.sunvibe.survey.core.domain.repository.common.PageResult;
import vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.LEAD;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.LEADER;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.MANAGER;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.OTHER_LEAD;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.SALE_A;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.SALE_B;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.all;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.arrivalDate;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.intake;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.own;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.SPACE_1;

/** Reading a checklist and a takeover checkpoint (survey-checklist spec 4.4, 4.10, A-10, A-25, A-27). */
class SurveyChecklistQueryServiceTest {

    private final ChecklistServiceHarness h = new ChecklistServiceHarness();

    /**
     * SV-086: the number of open leads grows with the business, the records waiting for a review do not: the queue asks
     * the lead side only about leads that have a SUBMITTED record.
     */
    @Test
    void reviewQueue_asksOnlyAboutTheLeadsWithASubmittedRecord() {
        SurveyChecklist waiting = h.ready(LEAD, SALE_A);
        h.submitted(waiting.getId(), SALE_A);
        h.started(OTHER_LEAD, SALE_A);
        h.journal.clear();

        PageResult<ReviewQueueItem> page = h.queries.reviewQueue(all(MANAGER), 0, 20);

        assertEquals(List.of(waiting.getId().getValue()), page.items().stream().map(ReviewQueueItem::checklistId)
                .toList());
        assertEquals(1L, page.totalElements());
        assertEquals(List.of("lead:cycles:" + LEAD), h.journal.stream().filter(entry -> entry.startsWith("lead:"))
                .toList());
    }

    /** SV-086: nothing waits for a review, so no lead is read. */
    @Test
    void reviewQueue_withoutASubmittedRecord_isEmptyAndReadsNoLead() {
        h.started(LEAD, SALE_A);
        h.journal.clear();

        PageResult<ReviewQueueItem> page = h.queries.reviewQueue(all(MANAGER), 0, 20);

        assertEquals(List.of(), page.items());
        assertEquals(0L, page.totalElements());
        assertEquals(List.of(), h.journal.stream().filter(entry -> entry.startsWith("lead:")).toList());
    }

    @Test
    void read_saleOfAnotherLead_isNotFoundWithAnEvent() {
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();

        assertThrows(ChecklistNotFoundException.class, () -> h.queries.read(own(SALE_B), checklist.getId().getValue()));

        SurveySecurityEvent event = h.securityEvents.all().get(0);
        assertEquals(SecurityResourceType.CHECKLIST, event.resourceType());
        assertEquals(checklist.getId().getValue(), event.resourceId());
        assertEquals(SecurityAction.READ, event.action());
        assertEquals(SecurityOutcome.NOT_VISIBLE, event.outcome());
    }

    @Test
    void read_unknownOrMalformedId_isNotFoundWithoutAnEvent() {
        h.started(LEAD, SALE_A);

        assertThrows(ChecklistNotFoundException.class, () -> h.queries.read(own(SALE_A), "01JNOSUCHCHECKLIST00000000"));
        assertThrows(ChecklistNotFoundException.class, () -> h.queries.read(own(SALE_A), "nope"));
        assertEquals(List.of(), h.securityEvents.all());
    }

    /** spec 4.4, A-25: a manager reads with NOT_ASSIGNEE and no lead staff. */
    @Test
    void read_managerReadsReadOnlyWithoutLeadStaff() {
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();

        ChecklistView view = h.queries.read(all(MANAGER), checklist.getId().getValue());

        assertFalse(view.editability().editable());
        assertEquals(ReadOnlyReason.NOT_ASSIGNEE, view.editability().reason());
        assertEquals(List.of(), view.leadStaff());
    }

    /** spec A-25: the holder gets the lead's staff: assignee, History names, performers and recorders, named. */
    @Test
    void read_holderGetsTheLeadStaffWithNames() {
        h.leads.withHistoryStaff(LEAD, LEADER, MANAGER);
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();

        ChecklistView view = h.queries.read(own(SALE_A), checklist.getId().getValue());

        assertEquals(Set.of(SALE_A, LEADER, MANAGER), Set.copyOf(view.leadStaff()));
        assertEquals("Man Ager", view.nameOf(MANAGER));
        assertEquals("Sale A", view.nameOf(SALE_A));
    }

    @Test
    void read_ownerFormOnlyWhenTheLeadHasOne() {
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();
        assertNull(h.queries.read(own(SALE_A), checklist.getId().getValue()).ownerFormOrNull());

        h.leads.withOwnerForm(LEAD, new OwnerFormFacts(Instant.parse("2026-10-01T03:00:00Z"), "12 Bach Dang", "48",
                "20194", new BigDecimal("16.054407"), new BigDecimal("108.202167"), 15_000_000L,
                LocalDate.parse("2026-11-01")));

        assertEquals(15_000_000L, h.queries.read(own(SALE_A), checklist.getId().getValue()).ownerFormOrNull()
                .monthlyAskingPriceOrNull());
    }

    @Test
    void read_writesOneAccessLogRowWithTheChecklist() {
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();
        int before = h.accessLogs.all().size();

        h.queries.read(all(LEADER), checklist.getId().getValue());

        SurveyAccessLog log = h.accessLogs.all().get(before);
        assertEquals(before + 1, h.accessLogs.all().size());
        assertEquals(AccessResourceType.CHECKLIST, log.resourceTypeOrNull());
        assertEquals(checklist.getId().getValue(), log.resourceIdOrNull());
        assertEquals(LEADER, log.userId());
    }

    // ==================== evidence and the media block (survey-media spec 4.6, 7.1, A-1; SM-10) ====================

    @Test
    void read_uploadsNeverOn_keepsEvidencePendingAndPhotosUnavailable() {
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();

        ChecklistView view = h.queries.read(own(SALE_A), checklist.getId().getValue());

        assertEquals(new ChecklistMediaView(false, false, 0L), view.media());
        assertEquals(MissingProblem.EVIDENCE_PENDING, last(view).problem());
        assertEquals(Readiness.EVIDENCE_NOT_AVAILABLE, view.readiness().submissionUnavailableReason());
    }

    @Test
    void read_uploadsOn_evidenceItemsAndTheHoldersMediaBlock() {
        h.switches.uploads = true;
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();
        h.wholeWithSpaceOne(checklist.getId());
        h.readyPhoto(checklist.getId(), EvidenceCategory.EXTERIOR_ACCESS, MediaPlacement.asset());
        long setVersion = h.mediaSets.findForRead(checklist.getId().getValue()).orElseThrow().getSetVersion();

        ChecklistView holder = h.queries.read(own(SALE_A), checklist.getId().getValue());
        ChecklistView leader = h.queries.read(all(LEADER), checklist.getId().getValue());

        assertEquals(new ChecklistMediaView(true, true, setVersion), holder.media());
        assertEquals(new ChecklistMediaView(true, false, setVersion), leader.media(), "not the holder");
        List<MissingItem> evidence = holder.readiness().missing().stream()
                .filter(item -> item.group() == ChecklistGroup.EVIDENCE).toList();
        assertEquals(List.of(new MissingItem(ChecklistGroup.EVIDENCE, SPACE_1, "MAIN_SPACE",
                        MissingProblem.EVIDENCE_MISSING), new MissingItem(ChecklistGroup.EVIDENCE, SPACE_1, "KITCHEN",
                        MissingProblem.EVIDENCE_MISSING), new MissingItem(ChecklistGroup.EVIDENCE, SPACE_1, "BATHROOM",
                        MissingProblem.EVIDENCE_MISSING)), evidence);
        assertEquals(Readiness.SUBMISSION_NOT_AVAILABLE, holder.readiness().submissionUnavailableReason());
    }

    @Test
    void read_uploadsOffWithASetRow_photosStayAvailableUploadDisabled() {
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();
        h.readyPhoto(checklist.getId(), EvidenceCategory.EXTERIOR_ACCESS, MediaPlacement.asset());

        ChecklistView view = h.queries.read(own(SALE_A), checklist.getId().getValue());

        assertTrue(view.media().available());
        assertFalse(view.media().uploadEnabled());
        assertTrue(view.readiness().missing().stream().noneMatch(item -> item.problem()
                == MissingProblem.EVIDENCE_PENDING));
    }

    @Test
    void read_intakePaused_uploadDisabledForTheHolder() {
        h.switches.uploads = true;
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();
        h.health.pause(PauseReason.STORE, Instant.now());

        assertFalse(h.queries.read(own(SALE_A), checklist.getId().getValue()).media().uploadEnabled());
    }

    private static MissingItem last(ChecklistView view) {
        List<MissingItem> missing = view.readiness().missing();
        return missing.get(missing.size() - 1);
    }

    // ==================== checkpoints ====================

    @Test
    void checkpoint_ofATakeover_holdsTheGroupsBeforeAndIsAccessLogged() {
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();
        h.lead(LEAD, "SURVEY_SCHEDULED", SALE_B);
        SurveyAppointment visit = h.appointments.all().get(0);
        h.commands.takeOver(own(SALE_B), new TakeOverChecklistCommand(checklist.getId().getValue(), 0L,
                "Được giao lại", new BasisInput(arrivalDate(visit), "Quản lý giao")));

        CheckpointView checkpoint = h.queries.readCheckpoint(own(SALE_B), checklist.getId().getValue(), 1);

        assertEquals(1, checkpoint.takeover().takeoverNo());
        assertEquals(7, checkpoint.groups().size());
        SurveyAccessLog log = h.accessLogs.all().get(h.accessLogs.all().size() - 1);
        assertEquals(AccessResourceType.CHECKPOINT, log.resourceTypeOrNull());
        assertEquals(checklist.getId().getValue() + ":1", log.resourceIdOrNull());
    }

    @Test
    void checkpoint_ofAnIntakeDeclaration_isNotFoundWithoutAnEvent() {
        h.lead(LEAD, "SURVEY_SCHEDULED", SALE_B);
        SurveyAppointment visit = h.visited(LEAD, SurveyIntent.LONG_TERM_RENT, 1, SALE_A);
        SurveyChecklist checklist = h.commands.start(own(SALE_B), new StartChecklistCommand(visit.getId().getValue(),
                intake(arrivalDate(visit)))).view().checklist();

        assertThrows(ChecklistNotFoundException.class, () -> h.queries.readCheckpoint(own(SALE_B),
                checklist.getId().getValue(), 1));
        assertThrows(ChecklistNotFoundException.class, () -> h.queries.readCheckpoint(own(SALE_B),
                checklist.getId().getValue(), 7));
        assertEquals(List.of(), h.securityEvents.all());
    }

    /** spec 4.10: a checkpoint read on a hidden lead writes a CHECKPOINT event whatever the number. */
    @Test
    void checkpoint_onAHiddenLead_isNotFoundWithACheckpointEvent() {
        SurveyChecklist checklist = h.started(LEAD, SALE_A).view().checklist();

        assertThrows(ChecklistNotFoundException.class, () -> h.queries.readCheckpoint(own(SALE_B),
                checklist.getId().getValue(), 42));

        SurveySecurityEvent event = h.securityEvents.all().get(0);
        assertEquals(SecurityResourceType.CHECKPOINT, event.resourceType());
        assertEquals(checklist.getId().getValue() + ":42", event.resourceId());
        assertEquals(SecurityAction.READ, event.action());
        assertTrue(h.accessLogs.all().stream().noneMatch(log -> log.userId().equals(SALE_B)));
    }
}
