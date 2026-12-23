package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkKind;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkNotice;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeUseCase;

/** The adapter only forwards: auth decides who may get a notice (acquisition-owner-lead-queue-ui DS-D16; ADR-009). */
class AuthStaffNoticeAdapterTest {

	private static final List<String> CODES = List.of("SV-7K3M-Q9TX", "SV-7K3M-Q9TY");

	private final List<String> asked = new ArrayList<>();
	private boolean answer = true;

	private final AuthStaffNoticeAdapter adapter = new AuthStaffNoticeAdapter(new StaffNoticeUseCase() {
		@Override
		public boolean notifyStaff(String userId, StaffNoticeKind kind, List<String> requestCodes) {
			asked.add(userId + " " + kind + " " + requestCodes);
			return answer;
		}

		@Override
		public List<String> listLeadManagerIds() {
			return List.of("M-2", "M-1");
		}
	});

	@Test
	void send_everyKind_forwardedWithItsCodes() {
		for (StaffWorkKind kind : StaffWorkKind.values()) {
			asked.clear();
			assertTrue(adapter.send(new StaffWorkNotice("S-1", kind, CODES)));
			assertEquals(List.of("S-1 " + kind.name() + " " + CODES), asked);
		}
		assertEquals(Stream.of(StaffNoticeKind.values()).map(Enum::name).toList(),
				Stream.of(StaffWorkKind.values()).map(Enum::name).toList());

		answer = false;
		assertFalse(adapter.send(new StaffWorkNotice("S-1", StaffWorkKind.LEAD_ASSIGNED, CODES)));
	}

	@Test
	void managers_forwardedInOrder() {
		assertEquals(List.of("M-2", "M-1"), adapter.managerIds());
	}
}
