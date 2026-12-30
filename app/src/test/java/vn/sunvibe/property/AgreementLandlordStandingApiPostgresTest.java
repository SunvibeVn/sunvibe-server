package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;

/**
 * What E05 answers when the landlord's account cannot sign in, over HTTP on PostgreSQL, at each of the seven places that
 * judge the landlord (brokerage-agreement US-1 AC-1, US-2 AC-5, US-3 AC-4, E-2, E-11): the eligibility view, the create,
 * the edit, the lock for signing, the new draft, the paper record and the activation. Needs Docker.
 */
class AgreementLandlordStandingApiPostgresTest extends AgreementStopApiTestBase {

	@Override
	String phonePrefix() {
		return "0376";
	}

	/**
	 * A landlord whose account is locked: property stops the whole asset, so each place is refused with BASIS and PROPERTY
	 * and writes nothing. It says nothing of the group OWNER: whether a landlord who cannot sign in has it too is no
	 * matter of this pin.
	 */
	@Test
	void lockedLandlord_viewAndEachCommand_refusedByTheAsset() throws Exception {
		List<String> places = new ArrayList<>();
		landlordPlaces(completedHome(unique("Locked Landlord Street")), (place, chain, call) -> {
			Written before = written(chain);
			String status = lock(chain);

			List<String> groups = refusedGroups(place, call.call());

			assertTrue(groups.containsAll(List.of("BASIS", "PROPERTY")), place + ": " + groups);
			assertEquals(before, written(chain), place);
			unlock(chain, status);
			confirmationCountsAgain(chain);
			places.add(place);
		});
		assertEquals(List.of("view", "create", "edit", "lock for signing", "new draft", "paper record", "activate"), places);
	}

	// ==================== the landlord's account ====================

	/** Locks the landlord's account as staff do; answers the status it had. */
	private String lock(Chain chain) {
		String owner = chain.owner().userId();
		String status = jdbc.queryForObject("select user_status from users where id = ?", String.class, owner);
		assertEquals(1, jdbc.update("update users set user_status = 'LOCK' where id = ?", owner));
		return status;
	}

	private void unlock(Chain chain, String status) {
		assertEquals(1, jdbc.update("update users set user_status = ? where id = ?", status, chain.owner().userId()));
	}

	/**
	 * A lock leaves the landlord's confirmation dead after the unlock too, because it counts only while the account's loss
	 * count is the one it read. The aligned count stands for a new confirmation and the restored result.
	 */
	private void confirmationCountsAgain(Chain chain) {
		String owner = chain.owner().userId();
		jdbc.update("update inventory_owner_proofs set sign_in_losses = (select sign_in_losses from users where id = ?)"
				+ " where user_id = ?", owner, owner);
	}

	// ==================== answers and rows ====================

	/** The groups of a refusal: every unit of the view, or the entries of 409 AGREEMENT_NOT_ELIGIBLE of a command. */
	private static List<String> refusedGroups(String place, Result answer) {
		List<String> groups = new ArrayList<>();
		if ("view".equals(place)) {
			assertEquals(200, answer.status(), answer.rawBody());
			assertEquals(1, answer.body().path("units").size(), answer.rawBody());
			JsonNode unit = answer.body().path("units").path(0);
			assertFalse(unit.path("eligible").asBoolean(true), answer.rawBody());
			unit.path("reasonGroups").forEach(group -> groups.add(group.asString()));
			return groups;
		}
		assertEquals(409, answer.status(), place + ": " + answer.rawBody());
		assertEquals("AGREEMENT_NOT_ELIGIBLE", answer.body().path("code").asString(), place + ": " + answer.rawBody());
		String prefix = "paper record".equals(place) ? "versions[0].reasonGroups." : "reasonGroups.";
		answer.body().path("errors").forEach(error -> {
			String field = error.path("field").asString();
			assertTrue(field.startsWith(prefix), place + ": " + answer.rawBody());
			groups.add(field.substring(prefix.length()));
		});
		return groups;
	}

	/** What a refused call must leave as it is: the unit's agreements, their versions and their history. */
	private record Written(List<Map<String, Object>> agreements, List<Map<String, Object>> versions, List<String> events) {
	}

	private Written written(Chain chain) {
		String id = chain.agreementId();
		return new Written(jdbc.queryForList("select * from brokerage_agreements where unit_id = ? order by id", chain.unitId()),
				id == null ? List.of() : jdbc.queryForList("select * from brokerage_agreement_versions where agreement_id = ?"
						+ " order by version_no", id), id == null ? List.of() : events(id));
	}
}
