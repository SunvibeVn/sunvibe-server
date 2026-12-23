package vn.sunvibe.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.auth.core.application.usecase.staff.ActiveStaffAccount;
import vn.sunvibe.auth.core.application.usecase.staff.ActiveStaffAccountUseCase;
import vn.sunvibe.listing.core.application.shared.external.account.PhotographerFacts;

/**
 * The adapter answers listing's photographers with auth's active staff accounts (listing-publish E06-S11 spec 5.7;
 * ADR-009), and only forwards: auth decides who is active and in which order.
 */
class AuthListingPhotographerAdapterTest {

	private static final String STAFF = "01JLSTAFF00000000000000000";
	private static final String OTHER = "01JLOTHER00000000000000000";

	private final List<String> asked = new ArrayList<>();

	private final AuthListingPhotographerAdapter adapter = new AuthListingPhotographerAdapter(
			new ActiveStaffAccountUseCase() {
				@Override
				public boolean isActiveStaff(String userId) {
					asked.add(userId);
					return STAFF.equals(userId);
				}

				@Override
				public List<ActiveStaffAccount> listActiveStaff() {
					return List.of(new ActiveStaffAccount(OTHER, "An"), new ActiveStaffAccount(STAFF, "Bình"));
				}
			});

	@Test
	void isActiveStaff_forwarded() {
		assertTrue(adapter.isActiveStaff(STAFF));
		assertFalse(adapter.isActiveStaff(OTHER));
		assertEquals(List.of(STAFF, OTHER), asked);
	}

	@Test
	void activeStaff_mappedInOrder() {
		assertEquals(List.of(new PhotographerFacts(OTHER, "An"), new PhotographerFacts(STAFF, "Bình")),
				adapter.activeStaff());
	}
}
