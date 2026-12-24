package vn.sunvibe.survey.core.application.service.checklist;

import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import vn.sunvibe.survey.core.application.command.common.BasisInput;
import vn.sunvibe.survey.core.application.command.common.CorrectionInput;
import vn.sunvibe.survey.core.application.command.checklist.SaveChecklistGroupCommand;
import vn.sunvibe.survey.core.application.command.checklist.TakeOverChecklistCommand;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistNotFoundException;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistRateLimitedException;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistReadOnlyException;
import vn.sunvibe.survey.core.application.exception.checklist.ChecklistTakeoverRequiredException;
import vn.sunvibe.survey.core.application.exception.common.SurveyConcurrentModificationException;
import vn.sunvibe.survey.core.application.exception.common.SurveyorIneligibleException;
import vn.sunvibe.survey.core.application.shared.external.lead.ChecklistActivity;
import vn.sunvibe.survey.core.application.shared.external.lead.ChecklistActivityType;
import vn.sunvibe.survey.core.domain.exception.checklist.ChecklistValidationException;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyAppointment;
import vn.sunvibe.survey.core.domain.model.appointment.SurveyIntent;
import vn.sunvibe.survey.core.domain.model.checklist.AmenitiesContent;
import vn.sunvibe.survey.core.domain.model.checklist.AmenityCode;
import vn.sunvibe.survey.core.domain.model.checklist.AmenityItem;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistGroup;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistSave;
import vn.sunvibe.survey.core.domain.model.checklist.ChecklistSource;
import vn.sunvibe.survey.core.domain.model.media.EvidenceCategory;
import vn.sunvibe.survey.core.domain.model.media.HoldReason;
import vn.sunvibe.survey.core.domain.model.media.MediaPlacement;
import vn.sunvibe.survey.core.domain.model.media.RemovalKind;
import vn.sunvibe.survey.core.domain.model.media.SurveyMedia;
import vn.sunvibe.survey.core.testsupport.MediaFixture;
import vn.sunvibe.survey.core.domain.model.checklist.DimensionsContent;
import vn.sunvibe.survey.core.domain.model.checklist.DimensionsSpace;
import vn.sunvibe.survey.core.domain.model.checklist.GroupContent;
import vn.sunvibe.survey.core.domain.model.checklist.IdentificationContent;
import vn.sunvibe.survey.core.domain.model.checklist.ObservedLocation;
import vn.sunvibe.survey.core.domain.model.checklist.ObservedPlaceNames;
import vn.sunvibe.survey.core.domain.model.checklist.OtherItem;
import vn.sunvibe.survey.core.domain.model.checklist.SourcedField;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklist;
import vn.sunvibe.survey.core.domain.model.checklist.Violation;
import vn.sunvibe.survey.core.domain.model.checklist.YesNo;
import vn.sunvibe.survey.core.domain.model.checklist.unit.GroupDocument;
import vn.sunvibe.survey.core.domain.model.checklist.unit.GroupState;
import vn.sunvibe.survey.core.domain.model.checklist.unit.Tombstone;
import vn.sunvibe.survey.core.domain.model.checklist.unit.UnitKey;
import vn.sunvibe.survey.core.domain.model.checklist.unit.UnitMeta;
import vn.sunvibe.survey.core.domain.model.log.AccessResourceType;
import vn.sunvibe.survey.core.domain.model.security.SecurityOutcome;
import vn.sunvibe.survey.core.domain.policy.checklist.CorrectedUnit;
import vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.AbstractList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.SPACE_1;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.SPACE_2;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.dimensions;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.dimensionsSpace;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.identification;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.identificationParts;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.identificationWhole;
import static vn.sunvibe.survey.core.testsupport.ChecklistFixture.observedSpace;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.LEAD;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.LEADER;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.SALE_A;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.SALE_B;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.all;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.arrivalDate;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.own;
import static vn.sunvibe.survey.core.testsupport.ChecklistServiceHarness.today;

/**
 * A group save (survey-checklist spec 5.5 steps 1..10, A-12, A-17, PD-3..PD-5): the check order, the locks taken
 * before any group row is read, the no-op, the cascade of a space removal, the correction and the writes.
 */
class SurveyChecklistCommandServiceSaveTest {

    private static final AmenityItem AIR_CONDITIONER = new AmenityItem(AmenityCode.AIR_CONDITIONER, YesNo.YES,
            ChecklistSource.OBSERVED_ON_SITE, null, null, null);
    private static final AmenityItem ELEVATOR = new AmenityItem(AmenityCode.ELEVATOR, YesNo.YES,
            ChecklistSource.OBSERVED_ON_SITE, null, null, null);
    private static final OtherItem ITEM_Z = new OtherItem("01JTEM000000000000000000Z1", "Rèm cửa", null, YesNo.YES,
            ChecklistSource.OBSERVED_ON_SITE, null, null, null);
    private static final UnitKey SHARED_AC = UnitKey.sharedItem(AmenityCode.AIR_CONDITIONER);

    private final ChecklistServiceHarness h = new ChecklistServiceHarness();
    private SurveyChecklist checklist;

    // ==================== order ====================

    @Test
    void save_invalidBodyForAnInvisibleLead_is400() {
        start(SALE_A);
        DimensionsContent bad = new DimensionsContent(List.of(new DimensionsSpace("bad", SourcedField.unknown(),
                SourcedField.unknown(), SourcedField.unknown(), SourcedField.unknown(), null)));

        assertPaths(() -> save(SALE_B, ChecklistGroup.DIMENSIONS, 0L, bad, null), "content.spaces.0.spaceId");
    }

    /** spec 5.5 step 1: the catalog check of the address runs before any lookup. */
    @Test
    void save_badWardOnHiddenLead_answers400() {
        start(SALE_A);
        IdentificationContent g1 = withAddress(new ObservedLocation("12 Bạch Đằng", "48", "99999", null, null));

        assertPaths(() -> save(SALE_B, ChecklistGroup.IDENTIFICATION, 0L, g1, null),
                "content.observedAddress.value.wardCode");
        assertEquals(List.of(), h.securityEvents.all());
    }

    /** The rules that need the body alone run before the transaction, so none is open while a body is checked. */
    @Test
    void save_refusedBody_beginsNoTransaction() {
        start(SALE_A);
        h.journalTransactions = true;
        h.journal.clear();
        DimensionsContent bad = new DimensionsContent(List.of(new DimensionsSpace("bad", SourcedField.unknown(),
                SourcedField.unknown(), SourcedField.unknown(), SourcedField.unknown(), null)));

        assertPaths(() -> h.commandsAsBean.save(own(SALE_A), new SaveChecklistGroupCommand(id(),
                ChecklistGroup.DIMENSIONS, 0L, Map.of(), null, bad)), "content.spaces.0.spaceId");
        assertPaths(() -> h.commandsAsBean.save(own(SALE_A), new SaveChecklistGroupCommand(id(),
                ChecklistGroup.DIMENSIONS, 0L, Map.of(), null, null)), "content");

        assertEquals(List.of(), h.journal);
    }

    /**
     * SV-444: the saves of every group share the sixty of the user, also a refused one and one that changes nothing.
     * The next is refused before its body is read and before a transaction begins; another user still saves.
     */
    @Test
    void save_pastTheLimitOfTheUser_isRefusedBeforeItsBodyIsRead() {
        start(SALE_A);
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);
        save(SALE_A, ChecklistGroup.DIMENSIONS, 1L, dimensions(SPACE_1), null);
        List<ChecklistGroup> groups = ChecklistGroup.stored();
        // start() saved the identification
        for (int i = 3; i < 60; i++) {
            ChecklistGroup group = groups.get(i % groups.size());
            assertPaths(() -> save(SALE_A, group, 0L, null, null), "content");
        }
        h.journalTransactions = true;
        h.journal.clear();

        for (ChecklistGroup group : groups) {
            assertThrows(ChecklistRateLimitedException.class, () -> save(SALE_A, group, 0L, null, null));
        }

        assertEquals(List.of(), h.journal);
        assertPaths(() -> save(SALE_B, ChecklistGroup.DIMENSIONS, 0L, null, null), "content");
    }

    /** SV-444: a save is in progress from before its body is read; the harness allows one for each user. */
    @Test
    void save_whileAnotherOfTheUserIsInProgress_isRefused() {
        start(SALE_A);
        List<DimensionsSpace> spaces = new AbstractList<>() {
            @Override
            public DimensionsSpace get(int index) {
                assertThrows(ChecklistRateLimitedException.class, () -> save(SALE_A, ChecklistGroup.PARTS, 0L, null, null));
                assertPaths(() -> save(SALE_B, ChecklistGroup.PARTS, 0L, null, null), "content");
                h.journal.add("body:read");
                return dimensions(SPACE_1).spaces().get(index);
            }

            @Override
            public int size() {
                return 1;
            }
        };

        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, new DimensionsContent(spaces), null);

        assertTrue(h.journal.contains("body:read"));
    }

    /** SV-444: whatever becomes of a save, it is no longer in progress; the harness allows one for each user. */
    @Test
    void save_everyOutcome_endsTheSaveInProgress() {
        start(SALE_A);

        assertPaths(() -> save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, null, null), "content");
        assertThrows(ChecklistNotFoundException.class, () -> h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(
                "01JUNKNOWNAAAAAAAAAAAAAAAA", ChecklistGroup.DIMENSIONS, 0L, Map.of(), null, dimensions(SPACE_1))));
        assertThrows(IllegalStateException.class, () -> save(SALE_A, ChecklistGroup.DIMENSIONS, 0L,
                new DimensionsContent(new AbstractList<>() {
                    @Override
                    public DimensionsSpace get(int index) {
                        throw new IllegalStateException("unexpected");
                    }

                    @Override
                    public int size() {
                        return 1;
                    }
                }), null));
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);
        save(SALE_A, ChecklistGroup.DIMENSIONS, 1L, dimensions(SPACE_1), null);
    }

    /** SV-452: a row held for too long ends the save, which may be sent again; the harness allows one in progress. */
    @Test
    void save_rowNotFreeInTime_isRefusedForLater_andTheSameSaveIsStoredAfterwards() {
        start(SALE_A);
        h.saveFailure = new CannotAcquireLockException("a row");
        h.lockWaitEnded = true;

        ChecklistRateLimitedException refused = assertThrows(ChecklistRateLimitedException.class,
                () -> save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null));

        assertEquals(2, refused.getRetryAfterSeconds());
        h.lockWaitEnded = false;
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);
    }

    /** SV-452: the bound of the whole save has the same answer. */
    @Test
    void save_notEndedInTime_isRefusedForLater_andTheSameSaveIsStoredAfterwards() {
        start(SALE_A);
        h.saveFailure = new QueryTimeoutException("cancelled");
        h.boundReached = true;

        ChecklistRateLimitedException refused = assertThrows(ChecklistRateLimitedException.class,
                () -> save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null));

        assertEquals(2, refused.getRetryAfterSeconds());
        assertTrue(h.ranWhenItFailed.compareTo(Duration.ofSeconds(5)) < 0, "the time of the transaction");
        h.boundReached = false;
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);
    }

    /** SV-452: a deadlock, a serialization failure or anything else is not the end of a lock wait. */
    @Test
    void save_anotherFailureOfTheDatabase_isThrownAsItIs() {
        start(SALE_A);
        for (RuntimeException failure : List.of(new CannotAcquireLockException("deadlock"),
                new PessimisticLockingFailureException("serialization"), new IllegalStateException("other"))) {
            h.saveFailure = failure;

            assertSame(failure, assertThrows(RuntimeException.class,
                    () -> save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null)));
        }
    }

    /** SV-452: the limit comes before the first read, which locks the lead. */
    @Test
    void save_boundsItsLockWaitsFirst() {
        start(SALE_A);
        h.journalTransactions = true;
        h.journal.clear();

        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);

        assertEquals(List.of("tx:begin", "lock-wait:bound"), h.journal.subList(0, 2));
    }

    /** The entries of a body are read for the check before the transaction begins, and stored within it. */
    @Test
    void save_bodyIsCheckedBeforeTheTransaction_andStoredWithinIt() {
        start(SALE_A);
        h.journalTransactions = true;
        h.journal.clear();
        List<DimensionsSpace> spaces = new AbstractList<>() {
            @Override
            public DimensionsSpace get(int index) {
                h.journal.add("body:read");
                return dimensions(SPACE_1).spaces().get(index);
            }

            @Override
            public int size() {
                return 1;
            }
        };

        h.commandsAsBean.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.DIMENSIONS, 0L, Map.of(),
                null, new DimensionsContent(spaces)));

        List<String> journal = h.journal;
        int begin = journal.indexOf("tx:begin");
        assertTrue(journal.indexOf("body:read") >= 0 && journal.lastIndexOf("body:read") < begin, journal.toString());
        assertEquals(1, journal.stream().filter("tx:begin"::equals).count(), journal.toString());
        assertTrue(begin < journal.indexOf("lead:activity:CHECKLIST_SAVED"), journal.toString());
        assertEquals(journal.size() - 1, journal.indexOf("tx:commit"), journal.toString());
    }

    /** The catalog is asked within the transaction; its refusals stand in one answer with those of the body. */
    @Test
    void save_identification_catalogRefusalJoinsThoseOfTheBody() {
        start(SALE_A);
        h.journalTransactions = true;
        h.journal.clear();
        IdentificationContent placed = withAddress(new ObservedLocation("12 Bạch Đằng", "48", "99999", null, null));
        IdentificationContent g1 = new IdentificationContent(placed.observedAddress(), "x".repeat(2001),
                placed.propertyType(), placed.fit(), placed.rentalScope(), placed.spaces(), placed.otherPartsNote(),
                "x".repeat(2001));

        ChecklistValidationException refused = assertThrows(ChecklistValidationException.class,
                () -> h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, null,
                        Map.of(), new CorrectionInput(" ", new BasisInput(today(), "Chủ nhà xác nhận")), g1)));

        List<String> paths = refused.violations().stream().map(Violation::path).toList();
        assertEquals(List.of("expectedVersion", "content.differenceNote", "content.generalNote", "correction.reason",
                "content.observedAddress.value.wardCode"), paths);
        assertEquals("tx:begin", h.journal.get(0), h.journal.toString());
    }

    /** spec 5.5: rules that need stored data never answer before the 404. */
    @Test
    void save_unknownSpaceForAnInvisibleLead_isNotFound() {
        start(SALE_A);

        assertThrows(ChecklistNotFoundException.class, () -> save(SALE_B, ChecklistGroup.DIMENSIONS, 0L,
                dimensions(SPACE_2), null));
        assertEquals(SecurityOutcome.NOT_VISIBLE, h.securityEvents.all().get(0).outcome());
    }

    @Test
    void save_nonAssigneeOnAReadOnlyDraft_is403NotReadOnly() {
        start(SALE_A);
        h.leads.withLead(LEAD, "SURVEY_SCHEDULED", "LONG_TERM_RENT", 2, SALE_A, 5L);

        assertThrows(AccessDeniedException.class, () -> save(LEADER, ChecklistGroup.DIMENSIONS, 0L,
                dimensions(SPACE_1), null, all(LEADER)));
        assertEquals(SecurityOutcome.NOT_ASSIGNEE, h.securityEvents.all().get(0).outcome());
    }

    @Test
    void save_readOnlyBefore422_422BeforeTakeoverRequired() {
        start(SALE_A);
        h.lead(LEAD, "ON_HOLD", SALE_A);
        h.directory.makeIneligible(SALE_A);
        assertThrows(ChecklistReadOnlyException.class, () -> save(SALE_A, ChecklistGroup.DIMENSIONS, 0L,
                dimensions(SPACE_1), null));

        h.lead(LEAD, "SURVEY_SCHEDULED", SALE_B);
        h.directory.makeIneligible(SALE_B);
        assertThrows(SurveyorIneligibleException.class, () -> save(SALE_B, ChecklistGroup.DIMENSIONS, 0L,
                dimensions(SPACE_1), null));
    }

    /** spec 5.5 step 6 before step 7: a non-holder sending the stored content is told to take over. */
    @Test
    void save_nonHolderWithTheStoredContent_isTakeoverRequired() {
        start(SALE_A);
        GroupContent stored = h.groups.get(checklist.getId(), ChecklistGroup.DIMENSIONS).document().content();
        h.lead(LEAD, "SURVEY_SCHEDULED", SALE_B);

        assertThrows(ChecklistTakeoverRequiredException.class, () -> save(SALE_B, ChecklistGroup.DIMENSIONS, 0L,
                stored, null));
    }

    /** spec A-17: equal content with a stale version answers the stored state and writes only the access log. */
    @Test
    void save_equalContentWithAStaleVersion_isANoOp() {
        start(SALE_A);
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);
        int activities = h.leads.checklistActivities().size();
        int logs = h.accessLogs.all().size();
        int rows = h.saves.all().size();

        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);

        assertEquals(1L, h.groups.get(checklist.getId(), ChecklistGroup.DIMENSIONS).version());
        assertEquals(rows, h.saves.all().size());
        assertEquals(activities, h.leads.checklistActivities().size());
        assertEquals(logs + 1, h.accessLogs.all().size());
    }

    @Test
    void save_staleVersion_beforeAStep9Violation() {
        start(SALE_A);
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);

        assertEquals("expectedVersion", assertThrows(SurveyConcurrentModificationException.class,
                () -> save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1, SPACE_2), null)).getField());
        assertPaths(() -> save(SALE_A, ChecklistGroup.DIMENSIONS, 1L, dimensions(SPACE_1, SPACE_2), null),
                "content.spaces.1.spaceId");
    }

    /** spec 5.5 step 9 before step 10: a stored-data violation answers before a missing correction. */
    @Test
    void save_step9ViolationBeforeAMissingCorrection() {
        startAndHandOverDimensions();
        DimensionsContent changedAndUnknownSpace = new DimensionsContent(List.of(
                withArea(SourcedField.of(new BigDecimal("50.0"), ChecklistSource.MEASURED)), dimensionsSpace(SPACE_2)));

        assertPaths(() -> save(SALE_B, ChecklistGroup.DIMENSIONS, 1L, changedAndUnknownSpace, null),
                "content.spaces.1.spaceId");
        assertPaths(() -> save(SALE_B, ChecklistGroup.DIMENSIONS, 1L, dims(withArea(SourcedField.of(
                new BigDecimal("50.0"), ChecklistSource.MEASURED))), null), "correction");
        assertEquals(2, h.saves.all().size());
    }

    // ==================== cascade (spec A-12) ====================

    @Test
    void save_removalWithAStaleOrMissingOtherGroupVersion_is409OnThatKeyAndWritesNothing() {
        startParts();
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1, SPACE_2), null);
        IdentificationContent one = identificationParts(observedSpace(SPACE_1, "P101"));

        assertEquals("otherGroupVersions.dimensions", assertThrows(SurveyConcurrentModificationException.class,
                () -> h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION,
                        1L, Map.of(ChecklistGroup.DIMENSIONS, 0L), null, one))).getField());
        assertEquals("otherGroupVersions.dimensions", assertThrows(SurveyConcurrentModificationException.class,
                () -> h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION,
                        1L, Map.of(), null, one))).getField());
        assertEquals(2, h.saves.all().size());
    }

    @Test
    void save_removalOfAsSpaceByB_writesEveryChangedGroupWithTheCorrectionOnTheG1Row() {
        startParts();
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1, SPACE_2), null);
        takeOverBy(SALE_B);
        IdentificationContent one = identificationParts(observedSpace(SPACE_1, "P101"));
        SaveChecklistGroupCommand removal = new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, 1L,
                Map.of(ChecklistGroup.DIMENSIONS, 1L), null, one);

        assertPaths(() -> h.commands.save(own(SALE_B), removal), "correction");

        h.commands.save(own(SALE_B), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, 1L,
                Map.of(ChecklistGroup.DIMENSIONS, 1L), correction(), one));

        List<ChecklistSave> rows = h.saves.all().subList(2, 4);
        assertEquals(List.of(ChecklistGroup.IDENTIFICATION, ChecklistGroup.DIMENSIONS),
                rows.stream().map(ChecklistSave::group).toList());
        assertTrue(rows.get(0).correctionOrNull() != null);
        assertNull(rows.get(1).correctionOrNull());
        List<CorrectedUnit> units = rows.get(0).correctionOrNull().units();
        assertTrue(units.contains(new CorrectedUnit(UnitKey.space(SPACE_2).value(), "P102")), units.toString());
        assertTrue(units.contains(new CorrectedUnit(UnitKey.spaceField(ChecklistGroup.DIMENSIONS, SPACE_2, "area")
                .value(), "P102")), units.toString());
        assertEquals(1, ((DimensionsContent) h.groups.get(checklist.getId(), ChecklistGroup.DIMENSIONS).document()
                .content()).spaces().size());
        assertEquals(2L, h.groups.get(checklist.getId(), ChecklistGroup.DIMENSIONS).version());
        assertEquals(2, h.leads.checklistActivities().stream()
                .filter(activity -> "IDENTIFICATION".equals(activity.detailOrNull())).count(), "A's first G1 save, B's removal");
    }

    // ==================== locks (spec 5.5, PD-3) ====================

    @Test
    void save_g3_takesG1ShareLockThenOwnRow_andReadsNoGroupRowBeforeItsLock() {
        start(SALE_A);
        h.journal.clear();

        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);

        List<String> groupCalls = h.journal.stream().filter(entry -> entry.startsWith("group:")).toList();
        assertEquals(List.of("group:share:IDENTIFICATION", "group:update-lock:DIMENSIONS", "group:write:DIMENSIONS"),
                groupCalls.subList(0, 3));
        assertTrue(h.journal.indexOf("lead:share") < h.journal.indexOf("group:share:IDENTIFICATION"));
        assertTrue(h.journal.indexOf("lead:activity:CHECKLIST_SAVED") > h.journal.indexOf("save-log:DIMENSIONS"));
    }

    @Test
    void save_g1Removal_readsOtherGroupsOnlyAfterG1Lock() {
        startParts();
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1, SPACE_2), null);
        h.journal.clear();

        h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, 1L,
                Map.of(ChecklistGroup.DIMENSIONS, 1L), null, identificationParts(observedSpace(SPACE_1, "P101"))));

        List<String> groupCalls = h.journal.stream().filter(entry -> entry.startsWith("group:")).toList();
        assertEquals(List.of("group:update-lock:IDENTIFICATION", "group:others", "group:update-lock:DIMENSIONS",
                "group:write:IDENTIFICATION", "group:write:DIMENSIONS"), groupCalls.subList(0, 5));
    }

    // ==================== writes (W16-5) ====================

    @Test
    void save_g3_storesTheValuesOneSaveLogRowAndOneHistoryEntry() {
        start(SALE_A);
        SurveyAppointment visit = h.appointments.all().get(0);

        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);

        GroupState state = h.groups.get(checklist.getId(), ChecklistGroup.DIMENSIONS);
        assertEquals(1L, state.version());
        assertEquals(SALE_A, state.updatedByUserId());
        UnitMeta area = state.document().meta().get(UnitKey.spaceField(ChecklistGroup.DIMENSIONS, SPACE_1, "area"));
        assertEquals(SALE_A, area.observedByUserId());
        assertEquals(arrivalDate(visit), area.observedOn());
        assertEquals(SALE_A, area.enteredByUserId());
        assertEquals(2, h.saves.all().size());
        assertEquals(ChecklistGroup.DIMENSIONS, last(h.saves.all()).group());
        assertEquals(1L, last(h.saves.all()).groupVersion());
        ChecklistActivity activity = last(h.leads.checklistActivities());
        assertEquals(ChecklistActivityType.CHECKLIST_SAVED, activity.type());
        assertEquals("DIMENSIONS", activity.detailOrNull());
        assertEquals(0L, h.groups.get(checklist.getId(), ChecklistGroup.PARTS).version());
        assertEquals(List.of(), h.leads.moves());
        assertEquals(0L, h.checklists.all().get(0).getVersion());
        assertEquals(AccessResourceType.CHECKLIST, h.accessLogs.all().get(h.accessLogs.all().size() - 1)
                .resourceTypeOrNull());
    }

    @Test
    void save_identification_keepsThePlaceNamesOfTheCatalog() {
        start(SALE_A);

        save(SALE_A, ChecklistGroup.IDENTIFICATION, 1L, withAddress(new ObservedLocation("12 Bạch Đằng", "48",
                "20194", new BigDecimal("16.0544071"), new BigDecimal("108.2021669"))), null);

        GroupState g1 = h.groups.get(checklist.getId(), ChecklistGroup.IDENTIFICATION);
        assertEquals(new ObservedPlaceNames("Da Nang", "Hai Chau"), g1.document().placeNamesOrNull());
        ObservedLocation stored = ((IdentificationContent) g1.document().content()).observedAddress().value();
        assertEquals(new BigDecimal("16.054407"), stored.latitude());
    }

    @Test
    void save_correctionNeededAndGiven_recordsItAndPointsTheUnitsToTheRow() {
        startAndHandOverDimensions();

        h.commands.save(own(SALE_B), new SaveChecklistGroupCommand(id(), ChecklistGroup.DIMENSIONS, 1L, Map.of(),
                correction(), dims(withArea(SourcedField.of(new BigDecimal("50.0"), ChecklistSource.MEASURED)))));

        ChecklistSave row = last(h.saves.all());
        UnitKey area = UnitKey.spaceField(ChecklistGroup.DIMENSIONS, SPACE_1, "area");
        assertEquals(List.of(new CorrectedUnit(area.value(), "A1")), row.correctionOrNull().units());
        UnitMeta meta = h.groups.get(checklist.getId(), ChecklistGroup.DIMENSIONS).document().meta().get(area);
        assertEquals(row.id(), meta.correctionSaveId());
        assertEquals(SALE_A, meta.observedByUserId());
        assertEquals(SALE_B, meta.enteredByUserId());
    }

    /** spec 5.2: a correction sent when none is needed is kept against every unit the save changed. */
    @Test
    void save_voluntaryCorrection_isRecordedAgainstEveryChangedUnit() {
        start(SALE_A);

        h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.DIMENSIONS, 0L, Map.of(),
                correction(), dimensions(SPACE_1)));

        List<CorrectedUnit> units = last(h.saves.all()).correctionOrNull().units();
        assertEquals(4, units.size());
        UnitMeta meta = h.groups.get(checklist.getId(), ChecklistGroup.DIMENSIONS).document().meta()
                .get(UnitKey.spaceField(ChecklistGroup.DIMENSIONS, SPACE_1, "bedrooms"));
        assertEquals(last(h.saves.all()).id(), meta.correctionSaveId());
    }

    @Test
    void save_correctionBasisBeforeTheVisit_is400() {
        start(SALE_A);
        SurveyAppointment visit = h.appointments.all().get(0);

        assertPaths(() -> h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.DIMENSIONS,
                0L, Map.of(), new CorrectionInput("Đo lại", new BasisInput(arrivalDate(visit).minusDays(1),
                "Đo lại bằng thước")), dimensions(SPACE_1))), "correction.basis.confirmedOn");
    }

    /** W16-13: a group-row conflict raised at flush answers on expectedVersion. */
    @Test
    void save_flushConflict_answersExpectedVersion() {
        start(SALE_A);
        h.groups.failNextUpdate = new ObjectOptimisticLockingFailureException(GroupState.class, "x");

        assertEquals("expectedVersion", assertThrows(SurveyConcurrentModificationException.class,
                () -> save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null)).getField());
    }

    // ==================== removal and return (spec A-29, BR-28, BR-29) ====================

    /** BR-29: B's removal stamps the tombstone with B, the save time and the correcting save; A stays the observer. */
    @Test
    void save_removalOfOthersItem_stampsTheTombstone() {
        startAndHandOverAmenities();

        h.commands.save(own(SALE_B), new SaveChecklistGroupCommand(id(), ChecklistGroup.AMENITIES, 1L, Map.of(),
                correction(), g6(List.of(ELEVATOR), List.of())));

        GroupState state = h.groups.get(checklist.getId(), ChecklistGroup.AMENITIES);
        assertEquals(new Tombstone(SALE_B, state.updatedAt(), SALE_A, arrivalDate(h.appointments.all().get(0)), null,
                ChecklistSource.OBSERVED_ON_SITE, last(h.saves.all()).id(), null),
                state.document().tombstone(SHARED_AC));
        assertFalse(state.document().meta().containsKey(SHARED_AC));
    }

    /** W16-46: B puts back what B removed: without a correction 400 and nothing written; with one, saved. */
    @Test
    void save_returnOfARemovedItem_needsACorrectionAndPointsItsMetaToTheSave() {
        startAndHandOverAmenities();
        h.commands.save(own(SALE_B), new SaveChecklistGroupCommand(id(), ChecklistGroup.AMENITIES, 1L, Map.of(),
                correction(), g6(List.of(ELEVATOR), List.of())));
        int rows = h.saves.all().size();
        int activities = h.leads.checklistActivities().size();

        assertPaths(() -> save(SALE_B, ChecklistGroup.AMENITIES, 2L, g6(List.of(AIR_CONDITIONER, ELEVATOR),
                List.of()), null), "correction");
        assertEquals(2L, h.groups.get(checklist.getId(), ChecklistGroup.AMENITIES).version());
        assertEquals(rows, h.saves.all().size());
        assertEquals(activities, h.leads.checklistActivities().size());

        h.commands.save(own(SALE_B), new SaveChecklistGroupCommand(id(), ChecklistGroup.AMENITIES, 2L, Map.of(),
                correction(), g6(List.of(AIR_CONDITIONER, ELEVATOR), List.of())));

        GroupDocument document = h.groups.get(checklist.getId(), ChecklistGroup.AMENITIES).document();
        UnitMeta meta = document.meta().get(SHARED_AC);
        assertEquals(last(h.saves.all()).id(), meta.correctionSaveId());
        assertEquals(SALE_A, meta.observedByUserId());
        assertEquals(SALE_B, meta.enteredByUserId());
        assertEquals(List.of(new CorrectedUnit(SHARED_AC.value(), null)), last(h.saves.all()).correctionOrNull()
                .units());
        assertNull(document.tombstone(SHARED_AC));
    }

    /** BR-29: a retried removal and a later save that leaves the item absent stamp nothing new. */
    @Test
    void save_retriedRemovalAndUnrelatedSave_leaveTheTombstone() {
        startAndHandOverAmenities();
        SaveChecklistGroupCommand removal = new SaveChecklistGroupCommand(id(), ChecklistGroup.AMENITIES, 1L, Map.of(),
                correction(), g6(List.of(ELEVATOR), List.of()));
        h.commands.save(own(SALE_B), removal);
        Tombstone stamped = h.groups.get(checklist.getId(), ChecklistGroup.AMENITIES).document().tombstone(SHARED_AC);
        assertEquals(SALE_B, stamped.enteredByUserId());

        h.commands.save(own(SALE_B), removal);
        assertEquals(2L, h.groups.get(checklist.getId(), ChecklistGroup.AMENITIES).version());
        save(SALE_B, ChecklistGroup.AMENITIES, 2L, g6(List.of(ELEVATOR), List.of(ITEM_Z)), null);

        GroupState state = h.groups.get(checklist.getId(), ChecklistGroup.AMENITIES);
        assertEquals(3L, state.version());
        assertEquals(stamped, state.document().tombstone(SHARED_AC));
    }

    /** spec A-12, A-29: a G1 removal of a space stamps the tombstone of its other item with the G1 saver. */
    @Test
    void save_cascadedSpaceRemoval_stampsOtherItemTombstoneWithTheG1Saver() {
        startParts();
        OtherItem y = new OtherItem(ITEM_Z.itemId(), "Kệ giày", SPACE_2, YesNo.YES, ChecklistSource.OBSERVED_ON_SITE,
                null, null, null);
        save(SALE_A, ChecklistGroup.AMENITIES, 0L, g6(List.of(), List.of(y)), null);
        takeOverBy(SALE_B);

        h.commands.save(own(SALE_B), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, 1L,
                Map.of(ChecklistGroup.AMENITIES, 1L), correction(), identificationParts(observedSpace(SPACE_1,
                "P101"))));

        ChecklistSave g1Row = h.saves.all().stream().filter(row -> row.group() == ChecklistGroup.IDENTIFICATION)
                .reduce((first, second) -> second).orElseThrow();
        GroupState g6 = h.groups.get(checklist.getId(), ChecklistGroup.AMENITIES);
        Tombstone tombstone = g6.document().tombstone(UnitKey.otherItem(y.itemId()));
        assertEquals(2L, g6.version());
        assertEquals(SALE_B, tombstone.enteredByUserId());
        assertEquals(SALE_A, tombstone.observedByUserId());
        assertEquals(g1Row.id(), tombstone.correctionSaveId());
    }

    // ==================== the G1 photo cascade (survey-media spec A-9, 5.4; SM-25) ====================

    @Test
    void save_g1EndingASpace_locksTheSetAndItsPhotosAfterTheGroupRows_removesThemByTheSave() {
        startParts();
        SurveyMedia ready = h.photo(checklist.getId(), EvidenceCategory.KITCHEN, MediaPlacement.space(SPACE_2,
                "P102"), SALE_A, MediaFixture::ready);
        SurveyMedia awaiting = h.photo(checklist.getId(), EvidenceCategory.MAIN_SPACE, MediaPlacement.space(SPACE_2,
                "P102"), SALE_A, photo -> photo);
        SurveyMedia kept = h.photo(checklist.getId(), EvidenceCategory.KITCHEN, MediaPlacement.space(SPACE_1,
                "P101"), SALE_A, MediaFixture::ready);
        long before = h.mediaSets.findForRead(id()).orElseThrow().getSetVersion();
        h.journal.clear();

        h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, 1L,
                Map.of(), null, identificationParts(observedSpace(SPACE_1, "P101"))));

        int g1Lock = h.journal.indexOf("group:update-lock:IDENTIFICATION");
        int setLock = h.journal.indexOf("set:lock");
        int photoLock = h.journal.stream().filter(entry -> entry.startsWith("media:lock")).findFirst()
                .map(h.journal::indexOf).orElse(-1);
        assertTrue(g1Lock >= 0 && g1Lock < setLock && setLock < photoLock, h.journal.toString());
        ChecklistSave g1Row = last(h.saves.all().stream().filter(row -> row.group() == ChecklistGroup.IDENTIFICATION)
                .toList());
        for (SurveyMedia removed : List.of(ready, awaiting)) {
            SurveyMedia stored = h.media.stored(removed.getId()).orElseThrow();
            assertEquals(RemovalKind.CASCADE, stored.getRemoval().kind());
            assertEquals(SALE_A, stored.getRemoval().byUserId());
            assertEquals(g1Row.id(), stored.getRemoval().bySaveIdOrNull());
        }
        assertNotNull(h.media.stored(ready.getId()).orElseThrow().getContentDeleteRequestedAt());
        assertEquals(1, h.mediaJobs.findByMedia(ready.getId()).size());
        assertFalse(h.media.stored(kept.getId()).orElseThrow().isRemoved());
        assertEquals(before + 1, h.mediaSets.findForRead(id()).orElseThrow().getSetVersion());
        assertEquals(1, h.leads.checklistActivities().stream()
                .filter(activity -> activity.type() == ChecklistActivityType.CHECKLIST_SAVED).count() - 1,
                "one CHECKLIST_SAVED of this save besides the first; no media History row");
        assertTrue(h.leads.checklistActivities().stream()
                .noneMatch(activity -> activity.type() == ChecklistActivityType.CHECKLIST_MEDIA_REMOVED));
    }

    @Test
    void save_g1EndingAPlacementOfOthersCommittedPhoto_needsCorrection_listsTheMediaUnit() {
        startParts();
        SurveyMedia others = h.photo(checklist.getId(), EvidenceCategory.BATHROOM, MediaPlacement.space(SPACE_2,
                "P102"), SALE_B, MediaFixture::ready);

        ChecklistValidationException refused = assertThrows(ChecklistValidationException.class, () ->
                h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, 1L,
                        Map.of(), null, identificationParts(observedSpace(SPACE_1, "P101")))));
        assertEquals("correction", refused.violations().get(0).path());
        assertFalse(h.media.stored(others.getId()).orElseThrow().isRemoved());

        h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, 1L,
                Map.of(), correction(), identificationParts(observedSpace(SPACE_1, "P101"))));

        ChecklistSave g1Row = last(h.saves.all().stream().filter(row -> row.group() == ChecklistGroup.IDENTIFICATION)
                .toList());
        assertEquals(List.of(new CorrectedUnit("media/" + others.getId().getValue(), "P102")),
                g1Row.correctionOrNull().units());
        assertTrue(h.media.stored(others.getId()).orElseThrow().isRemoved());
        assertNull(h.media.stored(others.getId()).orElseThrow().getRemoval().correctionOrNull(),
                "the save keeps the correction");
    }

    @Test
    void save_g1PartsToNull_removesSharedPhotos_aRenameTakesNoMediaLock() {
        startParts();
        SurveyMedia shared = h.photo(checklist.getId(), EvidenceCategory.SHARED_KITCHEN, MediaPlacement.asset(),
                SALE_A, MediaFixture::ready);
        SurveyMedia exterior = h.photo(checklist.getId(), EvidenceCategory.EXTERIOR_ACCESS, MediaPlacement.asset(),
                SALE_A, MediaFixture::ready);
        h.journal.clear();

        h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, 1L,
                Map.of(), null, identificationParts(observedSpace(SPACE_1, "P101"), observedSpace(SPACE_2,
                "P103"))));
        assertFalse(h.journal.contains("set:lock"), "a rename ends no placement: " + h.journal);

        save(SALE_A, ChecklistGroup.IDENTIFICATION, 2L, identification(null, List.of(
                observedSpace(SPACE_1, "P101"), observedSpace(SPACE_2, "P103"))), null);

        assertTrue(h.media.stored(shared.getId()).orElseThrow().isRemoved());
        assertFalse(h.media.stored(exterior.getId()).orElseThrow().isRemoved());
    }

    @Test
    void save_g1HeldPhotoOnAnEndedPlacement_removedWithoutDeletionRequest() {
        startParts();
        SurveyMedia held = h.photo(checklist.getId(), EvidenceCategory.KITCHEN, MediaPlacement.space(SPACE_2,
                "P102"), SALE_A, photo -> MediaFixture.held(MediaFixture.ready(photo), HoldReason.SECURITY_INCIDENT));

        h.commands.save(own(SALE_A), new SaveChecklistGroupCommand(id(), ChecklistGroup.IDENTIFICATION, 1L,
                Map.of(), null, identificationParts(observedSpace(SPACE_1, "P101"))));

        SurveyMedia stored = h.media.stored(held.getId()).orElseThrow();
        assertTrue(stored.isRemoved());
        assertNull(stored.getContentDeleteRequestedAt());
        assertEquals(List.of(), h.mediaJobs.findByMedia(held.getId()));
    }

    // ==================== helpers ====================

    /** A draft of the whole property with G1 saved by the performer (save-log row 0). */
    private void start(String performer) {
        checklist = h.started(LEAD, performer).view().checklist();
        save(performer, ChecklistGroup.IDENTIFICATION, 0L, identificationWhole(), null);
    }

    private void startParts() {
        checklist = h.started(LEAD, SALE_A).view().checklist();
        save(SALE_A, ChecklistGroup.IDENTIFICATION, 0L, identificationParts(observedSpace(SPACE_1, "P101"),
                observedSpace(SPACE_2, "P102")), null);
    }

    /** A saved G3 and G1 by A; then the lead goes to B, who takes the draft over. */
    private void startAndHandOverDimensions() {
        start(SALE_A);
        save(SALE_A, ChecklistGroup.DIMENSIONS, 0L, dimensions(SPACE_1), null);
        takeOverBy(SALE_B);
    }

    /** A saved G6 (the air conditioner and the elevator seen on site) and G1 by A; then B takes the draft over. */
    private void startAndHandOverAmenities() {
        start(SALE_A);
        save(SALE_A, ChecklistGroup.AMENITIES, 0L, g6(List.of(AIR_CONDITIONER, ELEVATOR), List.of()), null);
        takeOverBy(SALE_B);
    }

    private static AmenitiesContent g6(List<AmenityItem> shared, List<OtherItem> others) {
        return new AmenitiesContent(shared, List.of(), others);
    }

    private void takeOverBy(String user) {
        h.lead(LEAD, "SURVEY_SCHEDULED", user);
        SurveyAppointment visit = h.appointments.all().get(0);
        h.commands.takeOver(own(user), new TakeOverChecklistCommand(id(), h.checklists.all().get(0).getVersion(),
                "Được giao lại", new BasisInput(arrivalDate(visit), "Quản lý giao")));
    }

    private void save(String caller, ChecklistGroup group, long version, GroupContent content,
                      CorrectionInput correction) {
        save(caller, group, version, content, correction, own(caller));
    }

    private void save(String caller, ChecklistGroup group, long version, GroupContent content,
                      CorrectionInput correction,
                      vn.sunvibe.survey.core.application.shared.external.lead.SurveyViewer viewer) {
        h.commands.save(viewer, new SaveChecklistGroupCommand(id(), group, version, Map.of(), correction, content));
    }

    private static <T> T last(List<T> list) {
        return list.get(list.size() - 1);
    }

    private String id() {
        return checklist.getId().getValue();
    }

    private static CorrectionInput correction() {
        return new CorrectionInput("Đo lại diện tích", new BasisInput(today(), "Đo lại bằng thước laser"));
    }

    private static IdentificationContent withAddress(ObservedLocation address) {
        IdentificationContent g = identificationWhole();
        return new IdentificationContent(SourcedField.of(address, ChecklistSource.OBSERVED_ON_SITE), null,
                g.propertyType(), g.fit(), g.rentalScope(), g.spaces(), null, null);
    }

    private static DimensionsContent dims(DimensionsSpace space) {
        return new DimensionsContent(List.of(space));
    }

    private static DimensionsSpace withArea(SourcedField<BigDecimal> area) {
        DimensionsSpace s = dimensionsSpace(SPACE_1);
        return new DimensionsSpace(SPACE_1, area, s.bedrooms(), s.privateBathrooms(), s.sharedBathroomUse(), null);
    }

    private static void assertPaths(Supplier<?> call, String... paths) {
        ChecklistValidationException refused = assertThrows(ChecklistValidationException.class, call::get);
        assertEquals(List.of(paths), refused.violations().stream().map(Violation::path).toList());
    }

    private static void assertPaths(Runnable call, String... paths) {
        assertPaths(() -> {
            call.run();
            return null;
        }, paths);
    }
}
