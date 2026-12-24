package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadPhoneUseCase;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadPhoneView;
import vn.sunvibe.auth.core.application.usecase.staff.StaffPhoneUseCase;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhoneFacts;
import vn.sunvibe.property.core.application.shared.external.lead.LeadPhonePort;

/**
 * The adapter compares a phone with the lead's and asks auth about the lead's phone, not the one asked about
 * (property-create paper-owner spec 7.5, PL-23, ADR-009): no staff answer reads as staff, no lead as no answer, and a
 * failure of either provider passes through.
 */
class AcquisitionLeadPhoneAdapterTest {

	private static final String LEAD = "01LEAD";
	private static final String LEAD_PHONE = "+84900000001";
	private static final String OTHER_PHONE = "+84900000002";

	private final List<Set<String>> staffAsked = new ArrayList<>();

	/** Acquisition knows one lead and its phone. */
	private final LeadPhoneUseCase leads = leadId -> LEAD.equals(leadId) ? Optional.of(new LeadPhoneView(LEAD_PHONE))
			: Optional.empty();

	private LeadPhonePort adapter(Map<String, Boolean> staffAnswer) {
		return new AcquisitionLeadPhoneAdapter(leads, phones -> {
			staffAsked.add(Set.copyOf(phones));
			return staffAnswer;
		});
	}

	@Test
	void facts_samePhone_isSame() {
		assertEquals(Optional.of(new LeadPhoneFacts(true, false)),
				adapter(Map.of(LEAD_PHONE, false)).facts(LEAD, LEAD_PHONE));
	}

	@Test
	void facts_otherPhoneOrNull_isNotSame() {
		LeadPhonePort adapter = adapter(Map.of(LEAD_PHONE, false));

		assertEquals(Optional.of(new LeadPhoneFacts(false, false)), adapter.facts(LEAD, OTHER_PHONE));
		assertEquals(Optional.of(new LeadPhoneFacts(false, false)), adapter.facts(LEAD, null));
	}

	@Test
	void facts_leadPhoneOfStaff_isStaff() {
		assertEquals(Optional.of(new LeadPhoneFacts(false, true)),
				adapter(Map.of(LEAD_PHONE, true, OTHER_PHONE, false)).facts(LEAD, OTHER_PHONE));
		assertEquals(List.of(Set.of(LEAD_PHONE)), staffAsked);
	}

	@Test
	void facts_staffAnswerMissing_isStaff() {
		assertEquals(Optional.of(new LeadPhoneFacts(true, true)), adapter(Map.of()).facts(LEAD, LEAD_PHONE));
	}

	@Test
	void facts_unknownLead_isEmptyAndAsksNoStaff() {
		assertEquals(Optional.empty(), adapter(Map.of(LEAD_PHONE, false)).facts("01UNKNOWN", LEAD_PHONE));

		assertEquals(List.of(), staffAsked);
	}

	@Test
	void facts_eitherProviderFails_failurePasses() {
		IllegalStateException failure = new IllegalStateException("no answer");
		LeadPhoneUseCase failingLeads = leadId -> {
			throw failure;
		};
		StaffPhoneUseCase failingStaff = phones -> {
			throw failure;
		};

		assertSame(failure, assertThrows(IllegalStateException.class,
				() -> new AcquisitionLeadPhoneAdapter(failingLeads, phones -> Map.of()).facts(LEAD, LEAD_PHONE)));
		assertSame(failure, assertThrows(IllegalStateException.class,
				() -> new AcquisitionLeadPhoneAdapter(leads, failingStaff).facts(LEAD, LEAD_PHONE)));
	}
}
