package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import vn.sunvibe.listing.core.application.shared.external.survey.VisitDatePort;
import vn.sunvibe.survey.core.application.usecase.checklist.SurveyVisitDateUseCase;

/**
 * The adapter only forwards listing's visit date read to survey's read 3 and copies the answer (ADR-009; ADR-012
 * decision 2, read 3; listing-detail E07-S3 spec E07S3-D7).
 */
class SurveyVisitDateAdapterTest {

	@Test
	void visitDates_forwardsIdsAndCopiesAnswer() {
		List<List<String>> calls = new ArrayList<>();
		Map<String, LocalDate> answer = new HashMap<>(Map.of("01REV1", LocalDate.of(2026, 11, 20)));
		SurveyVisitDateAdapter adapter = new SurveyVisitDateAdapter(revisionIds -> {
			calls.add(List.copyOf(revisionIds));
			return answer;
		});

		Map<String, LocalDate> dates = adapter.visitDates(List.of("01REV1", "01REV2"));
		answer.put("01REV2", LocalDate.of(2026, 11, 21));

		assertEquals(List.of(List.of("01REV1", "01REV2")), calls);
		assertEquals(Map.of("01REV1", LocalDate.of(2026, 11, 20)), dates);
		assertThrows(UnsupportedOperationException.class, () -> dates.put("01REV3", LocalDate.of(2026, 11, 22)));
	}

	@Test
	void visitDates_maxRevisions_sameAsUseCase() {
		assertEquals(SurveyVisitDateUseCase.MAX_REVISIONS, VisitDatePort.MAX_REVISIONS);
	}
}
