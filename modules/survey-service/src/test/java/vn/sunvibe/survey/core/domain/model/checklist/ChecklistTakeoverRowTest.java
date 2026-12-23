package vn.sunvibe.survey.core.domain.model.checklist;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import vn.sunvibe.survey.core.domain.model.appointment.Basis;
import vn.sunvibe.survey.core.domain.model.checklist.unit.GroupDocument;
import vn.sunvibe.survey.core.domain.model.checklist.unit.GroupState;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Only a TAKEOVER carries a checkpoint (survey-checklist spec 4.5, submission spec A-7). SV-088: the CHECK of the table
 * refuses one for START_BY_OTHER only, so for REVISION_BY_OTHER this constructor, which every write passes, is the guard.
 */
class ChecklistTakeoverRowTest {

    @ParameterizedTest
    @EnumSource(value = TakeoverKind.class, names = "TAKEOVER", mode = EnumSource.Mode.EXCLUDE)
    void checkpointOnAnyOtherKind_isRefused(TakeoverKind kind) {
        TakeoverCheckpoint checkpoint = checkpoint();
        assertDoesNotThrow(() -> row(kind, null));

        assertThrows(IllegalArgumentException.class, () -> row(kind, checkpoint));
    }

    private static TakeoverCheckpoint checkpoint() {
        Map<ChecklistGroup, GroupState> groups = new EnumMap<>(ChecklistGroup.class);
        ChecklistGroup.stored().forEach(
                group -> groups.put(group, new GroupState(GroupDocument.initial(group), 0L, null, null)));
        return new TakeoverCheckpoint(groups);
    }

    private static ChecklistTakeoverRow row(TakeoverKind kind, TakeoverCheckpoint checkpoint) {
        return new ChecklistTakeoverRow(1L, SurveyChecklistId.generate(), 1, kind,
                kind == TakeoverKind.START_BY_OTHER ? null : "U1", "U2", "Reason",
                new Basis(LocalDate.of(2026, 12, 20), "Phone"), checkpoint, Instant.parse("2026-12-20T03:00:00Z"));
    }
}
