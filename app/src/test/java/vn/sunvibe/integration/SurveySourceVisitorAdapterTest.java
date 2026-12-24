package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsUseCase;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsView;

/**
 * The adapter only translates survey's answer about the visitors of a revision (property-create paper-owner spec 7.5,
 * ADR-009): a revision without an answer stays absent, a failure passes through.
 */
class SurveySourceVisitorAdapterTest {

	private static final String REVISION = "01REV1";
	private static final String UNANSWERED = "01REV2";

	@Test
	void visitors_forwardsIdsAndMapsBothUsers() {
		List<Set<String>> calls = new ArrayList<>();
		SourceVisitorPort adapter = new SurveySourceVisitorAdapter(revisionIds -> {
			calls.add(Set.copyOf(revisionIds));
			return Map.of(REVISION, new SourceVisitorsView("01PERFORMER", "01RECORDER"));
		});

		Map<String, SourceVisitorFacts> facts = adapter.visitors(Set.of(REVISION));

		assertEquals(List.of(Set.of(REVISION)), calls);
		assertEquals(Map.of(REVISION, new SourceVisitorFacts("01PERFORMER", "01RECORDER")), facts);
	}

	/** An absent revision refuses the check (PL-23), so the adapter never fills it in. */
	@Test
	void visitors_missingRevision_staysMissing() {
		SourceVisitorPort adapter = new SurveySourceVisitorAdapter(
				revisionIds -> Map.of(REVISION, new SourceVisitorsView("01PERFORMER", "01RECORDER")));

		assertEquals(Set.of(REVISION), adapter.visitors(Set.of(REVISION, UNANSWERED)).keySet());
	}

	@Test
	void visitors_providerFails_failurePasses() {
		IllegalStateException failure = new IllegalStateException("no answer");
		SourceVisitorPort adapter = new SurveySourceVisitorAdapter(revisionIds -> {
			throw failure;
		});

		assertSame(failure, assertThrows(IllegalStateException.class, () -> adapter.visitors(Set.of(REVISION))));
	}

	@Test
	void visitors_maxRevisions_sameAsUseCase() {
		assertEquals(SourceVisitorsUseCase.MAX_REVISIONS, SourceVisitorPort.MAX_REVISIONS);
	}
}
