package vn.sunvibe.survey.core.domain.model.checklist;

import org.junit.jupiter.api.Test;
import vn.sunvibe.survey.core.application.command.checklist.TakeOverChecklistCommand;
import vn.sunvibe.survey.core.application.command.common.BasisInput;
import vn.sunvibe.survey.core.application.query.checklist.CheckpointView;
import vn.sunvibe.survey.core.domain.model.appointment.Basis;
import vn.sunvibe.survey.core.domain.model.checklist.unit.GroupDocument;
import vn.sunvibe.survey.core.domain.model.checklist.unit.GroupState;
import vn.sunvibe.survey.core.presentation.dto.request.checklist.ChecklistBasisRequest;
import vn.sunvibe.survey.core.presentation.dto.request.checklist.ChecklistTakeoverRequest;
import vn.sunvibe.survey.core.presentation.dto.response.checklist.ChecklistBasis;
import vn.sunvibe.survey.core.presentation.dto.response.checklist.ChecklistTakeover;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * SV-280 pin: the reason, the basis and the groups of a takeover are private (survey-checklist spec 4.5), so no record
 * that carries them prints them. A record prints all its components unless it says otherwise.
 */
class TakeoverTextIsPrivateTest {

    private static final String REASON = "The surveyor is on sick leave";
    private static final String BASIS = "Confirmed by phone with the owner";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
    private static final Instant NOW = Instant.parse("2026-12-20T03:00:00Z");
    private static final SurveyChecklistId ID = SurveyChecklistId.generate();

    @Test
    void command_printsOnlyTheChecklist() {
        assertEquals("TakeOverChecklistCommand[" + ID + "]", new TakeOverChecklistCommand(ID.getValue(), 3L, REASON,
                new BasisInput(DAY, BASIS)).toString());
    }

    @Test
    void request_printsOnlyTheVersion() {
        assertEquals("ChecklistTakeoverRequest[3]",
                new ChecklistTakeoverRequest(3L, REASON, new ChecklistBasisRequest(DAY, BASIS)).toString());
    }

    @Test
    void row_printsOnlyTheChecklistNumberAndKind() {
        assertEquals("ChecklistTakeoverRow[" + ID + " #2 TAKEOVER]", row().toString());
    }

    @Test
    void checkpoint_printsNoGroup() {
        assertEquals("TakeoverCheckpoint[hidden]", new TakeoverCheckpoint(groups()).toString());
    }

    @Test
    void checkpointView_printsOnlyTheTakeoverRow() {
        assertEquals("CheckpointView[" + row() + "]", new CheckpointView(row(), groups(), null, Map.of()).toString());
    }

    @Test
    void response_printsOnlyTheNumber() {
        assertEquals("ChecklistTakeover[2]", new ChecklistTakeover(2, TakeoverKind.TAKEOVER, "U1", "From", "U2", "To",
                REASON, new ChecklistBasis(DAY, BASIS), NOW, true).toString());
    }

    private static ChecklistTakeoverRow row() {
        return new ChecklistTakeoverRow(7L, ID, 2, TakeoverKind.TAKEOVER, "U1", "U2", REASON, new Basis(DAY, BASIS),
                new TakeoverCheckpoint(groups()), NOW);
    }

    private static Map<ChecklistGroup, GroupState> groups() {
        Map<ChecklistGroup, GroupState> groups = new EnumMap<>(ChecklistGroup.class);
        ChecklistGroup.stored().forEach(
                group -> groups.put(group, new GroupState(GroupDocument.initial(group), 1L, NOW, "U1")));
        return groups;
    }
}
