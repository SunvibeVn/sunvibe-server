package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * A home stands where it is stored and where the leads of its completed links were surveyed (property-create intake spec 4.10,
 * SP-1 to SP-6, S-33), through the real filter chain. In these tests lead A is surveyed at X and links to a home, and lead B,
 * surveyed at X too, asks for a create. Needs Docker.
 */
class SurveyedPlaceApiPostgresTest extends SurveyedPlaceApiTestBase {

	@Override
	String phonePrefix() {
		return "0374";
	}

	private void assertCaseOpen(String signal, Passed passed) throws Exception {
		assertEquals("CASE_OPEN", blockOk(sale, passed.leadId()).path("status").asString());
		assertEquals("OPEN", jdbc.queryForObject("select status from inventory_duplicate_cases where id = ?", String.class,
				caseOf(passed, signal)));
	}

	private void assertForcedTo(String home, Passed passed) throws Exception {
		JsonNode block = blockOk(sale, passed.leadId());
		assertEquals("OWNER_CONFIRMED", block.path("status").asString(), block.toString());
		assertEquals(homeCode(home), block.path("forcedPropertyCode").asString(), block.toString());
	}

	// ==================== pins: what a ruling binds today (intake spec 4.7, 4.10) ====================

	/** Two leads of one owner surveyed at one place, and the ruling that both are one home, for which A goes on. */
	private record PairWon(Passed a, Passed b) {
	}

	/** @param homeOrNull a home that stands at the place already: its question to B is ruled DIFFERENT_ASSET first */
	private PairWon pairWon(String place, TestUser owner, String homeOrNull) throws Exception {
		Passed a = checkedHouse(place, owner);
		Passed b = checkedHouse(place, owner);
		assertEquals("CASE_OPEN", createTarget(b.leadId(), null).body().path("status").asString());
		if (homeOrNull != null) {
			ruled(caseOf(b, "ADDRESS"), "DIFFERENT_ASSET", null);
		}
		ruled(caseOf(b, "INTAKE"), "SAME_ASSET", intakeId(a.leadId()));
		return new PairWon(a, b);
	}

	/** The manager compared two leads and not the home, so a place that differs is still asked. */
	@Test
	void intakePairWon_linkFromElsewhere_linkPlaceAsked() throws Exception {
		TestUser owner = owner();
		String home = homeAt(unique("Pair Won Stored"), owner);
		PairWon pair = pairWon(unique("Pair Won Surveyed"), owner, null);
		linked(pair.a(), home);
		assertForcedTo(home, pair.b());

		SurveyApiTestSupport.ok(link(pair.b(), home));

		assertCaseOpen("LINK_PLACE", pair.b());
	}

	@Test
	void intakePairWon_linkPlaceRuledDifferent_linkStaysRefused() throws Exception {
		TestUser owner = owner();
		String home = homeAt(unique("Pair Place Stored"), owner);
		PairWon pair = pairWon(unique("Pair Place Surveyed"), owner, null);
		linked(pair.a(), home);
		SurveyApiTestSupport.ok(link(pair.b(), home));

		ruled(caseOf(pair.b(), "LINK_PLACE"), "DIFFERENT_ASSET", null);

		assertForcedTo(home, pair.b());
		assertRefused(400, "LINK_MAPPING_INVALID", link(pair.b(), home));
	}

	@Test
	void intakePairWon_homeRuledDifferent_linkStaysRefused() throws Exception {
		TestUser owner = owner();
		String place = unique("Pair Home Ruled");
		String home = homeAt(place, owner);
		PairWon pair = pairWon(place, owner, home);

		linked(pair.a(), home);

		assertForcedTo(home, pair.b());
		assertRefused(400, "LINK_MAPPING_INVALID", link(pair.b(), home));
	}

	@Test
	void sameAsset_thenAnotherLeadLinks_createStillRefused() throws Exception {
		TestUser owner = owner();
		String place = unique("Forced Then Linked");
		String home = homeAt(place, owner);
		Passed b = checkedHouse(place, owner);
		assertEquals("CASE_OPEN", createTarget(b.leadId(), null).body().path("status").asString());
		ruled(caseOf(b, "ADDRESS"), "SAME_ASSET", null);
		Passed other = checkedHouse(place, owner);

		linked(other, home);

		assertForcedTo(home, b);
		assertTrue(blockOk(sale, b.leadId()).path("target").isNull());
		assertRefused(409, "INTAKE_CREATE_NOT_ALLOWED", createTarget(b.leadId(), null));
	}

	// ==================== the gate of a create (SP-1 to SP-4) ====================

	/** Who the owner is confirmed by: an account, or the landlord's paper. */
	private enum Path { ACCOUNT, PAPER }

	/** Whoever owns a home, on either path. */
	private record Landlord(TestUser account, String phone) {
	}

	private Landlord landlord(Path path) throws Exception {
		return path == Path.ACCOUNT ? new Landlord(owner(), null) : new Landlord(null, recordPhone());
	}

	/** A home of this landlord that stands at this address. */
	private String homeOf(Landlord landlord, String address) throws Exception {
		return landlord.account() != null ? homeAt(address, landlord.account())
				: completedOnPaper(house(address), "Nguyễn Thị Nơi Khác", landlord.phone()).path("propertyId").asString();
	}

	/** A house surveyed here, whose landlord is confirmed and checked. */
	private Passed houseOf(Landlord landlord, String address) throws Exception {
		if (landlord.account() != null) {
			return checkedHouse(address, landlord.account());
		}
		Passed passed = house(address);
		acceptedEvidence(passed, "Nguyễn Thị Nơi Khác", landlord.phone());
		return passed;
	}

	private int homes() {
		return count("select count(*) from properties");
	}

	private String asksForACreate(Passed passed) throws Exception {
		Result answer = createTarget(passed.leadId(), null);
		SurveyApiTestSupport.ok(answer);
		return answer.body().path("status").asString();
	}

	/** Every case of this lead's intake that is stored open: its signal and the home it names, null for another intake. */
	private List<List<String>> openCases(Passed passed) {
		return jdbc.query("select signal, candidate_property_id from inventory_duplicate_cases where intake_id = ? and status = 'OPEN'"
				+ " order by id", (row, index) -> Arrays.asList(row.getString(1), row.getString(2)), intakeId(passed.leadId()));
	}

	private int casesWith(Passed passed, String home) {
		return count("select count(*) from inventory_duplicate_cases where intake_id = ? and candidate_property_id = ?",
				intakeId(passed.leadId()), home);
	}

	/** The create waits, and the one open case it has asks about this home. */
	private void assertAsked(Passed passed, String signal, String home) throws Exception {
		assertEquals("CASE_OPEN", blockOk(sale, passed.leadId()).path("status").asString());
		assertEquals(List.of(List.of(signal, home)), openCases(passed));
	}

	/** The completion that the lead's assignee sends on the preview of now. */
	private Result complete(Passed passed) throws Exception {
		return complete(sale, passed.leadId(), versionOf(sale, passed.leadId()), previewOk(passed.leadId()).path("previewHash").asString());
	}

	/** A home that stands elsewhere, a lead surveyed at the place that links to it, and a lead of another landlord at the place. */
	private record Linked(String place, Landlord landlord, String home, Passed link, Passed create) {
	}

	private Linked linkedFromElsewhere(String text, Path path) throws Exception {
		String place = unique(text);
		Landlord landlord = landlord(path);
		String home = homeOf(landlord, unique(text + " Stored"));
		Passed link = houseOf(landlord, place);
		linked(link, home);
		return new Linked(place, landlord, home, link, houseOf(landlord(path), place));
	}

	@ParameterizedTest
	@EnumSource(Path.class)
	void create_afterALinkFromElsewhere_case(Path path) throws Exception {
		Linked linked = linkedFromElsewhere("Linked First", path);
		int homes = homes();

		assertEquals("CASE_OPEN", asksForACreate(linked.create()));

		assertAsked(linked.create(), "ADDRESS", linked.home());
		assertEquals(homes, homes());
	}

	/** About 44 m between the home and the link, and as much between the link and the create, on one line. */
	@Test
	void create_pinNearTheLinkOnly_casePin() throws Exception {
		TestUser owner = owner();
		BigDecimal longitude = new BigDecimal("108.1100000");
		String home = homeAt(unique("Pin Stored"), owner);
		jdbc.update("update properties set latitude = 16.2100000, longitude = 108.1100000 where id = ?", home);
		Passed link = fixture.whole(leader, sale, "HOUSE", unique("Pin Linked"), new BigDecimal("16.2104000"), longitude);
		onAccountPath(() -> checked(link, owner));
		linked(link, home);
		Passed create = fixture.whole(leader, sale, "HOUSE", unique("Pin Created"), new BigDecimal("16.2108000"), longitude);
		onAccountPath(() -> checked(create, owner()));

		assertEquals("CASE_OPEN", asksForACreate(create));

		assertAsked(create, "PIN", home);
	}

	/** What became of a link after it completed. */
	private enum Since { OWNER_WITHDREW, MARKED_WRONG_ASSET, LEAD_CLOSED, LEAD_SUSPENDED, PAPER_WITHDRAWN, PAPER_CORRECTED }

	@ParameterizedTest
	@EnumSource(Since.class)
	void create_linkNoLongerUsable_stillCase(Since since) throws Exception {
		boolean paper = since == Since.PAPER_WITHDRAWN || since == Since.PAPER_CORRECTED;
		Linked linked = linkedFromElsewhere("Link Over " + since, paper ? Path.PAPER : Path.ACCOUNT);
		String lead = linked.link().leadId();
		switch (since) {
			case OWNER_WITHDREW -> {
				String request = jdbc.queryForObject("select request_id from inventory_owner_proofs where id = ?", String.class,
						proofIdOf(lead));
				assertEquals(204, withdraw(linked.landlord().account(), request, passwordOf(linked.landlord().account())).status());
			}
			case MARKED_WRONG_ASSET -> fixture.requalify(leader, linked.link().checklistId(), "WRONG_ASSET");
			case LEAD_CLOSED -> closed(lead);
			case LEAD_SUSPENDED -> SurveyApiTestSupport.ok(suspend(manager, lead, null, "The owner asks for the data",
					versionOf(manager, lead)));
			case PAPER_WITHDRAWN -> homeWithdrawn(manager, lead);
			case PAPER_CORRECTED -> corrected(manager, lead);
		}

		assertEquals("CASE_OPEN", asksForACreate(linked.create()));

		assertAsked(linked.create(), "ADDRESS", linked.home());
	}

	/** The manager ruled on two surveys, two pairs of rooms of one building, and the question now is the home. */
	@Test
	void create_ruledDifferentFromTheOtherIntake_stillCase() throws Exception {
		TestUser owner = owner();
		String place = unique("Two Floors");
		String home = property(owner.userId(), WARD, WARD_NAME, unique("Two Floors Stored"), "WHOLE_BUILDING", null);
		ownership(home, owner.userId());
		List<String> units = List.of(unit(home, "U1", "AVAILABLE"), unit(home, "U2", "AVAILABLE"));
		Passed link = fixture.parts(leader, sale, "WHOLE_BUILDING", place, "101", "102");
		onAccountPath(() -> checked(link, owner));
		Passed create = fixture.parts(leader, sale, "WHOLE_BUILDING", place, "201", "202");
		onAccountPath(() -> checked(create, owner()));
		SurveyApiTestSupport.ok(createTarget(create.leadId(), create.spaceIds().getFirst()));
		ruled(caseOf(create, "INTAKE"), "DIFFERENT_ASSET", null);

		linked(link, home, units);
		SurveyApiTestSupport.ok(createTarget(create.leadId(), create.spaceIds().getFirst()));

		assertAsked(create, "ADDRESS", home);
	}

	/** That manager was asked about a link, and this question is about the home. */
	@Test
	void create_linkPlaceRuledDifferent_stillCase() throws Exception {
		TestUser owner = owner();
		String place = unique("Link Refused");
		String home = homeAt(unique("Link Refused Stored"), owner);
		linked(checkedHouse(place, owner), home);
		Passed create = checkedHouse(place, owner);
		SurveyApiTestSupport.ok(link(create, home));
		ruled(caseOf(create, "LINK_PLACE"), "DIFFERENT_ASSET", null);

		assertEquals("CASE_OPEN", asksForACreate(create));

		assertAsked(create, "ADDRESS", home);
	}

	/** The lead asks for a create where this home stands, and the manager rules that they are two. */
	private Passed ruledApart(String place) throws Exception {
		Passed create = checkedHouse(place, owner());
		assertEquals("CASE_OPEN", asksForACreate(create));
		ruled(caseOf(create, "ADDRESS"), "DIFFERENT_ASSET", null);
		available(create.leadId(), create.spaceIds(), "VACANT");
		return create;
	}

	/** SP-3: the ruling covers the home with the links it had when the case was opened. */
	@Test
	void create_homeRuledDifferentBeforeTheLink_case() throws Exception {
		TestUser owner = owner();
		String place = unique("Ruled Before");
		String home = homeAt(place, owner);
		Passed create = ruledApart(place);
		linked(checkedHouse(place, owner), home);

		assertRefused(409, "INTAKE_DUPLICATE_CHECK", complete(create));

		assertAsked(create, "ADDRESS", home);
		assertEquals(2, casesWith(create, home));

		String alone = unique("Ruled Alone");
		String lonely = homeAt(alone, owner);
		Passed second = ruledApart(alone);
		assertEquals(200, complete(second).status());
		assertEquals(1, casesWith(second, lonely));
	}

	@Test
	void differentAsset_afterALinkFromElsewhere_createsTheHome() throws Exception {
		Linked linked = linkedFromElsewhere("Ruled Apart", Path.ACCOUNT);
		assertEquals("CASE_OPEN", asksForACreate(linked.create()));
		int homes = homes();

		ruled(caseOf(linked.create(), "ADDRESS"), "DIFFERENT_ASSET", null);
		available(linked.create().leadId(), linked.create().spaceIds(), "VACANT");
		completed(linked.create().leadId());

		assertEquals(homes + 1, homes());
		assertEquals(1, casesWith(linked.create(), linked.home()));
	}

	/** SP-6: with another owner the create waits, and the home is in dispute. */
	@Test
	void sameAsset_otherOwner_waitsAndDisputes() throws Exception {
		Linked linked = linkedFromElsewhere("Ruled Same", Path.ACCOUNT);
		assertEquals("CASE_OPEN", asksForACreate(linked.create()));

		ruled(caseOf(linked.create(), "ADDRESS"), "SAME_ASSET", null);

		JsonNode block = blockOk(sale, linked.create().leadId());
		assertEquals("CASE_OPEN", block.path("status").asString());
		assertEquals("WAITING", block.path("caseState").asString());
		Passed another = houseOf(linked.landlord(), linked.place());
		assertRefused(409, "INTAKE_DISPUTED", link(another, linked.home()));
	}

	/** Two flats of one building share the place, not the code. */
	@Test
	void create_anotherCodeWhereALinkWasSurveyed_noCase() throws Exception {
		TestUser owner = owner();
		String place = unique("Tower Linked");
		String home = property(owner.userId(), WARD, WARD_NAME, unique("Tower Stored"), "APARTMENT", null);
		ownership(home, owner.userId());
		unit(home, "U1", "AVAILABLE");
		Passed link = fixture.whole(leader, sale, "APARTMENT", place);
		onAccountPath(() -> checked(link, owner));
		linked(link, home);
		jdbc.update("update inventory_unit_mappings set space_code = 'B7' where intake_id = ?", intakeId(link.leadId()));
		Passed create = fixture.whole(leader, sale, "APARTMENT", place);
		onAccountPath(() -> checked(create, owner()));

		assertEquals("OWNER_CONFIRMED", asksForACreate(create));

		assertEquals(List.of(), openCases(create));
	}

	/** The lead first targets a home 44 m away, then the one at its own address, and completes there. */
	@Test
	void create_targetChangedBeforeTheLinkCompleted_onlyTheResultCounts() throws Exception {
		TestUser owner = owner();
		String place = unique("Target Changed");
		String left = homeAt(unique("Target Left"), owner);
		jdbc.update("update properties set latitude = 16.2200000, longitude = 108.1200000 where id = ?", left);
		String result = homeAt(place, owner);
		Passed link = fixture.whole(leader, sale, "HOUSE", place, new BigDecimal("16.2204000"), new BigDecimal("108.1200000"));
		onAccountPath(() -> checked(link, owner));
		assertEquals("OWNER_CONFIRMED", link(link, left).body().path("status").asString());
		Passed during = checkedHouse(place, owner());
		assertEquals("CASE_OPEN", asksForACreate(during));
		assertEquals(0, casesWith(during, left));
		closed(during.leadId());

		linked(link, result);

		Passed after = checkedHouse(place, owner());
		assertEquals("CASE_OPEN", asksForACreate(after));
		assertAsked(after, "ADDRESS", result);
	}

	// ==================== what a ruling on the home itself settles (SP-6) ====================

	/** The lead links to the home the manager named: no further question, and it completes. */
	private void assertLinksWithoutAQuestion(Passed passed, String home) throws Exception {
		int asked = casesWith(passed, home);
		assertEquals("OWNER_CONFIRMED", link(passed, home).body().path("status").asString());
		available(passed.leadId(), passed.spaceIds(), "VACANT");

		assertEquals(200, complete(passed).status());

		assertEquals(home, intakeRow(passed.leadId()).get("result_property_id"));
		assertEquals(asked, casesWith(passed, home));
	}

	@Test
	void sameAsset_sameOwner_linkWithoutASecondCase() throws Exception {
		TestUser owner = owner();
		String place = unique("Same Owner");
		String home = homeAt(unique("Same Owner Stored"), owner);
		linked(checkedHouse(place, owner), home);
		Passed create = checkedHouse(place, owner);
		assertEquals("CASE_OPEN", asksForACreate(create));

		ruled(caseOf(create, "ADDRESS"), "SAME_ASSET", null);

		assertForcedTo(home, create);
		assertLinksWithoutAQuestion(create, home);
	}

	@Test
	void sameAsset_afterLinkPlaceRuledDifferent_linkCompletes() throws Exception {
		TestUser owner = owner();
		String place = unique("Place Then Home");
		String home = homeAt(unique("Place Then Home Stored"), owner);
		linked(checkedHouse(place, owner), home);
		Passed create = checkedHouse(place, owner);
		SurveyApiTestSupport.ok(link(create, home));
		ruled(caseOf(create, "LINK_PLACE"), "DIFFERENT_ASSET", null);
		assertEquals("CASE_OPEN", asksForACreate(create));

		ruled(caseOf(create, "ADDRESS"), "SAME_ASSET", null);

		assertForcedTo(home, create);
		assertLinksWithoutAQuestion(create, home);
	}

	@Test
	void sameAsset_afterIntakesRuledDifferent_linkCompletes() throws Exception {
		TestUser owner = owner();
		String place = unique("Leads Then Home");
		String home = homeAt(unique("Leads Then Home Stored"), owner);
		Passed first = checkedHouse(place, owner);
		Passed create = checkedHouse(place, owner);
		assertEquals("CASE_OPEN", asksForACreate(create));
		ruled(caseOf(create, "INTAKE"), "DIFFERENT_ASSET", null);
		linked(first, home);
		assertEquals("CASE_OPEN", asksForACreate(create));

		ruled(caseOf(create, "ADDRESS"), "SAME_ASSET", null);

		assertForcedTo(home, create);
		assertLinksWithoutAQuestion(create, home);
	}

	// ==================== a create that waits while the link completes (SP-5) ====================

	/** A lead whose link onto a home elsewhere may complete, and a create at its place that waits in a case with that lead. */
	private Linked linkThatACreateWaitsFor(String text) throws Exception {
		String place = unique(text);
		Landlord landlord = landlord(Path.ACCOUNT);
		String home = homeOf(landlord, unique(text + " Stored"));
		Passed link = houseOf(landlord, place);
		SurveyApiTestSupport.ok(link(link, home));
		ruled(caseOf(link, "LINK_PLACE"), "SAME_ASSET", null);
		available(link.leadId(), link.spaceIds(), "VACANT");
		Passed create = houseOf(landlord(Path.ACCOUNT), place);
		assertEquals("CASE_OPEN", asksForACreate(create));
		assertCaseOpen("INTAKE", create);
		assertEquals(List.of(), askedHomes(create));
		return new Linked(place, landlord, home, link, create);
	}

	/** The home of each case of this lead's intake that names one and is stored open. */
	private List<String> askedHomes(Passed passed) {
		return openCases(passed).stream().map(item -> item.get(1)).filter(Objects::nonNull).toList();
	}

	@Test
	void link_completesWhileACreateWaits_theCreateStaysHeld() throws Exception {
		Linked linked = linkThatACreateWaitsFor("Handed On");
		Passed create = linked.create();
		String betweenTheLeads = caseOf(create, "INTAKE");
		Map<String, Object> before = intakeRow(create.leadId());

		completed(linked.link().leadId());

		assertEquals("CASE_OPEN", blockOk(sale, create.leadId()).path("status").asString());
		assertEquals(List.of(linked.home()), askedHomes(create));
		assertEquals(before, intakeRow(create.leadId()));
		String aboutTheHome = caseOf(create, "ADDRESS");
		List<String> open = listedIds(manager, "OPEN");
		assertTrue(open.contains(aboutTheHome));
		assertFalse(open.contains(betweenTheLeads));
		assertFalse(listedIds(manager, "DECIDED").contains(betweenTheLeads));
		assertRefused(409, "INTAKE_STATE", complete(sale, create.leadId(), versionOf(sale, create.leadId()), "0".repeat(64)));
		assertRefused(409, "INTAKE_STATE", decide(manager, betweenTheLeads,
				decision(betweenTheLeads, "DIFFERENT_ASSET", null, null)));

		ruled(aboutTheHome, "DIFFERENT_ASSET", null);

		available(create.leadId(), create.spaceIds(), "VACANT");
		assertEquals(200, complete(create).status());
	}

	/** SP-3: the older ruling was about the home without this link. */
	@Test
	void link_completesWhileACreateWaits_afterAnOlderRuling_case() throws Exception {
		TestUser owner = owner();
		String place = unique("Older Ruling");
		String home = homeAt(place, owner);
		Passed link = checkedHouse(place, owner);
		Passed create = checkedHouse(place, owner());
		assertEquals("CASE_OPEN", asksForACreate(create));
		String older = caseOf(create, "ADDRESS");
		ruled(older, "DIFFERENT_ASSET", null);
		assertCaseOpen("INTAKE", create);

		linked(link, home);

		assertEquals("CASE_OPEN", blockOk(sale, create.leadId()).path("status").asString());
		assertEquals(List.of(home), askedHomes(create));
		assertNotEquals(older, caseOf(create, "ADDRESS"));
	}

	@Test
	void link_completesWhileACreateWaits_homeIsDisputed() throws Exception {
		Linked linked = linkThatACreateWaitsFor("Disputed On");
		String first = linked.link().leadId();
		TestUser owner = linked.landlord().account();
		completed(first);
		String request = jdbc.queryForObject("select request_id from inventory_owner_proofs where id = ?", String.class,
				proofIdOf(first));
		assertEquals(204, withdraw(owner, request, passwordOf(owner)).status());
		onAccountPath(() -> {
			Issued again = issued(first, address(owner));
			confirmed(owner, again);
			return enter(owner, again.requestId(), started(manager, first));
		});
		Passed another = checkedHouse(linked.place(), owner);

		assertRefused(409, "INTAKE_DISPUTED", link(another, linked.home()));
		assertRefused(409, "INTAKE_DISPUTED", sendRestoration(first));

		ruled(caseOf(linked.create(), "ADDRESS"), "DIFFERENT_ASSET", null);

		SurveyApiTestSupport.ok(link(another, linked.home()));
		SurveyApiTestSupport.ok(sendRestoration(first));
	}

	/** One case between two leads was ruled, the other is over because its create died. */
	@Test
	void link_completesWithNoCaseOpen_opensNone() throws Exception {
		Linked ruled = linkThatACreateWaitsFor("Leads Ruled");
		ruled(caseOf(ruled.create(), "INTAKE"), "DIFFERENT_ASSET", null);
		Linked over = linkThatACreateWaitsFor("Create Closed");
		closed(over.create().leadId());

		completed(ruled.link().leadId());
		completed(over.link().leadId());

		assertEquals(0, casesWith(ruled.create(), ruled.home()));
		assertEquals(0, casesWith(over.create(), over.home()));
	}

	/** The manager has named this home already, while the case between the two leads is still open. */
	@Test
	void link_completesWhileTheCreateIsBound_opensNone() throws Exception {
		TestUser owner = owner();
		String place = unique("Bound Here");
		String home = homeAt(place, owner);
		Passed link = checkedHouse(place, owner);
		Passed create = checkedHouse(place, owner);
		assertEquals("CASE_OPEN", asksForACreate(create));
		ruled(caseOf(create, "ADDRESS"), "SAME_ASSET", null);
		assertCaseOpen("INTAKE", create);

		linked(link, home);

		assertEquals(1, casesWith(create, home));
		assertForcedTo(home, create);
	}

	/** Two homes of one owner within 50 m, and the manager has said which of them it is. */
	@Test
	void link_completesWhileTheCreateIsBoundElsewhere_opensNone() throws Exception {
		TestUser owner = owner();
		String place = unique("Bound Elsewhere");
		String home = homeAt(place, owner);
		String near = homeAt(unique("Bound Elsewhere Near"), owner);
		jdbc.update("update properties set latitude = 16.2300000, longitude = 108.1300000 where id = ?", near);
		Passed link = checkedHouse(place, owner);
		Passed create = fixture.whole(leader, sale, "HOUSE", place, new BigDecimal("16.2304000"), new BigDecimal("108.1300000"));
		onAccountPath(() -> checked(create, owner));
		assertEquals("CASE_OPEN", asksForACreate(create));
		ruled(caseOf(create, "ADDRESS"), "DIFFERENT_ASSET", null);
		ruled(caseOf(create, "PIN"), "SAME_ASSET", null);
		assertCaseOpen("INTAKE", create);

		linked(link, home);

		assertEquals(1, casesWith(create, home));
		assertForcedTo(near, create);
		linked(create, near);
		assertEquals(near, intakeRow(create.leadId()).get("result_property_id"));
	}

	/**
	 * The manager let the other lead go on with two rooms, and it changed to one of them since. That ruling holds nobody while
	 * the lead is open, and names its home to the create again as soon as the link completes.
	 */
	@Test
	void link_completesAsTheWinnerOfAnOlderSelection_opensNone() throws Exception {
		TestUser owner = owner();
		String place = unique("Rooms Changed");
		String home = property(owner.userId(), WARD, WARD_NAME, unique("Rooms Changed Stored"), "WHOLE_BUILDING", null);
		ownership(home, owner.userId());
		String unit = unit(home, "U1", "AVAILABLE");
		Passed link = fixture.parts(leader, sale, "WHOLE_BUILDING", place, "101", "102");
		onAccountPath(() -> checked(link, owner));
		Passed create = fixture.parts(leader, sale, "WHOLE_BUILDING", place, "101", "102");
		onAccountPath(() -> checked(create, owner));
		SurveyApiTestSupport.ok(createTarget(create.leadId(), create.spaceIds().getFirst()));
		ruled(caseOf(create, "INTAKE"), "SAME_ASSET", intakeId(link.leadId()));
		List<String> oneRoom = List.of(link.spaceIds().getFirst());
		onAccountPath(() -> {
			Issued again = proved(link.leadId(), oneRoom, owner);
			return enter(owner, again.requestId(), started(manager, link.leadId()));
		});
		SurveyApiTestSupport.ok(linkTarget(link.leadId(), home, oneRoom, List.of(unit)));
		ruled(caseOf(link, "LINK_PLACE"), "SAME_ASSET", null);
		available(link.leadId(), oneRoom, "VACANT");
		SurveyApiTestSupport.ok(createTarget(create.leadId(), create.spaceIds().getFirst()));
		assertCaseOpen("INTAKE", create);

		completed(link.leadId());

		assertEquals(0, casesWith(create, home));
		assertForcedTo(home, create);
	}
}
