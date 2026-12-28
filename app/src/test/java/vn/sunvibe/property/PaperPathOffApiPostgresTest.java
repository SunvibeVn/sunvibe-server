package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * An intake while the paper path is off, as in every environment by default (property-create paper-owner spec 4.8): the
 * account path from the selection to the restoration, stage by stage. The first three tests are pins: they pass on the
 * code before the paper path. Needs Docker.
 */
class PaperPathOffApiPostgresTest extends IntakeApiTestBase {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** The fields the paper path brings: tests of their own hold them. */
	private static final List<String> PAPER_FIELDS = List.of("ownerPath", "paperOwner", "takesEvidence");

	/** The whole block after the first selection of a house; a code, an id and a time stand by their kind. */
	private static final String SELECTED = """
			{"status": "DRAFT", "version": 0, "gate": {"ready": true, "reasons": []}, "earlierResult": null,
			 "source": {"revisionId": "<id>", "rentalScope": "WHOLE", "assetType": "HOUSE",
			  "spaces": [{"spaceId": "<id>", "code": "A1", "location": "Floor 1", "accessLimits": "ENTERED_ALL",
			   "sourceDate": "<date>"}],
			  "unconfirmedTerms": [
			   {"name": "electricity", "value": null, "source": null, "date": null},
			   {"name": "water", "value": null, "source": null, "date": null},
			   {"name": "internet", "value": null, "source": null, "date": null},
			   {"name": "parking", "value": null, "source": null, "date": null},
			   {"name": "serviceFee", "value": null, "source": null, "date": null},
			   {"name": "otherFees", "value": null, "source": null, "date": null},
			   {"name": "houseRules", "value": null, "source": null, "date": null},
			   {"name": "pets", "value": null, "source": null, "date": null},
			   {"name": "handoverMaintenance", "value": null, "source": null, "date": null}]},
			 "selection": {"spaceIds": ["<id>"]}, "ownerState": "NONE", "ownerCheck": "NONE", "target": null,
			 "forcedPropertyCode": null, "availability": [], "caseState": "NONE", "result": null,
			 "readiness": {"state": "NONE", "reasons": [], "sourceRevisionId": null, "units": [], "missingForBrokerage":
			  ["AGREEMENT", "ADVERTISING_PERMISSION", "CONFIRMED_TERMS", "PHOTO_RIGHTS"]},
			 "suspensions": []}
			""";

	/** What each later stage changes in the block of the stage before it: every other field stays equal. */
	private static final Map<String, String> CHANGES = stages(
			"request", """
					{"status": "AWAITING_OWNER", "version": 1, "ownerState": "WAITING"}
					""",
			"confirmation", """
					{"status": "OWNER_CONFIRMED", "version": 2, "ownerState": "CONFIRMED", "ownerCheck": "REQUIRED"}
					""",
			"check", """
					{"version": 4, "ownerCheck": "DONE"}
					""",
			"target", """
					{"version": 5, "target": {"mode": "CREATE", "propertyCode": null, "canonicalSpaceId": null}}
					""",
			"availability", """
					{"version": 6, "availability": [{"spaceId": "<id>", "state": "VACANT", "contactedOn": "<date>",
					 "note": "Owner said so on the phone", "expectedDate": null}]}
					""",
			"preview", """
					{}
					""",
			"completion", """
					{"status": "COMPLETED", "version": 7,
					 "result": {"propertyCode": "<code>", "unitCount": 1, "completedAt": "<time>"},
					 "readiness": {"state": "USABLE", "reasons": [],
					 "sourceRevisionId": "<id>",
					 "units": [{"unitId": "<id>", "unitCode": "<code>", "usable": true, "reasons": []}], "missingForBrokerage":
					  ["AGREEMENT", "ADVERTISING_PERMISSION", "CONFIRMED_TERMS", "PHOTO_RIGHTS"]}}
					""",
			"withdrawal", """
					{"version": 8, "ownerState": "NONE", "ownerCheck": "NONE",
					 "readiness": {"state": "SUSPENDED", "reasons": ["OWNER_NOT_CONFIRMED"],
					 "sourceRevisionId": "<id>",
					 "units": [{"unitId": "<id>", "unitCode": "<code>", "usable": true, "reasons": []}], "missingForBrokerage":
					  ["AGREEMENT", "ADVERTISING_PERMISSION", "CONFIRMED_TERMS", "PHOTO_RIGHTS"]}}
					""",
			"new request", """
					{"version": 9, "ownerState": "WAITING"}
					""",
			"new confirmation", """
					{"version": 10, "ownerState": "CONFIRMED", "ownerCheck": "REQUIRED"}
					""",
			"new check", """
					{"version": 12, "ownerCheck": "DONE"}
					""",
			"restoration", """
					{"version": 13,
					 "readiness": {"state": "USABLE", "reasons": [],
					 "sourceRevisionId": "<id>",
					 "units": [{"unitId": "<id>", "unitCode": "<code>", "usable": true, "reasons": []}], "missingForBrokerage":
					  ["AGREEMENT", "ADVERTISING_PERMISSION", "CONFIRMED_TERMS", "PHOTO_RIGHTS"]}}
					""");

	@Override
	String phonePrefix() {
		return "0838";
	}

	private static Map<String, String> stages(String... namesAndChanges) {
		Map<String, String> stages = new LinkedHashMap<>();
		for (int i = 0; i < namesAndChanges.length; i += 2) {
			stages.put(namesAndChanges[i], namesAndChanges[i + 1]);
		}
		return stages;
	}

	// ==================== the path in the block ====================

	private String pathOf(String leadId) throws Exception {
		return blockOk(sale, leadId).path("ownerPath").asString();
	}

	@Test
	void block_ownerPathAccount() throws Exception {
		Passed passed = house(unique("Path Off"));
		assertEquals("ACCOUNT", pathOf(passed.leadId()), "before the first selection");
		selected(passed.leadId(), passed.spaceIds());
		assertEquals("ACCOUNT", pathOf(passed.leadId()));
		createdHouse(passed, owner());
		assertEquals("ACCOUNT", pathOf(passed.leadId()), "the home of a user");
	}

	/** Evidence as it was recorded while the switch was on, by a Sale the pins below do not ask about. Answers its id. */
	private String earlierEvidence(String leadId) {
		Set<String> records = new TreeSet<>();
		PaperOwnerFixture paper = new PaperOwnerFixture(jdbc, ids, otherSale.userId(), leader.userId(), records);
		String proof = paper.waiting((String) intakeRow(leadId).get("id"), paper.record(recordPhone()));
		deleteAfterClass(List.copyOf(records));
		return proof;
	}

	/** The switch is off again after evidence was recorded: its row does not turn back to an account. */
	@Test
	void paperRow_switchedOff_staysPaper() throws Exception {
		Passed passed = house(unique("Path Switched Off"));
		selected(passed.leadId(), passed.spaceIds());
		String proof = earlierEvidence(passed.leadId());
		assertEquals("PAPER", pathOf(passed.leadId()));

		jdbc.update("update inventory_owner_proofs set voided_at = ? where id = ?", Timestamp.from(Instant.now()), proof);

		assertEquals("PAPER", pathOf(passed.leadId()), "by evidence that no longer counts, too");
		assertRefused(409, "OWNER_PATH_CLOSED",
				requestOwner(sale, passed.leadId(), "nobody@example.com", versionOf(sale, passed.leadId())));
	}

	/** With the switch off a new intake has no paper owner, and reading the landlord answers that there is none. */
	@Test
	void block_switchOff_paperOwnerNull() throws Exception {
		Passed passed = house(unique("Path Off Paper Owner"));
		selected(passed.leadId(), passed.spaceIds());

		JsonNode block = blockOk(sale, passed.leadId());

		assertEquals(true, block.has("paperOwner"), block.toString());
		assertEquals(true, block.path("paperOwner").isNull(), block.toString());
		Result landlord = api.get(sale, base(passed.leadId()) + "/landlord");
		assertEquals(200, landlord.status(), landlord.rawBody());
		assertEquals("NONE", landlord.body().path("state").asString());

		earlierEvidence(passed.leadId());
		assertEquals("CHECK_REQUIRED", blockOk(sale, passed.leadId()).path("paperOwner").path("state").asString(),
				"evidence that was recorded before goes on");
	}

	/** What a refused recording leaves: the attempt, and nothing about the landlord. */
	private void assertRecordingClosed(String leadId) throws Exception {
		String phone = recordPhone();
		Map<String, Object> row = intakeRow(leadId);
		int proofs = count("select count(*) from inventory_owner_proofs where lead_id = ?", leadId);

		assertRefused(409, "OWNER_PATH_CLOSED", api.put(sale, base(leadId) + "/landlord-evidence",
				LandlordApiTestBase.evidence("Landlord Off", phone, versionOf(sale, leadId))));

		assertEquals(1, count("select count(*) from inventory_access_logs where lead_id = ? and action = 'LANDLORD_EVIDENCE_TRIED'",
				leadId));
		assertEquals(0, count("select count(*) from landlord_parties where phone = ?", phone));
		assertEquals(proofs, count("select count(*) from inventory_owner_proofs where lead_id = ?", leadId));
		assertEquals(0, count("select count(*) from inventory_intake_events where intake_id = ? and action = 'LANDLORD_EVIDENCE'",
				row.get("id")));
		assertEquals(row, intakeRow(leadId));
	}

	@Test
	void record_switchOff_409() throws Exception {
		Passed fresh = house(unique("Path Off Recording"));
		selected(fresh.leadId(), fresh.spaceIds());
		assertRecordingClosed(fresh.leadId());

		Passed waiting = house(unique("Path Off Recording Again"));
		selected(waiting.leadId(), waiting.spaceIds());
		earlierEvidence(waiting.leadId());
		assertRecordingClosed(waiting.leadId());
	}

	// ==================== the account path, stage by stage ====================

	private record Flow(String leadId, TestUser owner, Map<String, JsonNode> blocks) {
	}

	/** Every command of the account path on one lead, with the Sale's block after each. */
	private Flow accountFlow() throws Exception {
		Passed passed = house(unique("Account Path"));
		String lead = passed.leadId();
		TestUser owner = owner();
		Map<String, JsonNode> blocks = new LinkedHashMap<>();
		selected(lead, passed.spaceIds());
		blocks.put("selection", blockOk(sale, lead));
		Issued issued = issued(lead, address(owner));
		blocks.put("request", blockOk(sale, lead));
		confirmed(owner, issued);
		blocks.put("confirmation", blockOk(sale, lead));
		SurveyApiTestSupport.ok(context(manager, lead));
		assertEquals(204, enter(owner, issued.requestId(), started(manager, lead)).status());
		blocks.put("check", blockOk(sale, lead));
		SurveyApiTestSupport.ok(search(sale, lead, "wardCode=" + WARD + "&q=abc"));
		SurveyApiTestSupport.ok(createTarget(lead, null));
		blocks.put("target", blockOk(sale, lead));
		available(lead, passed.spaceIds(), "VACANT");
		blocks.put("availability", blockOk(sale, lead));
		String previewHash = previewOk(lead).path("previewHash").asString();
		blocks.put("preview", blockOk(sale, lead));
		SurveyApiTestSupport.ok(complete(sale, lead, versionOf(sale, lead), previewHash));
		blocks.put("completion", blockOk(sale, lead));
		assertEquals(204, withdraw(owner, issued.requestId(), passwordOf(owner)).status());
		blocks.put("withdrawal", blockOk(sale, lead));
		Issued again = issued(lead, address(owner));
		blocks.put("new request", blockOk(sale, lead));
		confirmed(owner, again);
		blocks.put("new confirmation", blockOk(sale, lead));
		assertEquals(204, enter(owner, again.requestId(), started(manager, lead)).status());
		blocks.put("new check", blockOk(sale, lead));
		Result restored = api.post(sale, base(lead) + "/restoration", Map.of("expectedVersion", versionOf(sale, lead)));
		SurveyApiTestSupport.ok(restored);
		blocks.put("restoration", blockOk(sale, lead));
		return new Flow(lead, owner, blocks);
	}

	/** The block without the paper fields; an id, a code of a property, a time and a date stand by their kind. */
	private static JsonNode byKind(JsonNode block) {
		ObjectNode copy = (ObjectNode) JSON.readTree(block.toString()
				.replaceAll("\"[0-9A-HJKMNP-TV-Z]{26}\"", "\"<id>\"")
				.replaceAll("\"[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\"", "\"<id>\"")
				.replaceAll("\"[A-Z]{2}-[A-Z]{3}-[0-9]{6}\"", "\"<code>\"")
				.replaceAll("\"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+Z\"", "\"<time>\"")
				.replaceAll("\"[0-9]{4}-[0-9]{2}-[0-9]{2}\"", "\"<date>\""));
		PAPER_FIELDS.forEach(copy::remove);
		return copy;
	}

	@Test
	void accountFlow_everyStage_sameBlock() throws Exception {
		Map<String, JsonNode> blocks = accountFlow().blocks();

		Map<String, JsonNode> expected = new LinkedHashMap<>();
		ObjectNode before = (ObjectNode) JSON.readTree(SELECTED);
		expected.put("selection", before);
		for (Map.Entry<String, String> stage : CHANGES.entrySet()) {
			ObjectNode after = before.deepCopy();
			after.setAll((ObjectNode) JSON.readTree(stage.getValue()));
			expected.put(stage.getKey(), after);
			before = after;
		}
		assertEquals(List.copyOf(expected.keySet()), List.copyOf(blocks.keySet()));
		assertAll(expected.entrySet().stream().<Executable>map(stage -> () -> assertEquals(stage.getValue().toString(),
				byKind(blocks.get(stage.getKey())).toString(), stage.getKey())));
	}

	@Test
	void accountFlow_accessLog_sameActions() throws Exception {
		Flow flow = accountFlow();

		assertEquals(Set.of("BLOCK_READ", "INVENTORY_SEARCH", "OWNER_CHECK_CONTEXT", "PREVIEW"), new TreeSet<>(jdbc.queryForList(
				"select distinct action from inventory_access_logs where lead_id = ?", String.class, flow.leadId())));
	}

	@Test
	void accountFlow_writesNoLandlordRow() throws Exception {
		Flow flow = accountFlow();

		for (String user : List.of(sale.userId(), manager.userId(), flow.owner().userId())) {
			assertEquals(0, count("select count(*) from landlord_parties where created_by_user_id = ? or name_by_user_id = ?"
					+ " or phone_by_user_id = ?", user, user, user));
		}
		assertEquals(0, count("select count(*) from landlord_party_history where lead_id = ? or actor_user_id in (?, ?, ?)",
				flow.leadId(), sale.userId(), manager.userId(), flow.owner().userId()));
		assertEquals(0, count("select count(*) from inventory_owner_proofs where lead_id = ? and party_id is not null",
				flow.leadId()));
		assertEquals(2, count("select count(*) from inventory_owner_proofs where lead_id = ? and user_id = ?",
				flow.leadId(), flow.owner().userId()));
	}

	/** A home that is created names its account, and a home that is linked stays as it was; no ownership row names a landlord record. */
	@Test
	void completion_account_writesNoLandlordRow() throws Exception {
		Flow created = accountFlow();
		assertOwnedByAccount((String) intakeRow(created.leadId()).get("result_property_id"), created.owner());

		Passed passed = house(unique("Account Link"));
		TestUser owner = owner();
		checked(passed, owner);
		String address = (String) intakeRow(passed.leadId()).get("address_norm");
		String linked = property(owner.userId(), WARD, "Hải Châu", address, "HOUSE", address);
		ownership(linked, owner.userId());
		SurveyApiTestSupport.ok(linkTarget(passed.leadId(), linked, passed.spaceIds(), List.of(unit(linked, "U1", "AVAILABLE"))));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
		completed(passed.leadId());
		assertEquals(linked, intakeRow(passed.leadId()).get("result_property_id"));
		assertOwnedByAccount(linked, owner);
	}

	private void assertOwnedByAccount(String propertyId, TestUser owner) {
		assertEquals(owner.userId(), jdbc.queryForObject("select owner_id from properties where id = ?", String.class, propertyId));
		Map<String, Object> row = jdbc.queryForMap("select * from property_ownerships where property_id = ?", propertyId);
		assertEquals(owner.userId(), row.get("user_id"));
		assertNull(row.get("party_id"));
		assertEquals(List.of("OWNER", "UNVERIFIED"), List.of(row.get("relation_type"), row.get("verification_state")));
	}
}
