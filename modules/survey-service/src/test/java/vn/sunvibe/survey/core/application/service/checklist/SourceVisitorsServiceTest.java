package vn.sunvibe.survey.core.application.service.checklist;

import org.junit.jupiter.api.Test;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsUseCase;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsView;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;
import vn.sunvibe.survey.core.domain.repository.checklist.SourceVisitorsRepository;
import vn.sunvibe.survey.core.domain.repository.checklist.SourceVisitorsRow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The visitors of submitted revisions (property-create paper-owner spec 5.2, 7.5): the distinct ids bounded at 250 before
 * any read, an empty input answered without one.
 */
class SourceVisitorsServiceTest {

    private static final String PERFORMER = "01PERFORMER000000000000000";
    private static final String RECORDER = "01RECORDER0000000000000000";

    private final RecordingVisitors repository = new RecordingVisitors();
    private final SourceVisitorsService service = new SourceVisitorsService(repository);

    @Test
    void visitors_duplicateIds_askedOnce() {
        List<String> ids = ids(SourceVisitorsUseCase.MAX_REVISIONS);
        ids.add(id(1));
        ids.add(id(SourceVisitorsUseCase.MAX_REVISIONS));

        service.visitors(ids);

        assertEquals(1, repository.calls.size());
        assertEquals(SourceVisitorsUseCase.MAX_REVISIONS, repository.calls.getFirst().size());
        assertEquals(SourceVisitorsUseCase.MAX_REVISIONS, repository.calls.getFirst().stream().distinct().count());
    }

    @Test
    void visitors_251DistinctIds_refusedBeforeAnyCall() {
        List<String> ids = ids(SourceVisitorsUseCase.MAX_REVISIONS + 1);

        assertThrows(IllegalArgumentException.class, () -> service.visitors(ids));

        assertEquals(List.of(), repository.calls);
    }

    @Test
    void visitors_empty_emptyNoCall() {
        assertEquals(Map.of(), service.visitors(List.of()));

        assertEquals(List.of(), repository.calls);
    }

    @Test
    void visitors_answer_unmodifiable() {
        repository.rows.add(new SourceVisitorsRow(SurveyChecklistId.of(id(1)), PERFORMER, RECORDER));

        Map<String, SourceVisitorsView> visitors = service.visitors(List.of(id(1), id(2)));

        assertEquals(Map.of(id(1), new SourceVisitorsView(PERFORMER, RECORDER)), visitors);
        assertThrows(UnsupportedOperationException.class,
                () -> visitors.put(id(2), new SourceVisitorsView(PERFORMER, RECORDER)));
    }

    private static List<String> ids(int count) {
        List<String> ids = new ArrayList<>();
        for (int number = 1; number <= count; number++) {
            ids.add(id(number));
        }
        return ids;
    }

    /** A valid ULID per number, so the ids pass {@link SurveyChecklistId#of}. */
    private static String id(int number) {
        return String.format("01K%023d", number);
    }

    /** Answers the stored rows of the asked ids and records each call's ids. */
    private static final class RecordingVisitors implements SourceVisitorsRepository {

        private final List<SourceVisitorsRow> rows = new ArrayList<>();
        private final List<List<SurveyChecklistId>> calls = new ArrayList<>();

        @Override
        public List<SourceVisitorsRow> findVisitors(Collection<SurveyChecklistId> ids) {
            calls.add(List.copyOf(ids));
            return rows.stream().filter(row -> ids.contains(row.revisionId())).toList();
        }
    }
}
