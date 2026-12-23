package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadAssigneeView;
import vn.sunvibe.acquisition.core.application.usecase.survey.SurveyLeadAccess;
import vn.sunvibe.acquisition.core.application.usecase.survey.SurveyLeadViewer;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.shared.external.lead.LeadVisibilityFacts;
import vn.sunvibe.property.core.application.shared.external.lead.LeadVisibilityPort;

/**
 * The adapter only translates acquisition's answer whether a caller sees a lead (property-create paper-owner spec 7.5,
 * ADR-009): empty stays empty, a failure passes through.
 */
class AcquisitionLeadVisibilityAdapterTest {

	private static final String LEAD = "01LEAD";
	private static final IntakeViewer SALE = new IntakeViewer("01SALE", false);
	private static final IntakeViewer MANAGER = new IntakeViewer("01MANAGER", true);

	private final List<String> asked = new ArrayList<>();
	private final List<SurveyLeadViewer> viewers = new ArrayList<>();

	private LeadVisibilityPort answering(LeadAssigneeView viewOrNull) {
		return new AcquisitionLeadVisibilityAdapter((leadId, viewer) -> {
			asked.add(leadId);
			viewers.add(viewer);
			return Optional.ofNullable(viewOrNull);
		});
	}

	@Test
	void facts_visible_answersTheAssignee() {
		assertEquals(Optional.of(new LeadVisibilityFacts("01SALE")),
				answering(new LeadAssigneeView("01SALE")).facts(LEAD, SALE));
		assertEquals(Optional.of(new LeadVisibilityFacts(null)),
				answering(new LeadAssigneeView(null)).facts(LEAD, MANAGER));
		assertEquals(List.of(LEAD, LEAD), asked);
	}

	@Test
	void facts_notVisible_isEmpty() {
		assertEquals(Optional.empty(), answering(null).facts(LEAD, SALE));
	}

	@Test
	void facts_viewer_mapsItsAccess() {
		LeadVisibilityPort adapter = answering(new LeadAssigneeView("01SALE"));

		adapter.facts(LEAD, SALE);
		adapter.facts(LEAD, MANAGER);

		assertEquals(List.of(new SurveyLeadViewer("01SALE", SurveyLeadAccess.OWN),
				new SurveyLeadViewer("01MANAGER", SurveyLeadAccess.ALL)), viewers);
	}

	@Test
	void facts_providerFails_failurePasses() {
		IllegalStateException failure = new IllegalStateException("no answer");
		LeadVisibilityPort adapter = new AcquisitionLeadVisibilityAdapter((leadId, viewer) -> {
			throw failure;
		});

		assertSame(failure, assertThrows(IllegalStateException.class, () -> adapter.facts(LEAD, SALE)));
	}
}
