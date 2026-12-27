package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.InventorySearchUseCase;
import vn.sunvibe.property.core.application.usecase.intake.OwnerCheckUseCase;
import vn.sunvibe.property.core.application.usecase.intake.OwnerConfirmationUseCase;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The reads of the intake that answer for a set of rows: an account's confirmations, the signals of the owner check and
 * the search of an owner's homes. Each row is answered as its own facts say, and the number of statements is the same for
 * a small and a larger set, counted at the JDBC level on the calling thread. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class IntakeSetReadsPostgresTest extends IntakeApiTestBase {

	private static final String WARD_NAME = "Hải Châu";

	@Autowired
	private StatementCounter counter;

	@Autowired
	private OwnerConfirmationUseCase confirmations;

	@Autowired
	private OwnerCheckUseCase ownerChecks;

	@Autowired
	private InventorySearchUseCase searches;

	@Autowired
	private IntakeLeadPort leads;

	@Override
	String phonePrefix() {
		return "0811";
	}

	// ==================== the answers ====================

	/**
	 * property-create intake spec 4.6, 7.3: a confirmation is listed while its proof is the live one of the lead's current
	 * intake. A completed intake stays current when a frozen photo is gone, an open one does not.
	 */
	@Test
	void confirmations_eachByItsOwnFacts_newestFirst() throws Exception {
		TestUser owner = owner();
		Passed open = house(unique("Set Open"));
		Issued ofOpen = proved(open, owner);
		Issued withdrawn = proved(house(unique("Set Withdrawn")), owner);
		assertEquals(204, withdraw(owner, withdrawn.requestId(), passwordOf(owner)).status());
		Passed completed = house(unique("Set Completed"));
		Issued ofCompleted = checked(completed, owner);
		SurveyApiTestSupport.ok(createTarget(completed.leadId(), null));
		available(completed.leadId(), completed.spaceIds(), "VACANT");
		completed(completed.leadId());
		photosGone(completed);
		Passed photosGone = house(unique("Set Photos Gone"));
		proved(photosGone, owner);
		photosGone(photosGone);
		Passed requalified = house(unique("Set Requalified"));
		proved(requalified, owner);
		fixture.requalify(leader, requalified.checklistId(), "OTHER");
		Passed closed = house(unique("Set Closed"));
		proved(closed, owner);
		close(closed.leadId());
		Passed signedOut = house(unique("Set Sign-in Lost"));
		proved(signedOut, owner);
		jdbc.update("update inventory_owner_proofs set sign_in_losses = sign_in_losses + 1 where id = ?",
				proofIdOf(signedOut.leadId()));
		Passed twice = house(unique("Set Twice"));
		proved(twice, owner);
		jdbc.update("update inventory_owner_proofs set voided_at = ? where id = ?", Timestamp.from(Instant.now()),
				proofIdOf(twice.leadId()));
		Issued ofTwice = issued(twice.leadId(), address(owner));
		confirmed(owner, ofTwice);
		TestUser other = owner();
		Issued ofOther = proved(house(unique("Set Of Another")), other);
		Issued pending = issuedOn(house(unique("Set Pending")), owner);

		List<String> listed = listed(owner);

		assertEquals(List.of(pending.requestId() + " PENDING null", ofTwice.requestId() + " CONFIRMED " + leadCode(twice),
				ofCompleted.requestId() + " CONFIRMED " + leadCode(completed), ofOpen.requestId() + " CONFIRMED " + leadCode(open)),
				listed);
		assertEquals(1, listed(other).size());
		assertTrue(listed(other).getFirst().startsWith(ofOther.requestId()), listed(other).toString());
	}

	/** An intake that a landlord's evidence on paper took over lists no confirmation of the account. */
	@Test
	void confirmations_intakeOnPaper_notListed() throws Exception {
		TestUser owner = owner();
		Passed kept = house(unique("Set Kept"));
		Issued ofKept = proved(kept, owner);
		Passed onPaper = house(unique("Set On Paper"));
		waitingOnPaper(onPaper, owner);

		assertEquals(List.of(ofKept.requestId() + " CONFIRMED " + leadCode(kept)), listed(owner));
	}

	/**
	 * property-create intake spec 7.1: the signals count live proofs, and a lead of the phone names another owner by its
	 * live proof or by the home of its latest result.
	 */
	@Test
	void ownerCheckSignals_eachProofAndLeadByItsOwnFacts() throws Exception {
		TestUser owner = owner();
		Passed main = house(unique("Signals Main"));
		proved(main, owner);
		Map<String, Long> before = signals(main.leadId());
		assertEquals(List.of(1L, 0L, 1L, 0L, 0L), List.of(before.get("accountProofs"), before.get("accountRefusals"),
				before.get("creatorProofs"), before.get("otherOpenLeadsOfPhone"), before.get("otherOwnersOnPhone")));

		// one live; the others died by the photo, the mark and the closed lead; a check had started on the last two
		proved(house(unique("Signals Live")), owner);
		Passed photosGone = house(unique("Signals Photos Gone"));
		proved(photosGone, owner);
		photosGone(photosGone);
		Passed requalified = house(unique("Signals Requalified"));
		proved(requalified, owner);
		started(manager, requalified.leadId());
		fixture.requalify(leader, requalified.checklistId(), "OTHER");
		Passed closed = house(unique("Signals Closed"));
		proved(closed, owner);
		started(manager, closed.leadId());
		close(closed.leadId());
		// a completed intake whose photos are gone, and a proof of another selection
		Passed completed = house(unique("Signals Completed"));
		createdHouse(completed, owner);
		photosGone(completed);
		Passed otherScope = house(unique("Signals Other Scope"));
		proved(otherScope, owner);
		assertEquals(1, jdbc.update("update inventory_owner_proofs set scope_hash = ? where id = ?", "0".repeat(64),
				proofIdOf(otherScope.leadId())));
		Map<String, Long> expected = new TreeMap<>(before);
		expected.put("accountProofs", 2L);
		expected.put("accountRefusals", 2L);
		expected.put("creatorProofs", 7L);
		expected.merge("creatorRefusals", 2L, Long::sum);
		assertEquals(expected, signals(main.leadId()));

		// leads of the phone: the same owner; another one; another one whose proof died; nobody yet
		Passed same = house(unique("Signals Same Owner"));
		proved(same, owner);
		Passed another = house(unique("Signals Another"));
		proved(another, owner());
		Passed died = house(unique("Signals Died"));
		proved(died, owner());
		photosGone(died);
		Passed nobody = house(unique("Signals Nobody"));
		// a result on a home of another account, one on a home of this account, and one on a landlord record's home
		Passed homeOfAnother = house(unique("Signals Home Of Another"));
		createdHouse(homeOfAnother, owner());
		voidProof(homeOfAnother);
		// its result is the latest one, no longer the current one
		fixture.requalify(leader, homeOfAnother.checklistId(), "OTHER");
		Passed homeOfSame = house(unique("Signals Home Of Same"));
		createdHouse(homeOfSame, owner);
		voidProof(homeOfSame);
		Passed homeOfRecord = house(unique("Signals Home Of Record"));
		String recordHome = createdHouse(homeOfRecord, owner).path("propertyId").asString();
		voidProof(homeOfRecord);
		handedToARecord(recordHome);
		// this account's live proof beside a result on a home that is another account's by now
		Passed homeSold = house(unique("Signals Home Sold"));
		String soldHome = createdHouse(homeSold, owner).path("propertyId").asString();
		assertEquals(1, jdbc.update("update properties set owner_id = ? where id = ?", owner().userId(), soldHome));
		// evidence on paper of a landlord record, and the same of a record that was stopped since
		Passed onPaper = house(unique("Signals On Paper"));
		waitingOnPaper(onPaper, owner);
		Passed stopped = house(unique("Signals Stopped Record"));
		paperOwners().stopAll(waitingOnPaper(stopped, owner));
		for (Passed passed : List.of(same, another, died, nobody, homeOfAnother, homeOfSame, homeOfRecord, homeSold, onPaper,
				stopped)) {
			samePhone(main, passed);
		}
		Map<String, Long> now = signals(main.leadId());
		assertEquals(10L, now.get("otherOpenLeadsOfPhone"));
		assertEquals(5L, now.get("otherOwnersOnPhone"), "two live proofs, and the three results on homes of others");
	}

	/** property-create intake spec 4.7: each home of the page with its own units, by unit code. */
	@Test
	void search_eachHomeWithItsOwnUnits_byCode() throws Exception {
		TestUser owner = owner();
		Passed passed = house(unique("Search Units"));
		checked(passed, owner);
		List<String> homes = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			homes.add(home(owner, "Search Units"));
		}
		Collections.sort(homes);
		String b = unit(homes.get(0), "B2", "AVAILABLE");
		String a = unit(homes.get(0), "A1", "AVAILABLE");
		String c = unit(homes.get(2), "C3", "AVAILABLE");
		jdbc.update("update units set location_label = 'Floor 3' where id = ?", c);

		JsonNode found = search(sale, passed.leadId(), "wardCode=" + WARD).body();

		assertEquals(homes, texts(found.path("items"), "propertyId"));
		assertEquals(List.of(a + "/A1/null", b + "/B2/null"), units(found.path("items").path(0)));
		assertEquals(List.of(), units(found.path("items").path(1)));
		assertEquals(List.of(c + "/C3/Floor 3"), units(found.path("items").path(2)));
		assertEquals(3, found.path("totalElements").asInt());
		String code = jdbc.queryForObject("select property_code from properties where id = ?", String.class, homes.get(0));
		assertEquals(List.of(a + "/A1/null", b + "/B2/null"), units(search(sale, passed.leadId(), "propertyCode=" + code)
				.body().path("items").path(0)));
	}

	// ==================== the statements ====================

	@Test
	void confirmations_oneOrThree_sameStatements() throws Exception {
		TestUser one = owner();
		TestUser three = owner();
		proved(house(unique("Counted One")), one);
		for (int i = 0; i < 3; i++) {
			proved(house(unique("Counted Three")), three);
		}

		assertEquals(1, confirmations.list(one.userId()).size());
		assertEquals(3, confirmations.list(three.userId()).size());
		assertEquals(counter.count(() -> confirmations.list(one.userId())),
				counter.count(() -> confirmations.list(three.userId())));
	}

	@Test
	void ownerCheckSignals_twoLeadsOfThePhoneOrSix_sameStatements() throws Exception {
		Passed small = signalled(1);
		Passed large = signalled(3);
		IntakeActor actor = new IntakeActor(leads.viewerFor(manager.userId(), Set.of("ROLE_SALES_MANAGER")), false, true, true);

		assertEquals(List.of(2L, 2L), List.of(signals(small.leadId()).get("accountProofs"),
				signals(small.leadId()).get("otherOwnersOnPhone")));
		assertEquals(List.of(4L, 6L), List.of(signals(large.leadId()).get("accountProofs"),
				signals(large.leadId()).get("otherOwnersOnPhone")));
		assertEquals(counter.count(() -> ownerChecks.context(small.leadId(), actor)),
				counter.count(() -> ownerChecks.context(large.leadId(), actor)));
	}

	@Test
	void search_oneHomeOrThree_sameStatements() throws Exception {
		TestUser owner = owner();
		Passed passed = house(unique("Search Counted"));
		checked(passed, owner);
		unit(home(owner, "Search Alone"), "A1", "AVAILABLE");
		for (int i = 0; i < 2; i++) {
			unit(home(owner, "Search Several"), "A1", "AVAILABLE");
		}
		IntakeActor actor = new IntakeActor(leads.viewerFor(sale.userId(), Set.of("ROLE_SALE")), true, false, false);

		assertEquals(1, searches.search(passed.leadId(), actor, null, null, "Search Alone", 0).items().size());
		assertEquals(3, searches.search(passed.leadId(), actor, null, WARD, null, 0).items().size());
		assertEquals(counter.count(() -> searches.search(passed.leadId(), actor, null, null, "Search Alone", 0)),
				counter.count(() -> searches.search(passed.leadId(), actor, null, WARD, null, 0)));
	}

	// ==================== helpers ====================

	/** A lead under check whose account has this many other proofs, and twice as many leads of its phone with other owners. */
	private Passed signalled(int size) throws Exception {
		TestUser owner = owner();
		Passed main = house(unique("Counted Main"));
		proved(main, owner);
		for (int i = 0; i < size; i++) {
			proved(house(unique("Counted Proof")), owner);
			Passed byProof = house(unique("Counted By Proof"));
			proved(byProof, owner());
			Passed byResult = house(unique("Counted By Result"));
			createdHouse(byResult, owner());
			samePhone(main, byProof);
			samePhone(main, byResult);
		}
		return main;
	}

	private Issued issuedOn(Passed passed, TestUser owner) throws Exception {
		selected(passed.leadId(), passed.spaceIds());
		return issued(passed.leadId(), address(owner));
	}

	/** The contents of the frozen photos are gone: an open intake on them is no longer live. */
	private void photosGone(Passed passed) {
		assertTrue(jdbc.update("update survey_media set content_missing_at = ? where checklist_id = ?",
				Timestamp.from(Instant.now()), passed.checklistId()) > 0);
	}

	/** An intake that this account confirmed first stands on evidence of a new landlord record; answers the record. */
	private String waitingOnPaper(Passed passed, TestUser first) throws Exception {
		proved(passed, first);
		voidProof(passed);
		String record = paperOwners().record(recordPhone());
		paperOwners().waiting((String) intakeRow(passed.leadId()).get("id"), record);
		return record;
	}

	private void voidProof(Passed passed) {
		assertEquals(1, jdbc.update("update inventory_owner_proofs set voided_at = ? where id = ?", Timestamp.from(Instant.now()),
				proofIdOf(passed.leadId())));
	}

	/** The home's ownership becomes one of a landlord record. */
	private void handedToARecord(String propertyId) {
		String record = paperOwners().record(recordPhone());
		jdbc.update("update properties set owner_id = null where id = ?", propertyId);
		assertEquals(1, jdbc.update("update property_ownerships set user_id = null, party_id = ? where property_id = ?"
				+ " and relation_type = 'OWNER'", record, propertyId));
	}

	private void samePhone(Passed as, Passed passed) {
		assertEquals(1, jdbc.update("update owner_leads set phone_normalized = (select phone_normalized from owner_leads where id = ?)"
				+ " where id = ?", as.leadId(), passed.leadId()));
	}

	private String home(TestUser owner, String street) {
		return property(owner.userId(), WARD, WARD_NAME, unique(street), "HOUSE", null);
	}

	private String leadCode(Passed passed) {
		return jdbc.queryForObject("select request_code from owner_leads where id = ?", String.class, passed.leadId());
	}

	/** The account's list as {@code requestId status leadCode}. */
	private List<String> listed(TestUser owner) throws Exception {
		Result answer = api.get(owner, CONFIRMATIONS);
		assertEquals(200, answer.status(), answer.rawBody());
		List<String> listed = new ArrayList<>();
		for (JsonNode item : answer.body().path("items")) {
			JsonNode details = item.path("details");
			listed.add(item.path("requestId").asString() + " " + item.path("status").asString() + " "
					+ (details.isObject() ? details.path("leadCode").asString() : "null"));
		}
		return listed;
	}

	private Map<String, Long> signals(String leadId) throws Exception {
		Result answer = context(manager, leadId);
		assertEquals(200, answer.status(), answer.rawBody());
		JsonNode signals = answer.body().path("signals");
		Map<String, Long> values = new TreeMap<>();
		AcquisitionApiTestSupport.fieldNames(signals).forEach(field -> values.put(field, signals.path(field).asLong(-1)));
		return values;
	}

	private static List<String> texts(JsonNode items, String field) {
		List<String> texts = new ArrayList<>();
		items.forEach(item -> texts.add(item.path(field).asString()));
		return texts;
	}

	private static List<String> units(JsonNode home) {
		List<String> units = new ArrayList<>();
		home.path("units").forEach(unit -> units.add(unit.path("unitId").asString() + "/" + unit.path("unitCode").asString() + "/"
				+ (unit.path("location").isNull() ? "null" : unit.path("location").asString())));
		return units;
	}
}
