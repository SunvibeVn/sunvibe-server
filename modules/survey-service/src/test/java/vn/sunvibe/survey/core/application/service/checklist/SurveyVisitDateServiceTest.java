package vn.sunvibe.survey.core.application.service.checklist;

import org.junit.jupiter.api.Test;
import vn.sunvibe.survey.core.application.usecase.checklist.SurveyVisitDateUseCase;
import vn.sunvibe.survey.core.domain.model.checklist.SurveyChecklistId;
import vn.sunvibe.survey.core.domain.repository.checklist.SurveyVisitDateRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Read 3 of ADR-012 decision 2 (listing-detail E07-S3 spec E07S3-D6): the Vietnam date of each answered arrival, the
 * distinct ids bounded at 250 before any read, an empty input answered without a read.
 */
class SurveyVisitDateServiceTest {

    private final RecordingVisitDates repository = new RecordingVisitDates();
    private final SurveyVisitDateService service = new SurveyVisitDateService(repository);

    @Test
    void visitDates_arrivalJustBeforeMidnightUtc_vietnamDate() {
        String revision = id(1);
        repository.arrivals.put(SurveyChecklistId.of(revision), Instant.parse("2026-11-19T17:30:00Z"));

        Map<String, LocalDate> dates = service.visitDates(List.of(revision));

        assertEquals(Map.of(revision, LocalDate.of(2026, 11, 20)), dates);
    }

    @Test
    void visitDates_duplicateIds_askedOnce() {
        List<String> ids = new ArrayList<>();
        for (int number = 1; number <= SurveyVisitDateUseCase.MAX_REVISIONS; number++) {
            ids.add(id(number));
        }
        ids.add(id(1));
        ids.add(id(SurveyVisitDateUseCase.MAX_REVISIONS));

        service.visitDates(ids);

        assertEquals(1, repository.calls.size());
        assertEquals(SurveyVisitDateUseCase.MAX_REVISIONS, repository.calls.getFirst().size());
        assertEquals(SurveyVisitDateUseCase.MAX_REVISIONS, repository.calls.getFirst().stream().distinct().count());
    }

    @Test
    void visitDates_251DistinctIds_refusedBeforeAnyCall() {
        List<String> ids = new ArrayList<>();
        for (int number = 1; number <= SurveyVisitDateUseCase.MAX_REVISIONS + 1; number++) {
            ids.add(id(number));
        }

        assertThrows(IllegalArgumentException.class, () -> service.visitDates(ids));

        assertEquals(List.of(), repository.calls);
    }

    @Test
    void visitDates_empty_emptyNoCall() {
        assertEquals(Map.of(), service.visitDates(List.of()));

        assertEquals(List.of(), repository.calls);
    }

    @Test
    void visitDates_answer_unmodifiable() {
        String revision = id(1);
        repository.arrivals.put(SurveyChecklistId.of(revision), Instant.parse("2026-11-19T03:00:00Z"));

        Map<String, LocalDate> dates = service.visitDates(List.of(revision));

        assertThrows(UnsupportedOperationException.class, () -> dates.put(id(2), LocalDate.of(2026, 11, 19)));
        assertTrue(dates.containsKey(revision));
    }

    /** A valid ULID per number, so the ids pass {@link SurveyChecklistId#of}. */
    private static String id(int number) {
        return String.format("01K%023d", number);
    }

    /** Answers the stored arrivals of the asked ids and records each call's ids. */
    private static final class RecordingVisitDates implements SurveyVisitDateRepository {

        private final Map<SurveyChecklistId, Instant> arrivals = new HashMap<>();
        private final List<List<SurveyChecklistId>> calls = new ArrayList<>();

        @Override
        public Map<SurveyChecklistId, Instant> findArrivalsOfPassed(Collection<SurveyChecklistId> ids) {
            calls.add(List.copyOf(ids));
            Map<SurveyChecklistId, Instant> answer = new HashMap<>();
            ids.forEach(id -> {
                if (arrivals.containsKey(id)) {
                    answer.put(id, arrivals.get(id));
                }
            });
            return answer;
        }
    }
}
