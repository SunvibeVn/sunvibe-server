package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.ConfirmationHolder;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerPath;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneReason;
import vn.sunvibe.property.core.domain.model.party.LeadSender;
import vn.sunvibe.property.core.domain.model.party.PaperOwnerState;
import vn.sunvibe.property.core.domain.model.party.WithdrawalChannel;
import vn.sunvibe.property.core.domain.model.party.WithdrawalInformant;
import vn.sunvibe.property.core.domain.model.party.WithdrawalScope;
import vn.sunvibe.property.core.domain.policy.intake.ReadinessReason;

/**
 * The committed contract of property-create intake spec 7 (S-31). springdoc keys a schema by its simple name, so two records with
 * one name would silently become one, and a client would get the wrong fields.
 */
class IntakeContractTest {

	private static JsonNode contract() throws IOException {
		Path file = Files.exists(Path.of("api/openapi.json")) ? Path.of("api/openapi.json") : Path.of("../api/openapi.json");
		return JsonMapper.builder().build().readTree(Files.readString(file));
	}

	@Test
	void schemas_haveNoGenericNameThatTwoRecordsCouldShare() throws IOException {
		JsonNode schemas = contract().path("components").path("schemas");

		for (String generic : List.of("Item", "Items", "Target", "Result", "Part", "Gate", "Check", "Term", "Source", "Space", "Owner",
				"Mapping", "Availability", "Completion", "Refusal", "Signals", "Suspension", "Release", "Code", "Confirm", "Phrase")) {
			assertTrue(schemas.path(generic).isMissingNode(), generic);
		}
	}

	@Test
	void block_namesItsValuesAndItsNulls() throws IOException {
		JsonNode block = contract().path("components").path("schemas").path("IntakeBlockView").path("properties");

		assertEquals("[\"string\",\"null\"]", block.path("status").path("type").toString());
		assertEquals("[\"NONE\",\"WAITING\",\"CONFIRMED\"]", block.path("ownerState").path("enum").toString());
		assertEquals("[\"NONE\",\"OPEN\",\"WAITING\",\"DECIDED\"]", block.path("caseState").path("enum").toString());
		assertFalse(block.path("target").path("anyOf").isMissingNode(), "a target can be null");
	}

	/** A client labels every value, so the contract lists each reason the policy can answer, in its order. */
	@Test
	void readinessReasons_sameAsTheEnum() throws IOException {
		List<String> listed = new ArrayList<>();
		contract().path("components").path("schemas").path("IntakeReadiness").path("properties").path("reasons").path("items")
				.path("enum").forEach(value -> listed.add(value.asString()));

		assertEquals(Arrays.stream(ReadinessReason.values()).map(Enum::name).toList(), listed);
	}

	@Test
	void target_requestAndBlockTargetAreTwoSchemas() throws IOException {
		JsonNode paths = contract().path("paths");

		JsonNode put = paths.path("/api/v1/staff/owner-leads/{leadId}/inventory-intake/target").path("put");

		assertEquals("#/components/schemas/IntakeTargetRequest",
				put.path("requestBody").path("content").path("application/json").path("schema").path("$ref").asString());
	}

	// ==================== the paper path (property-create paper-owner spec 7) ====================

	private static final String LANDLORD = "/api/v1/staff/owner-leads/{leadId}/inventory-intake/landlord";
	private static final List<String> LANDLORD_SCHEMAS = List.of("LandlordEvidenceRequest", "IntakeLandlord", "IntakePaperOwner");

	private static JsonNode schema(String name) throws IOException {
		JsonNode schema = contract().path("components").path("schemas").path(name);
		assertFalse(schema.isMissingNode(), name);
		return schema.path("properties");
	}

	/** The values of an enum in the contract, a null among them left out. */
	private static List<String> values(JsonNode property) {
		List<String> values = new ArrayList<>();
		property.path("enum").forEach(value -> {
			if (!value.isNull()) {
				values.add(value.asString());
			}
		});
		return values;
	}

	private static List<String> names(Enum<?>[] values) {
		return Arrays.stream(values).map(Enum::name).toList();
	}

	@Test
	void block_paperFields_listTheirValues() throws IOException {
		assertEquals(names(OwnerPath.values()), values(schema("IntakeBlockView").path("ownerPath")));
		assertTrue(schema("IntakeBlockView").path("paperOwner").toString().contains("IntakePaperOwner"));
		for (String name : List.of("IntakePaperOwner", "IntakeLandlord")) {
			JsonNode fields = schema(name);
			assertEquals(names(PaperOwnerState.values()), values(fields.path("state")), name);
			assertEquals(names(PaperRefusalReason.values()), values(fields.path("refusalReason")), name);
			assertEquals(names(PaperDocumentType.values()), values(fields.path("documentType")), name);
		}
		assertEquals(names(PaperDocumentType.values()), values(schema("LandlordEvidenceRequest").path("documentType")));
	}

	/** A preview names an account or a landlord, never both, so a client has to read either as missing. */
	@Test
	void previewOwner_nullable() throws IOException {
		JsonNode preview = schema("IntakePreviewView");

		for (String owner : List.of("owner", "landlord")) {
			assertTrue(preview.path(owner).path("anyOf").toString().contains("{\"type\":\"null\"}"), owner + " " + preview.path(owner));
		}
		assertEquals(List.of("NONE", "REFUSED", "CHECK_REQUIRED", "WITHDRAWN", "STOPPED", "RECHECK_REQUIRED", "PROPERTY_PAUSED",
				"CHECKED", "CASE_ANSWERED"), values(schema("IntakePaperOwner").path("state")));
	}

	/** Each step after the check says what closes it on paper; the landlord's phone is an answer of the completion alone. */
	@Test
	void completion_paperErrors_listed() throws IOException {
		String intake = LANDLORD.substring(0, LANDLORD.lastIndexOf("/"));
		Map<String, String> steps = Map.of("/inventory-search", "get", "/target", "put", "/availability", "put", "/preview", "get",
				"/completion", "post", "/restoration", "post");
		for (Map.Entry<String, String> step : steps.entrySet()) {
			JsonNode responses = contract().path("paths").path(intake + step.getKey()).path(step.getValue()).path("responses");
			assertCodes(responses, "409", "OWNER_PROOF_REQUIRED", "evidence on paper");
			assertEquals(step.getKey().equals("/completion"),
					responses.path("400").path("description").asString().contains("LANDLORD_CONTACT_NOT_ACCEPTED"), step.getKey());
		}
		JsonNode completion = contract().path("paths").path(intake + "/completion").path("post").path("responses");
		assertCodes(completion, "409", "INTAKE_PREVIEW_STALE", "INTAKE_ALREADY_COMPLETED", "CONCURRENT_MODIFICATION");
	}

	/** "Not asked" can be said with a refusal only: an acceptance needs the answer, so it is no value of the enum. */
	@Test
	void paperCheck_enumsListed() throws IOException {
		JsonNode accept = schema("PaperCheckRequest");
		assertEquals(names(CheckMethod.values()), values(accept.path("method")));
		assertEquals(names(CheckNumber.values()), values(accept.path("numbersUsed").path("items")));
		assertEquals(names(LeadSender.values()), values(accept.path("leadSentBy")));
		for (String name : List.of("PaperCheckRefusalRequest", "PaperCheckRefusal")) {
			assertEquals(names(PaperRefusalReason.values()), values(schema(name).path("reason")), name);
			List<String> senders = new ArrayList<>(names(LeadSender.values()));
			senders.add("NOT_ASKED");
			assertEquals(senders, values(schema(name).path("leadSentBy")), name);
		}
		assertEquals(names(PaperDocumentType.values()), values(schema("PaperCheckContext").path("documentType")));
		assertEquals(names(LandlordPartyState.values()), values(schema("LandlordManaged").path("recordState")));
	}

	/** What a checker sends about old confirmations and reads of them again; nobody's id is among it. */
	@Test
	void oldConfirmations_enumsAndFields() throws IOException {
		List<String> senders = new ArrayList<>(names(LeadSender.values()));
		senders.add("NOT_ASKED");
		for (String name : List.of("OldConfirmationAnswerRequest", "PaperCheckAccountAnswer")) {
			JsonNode answer = schema(name);
			assertEquals(names(OldConfirmationReply.values()), values(answer.path("answer")), name);
			assertEquals(names(ConfirmationHolder.values()), values(answer.path("confirmedBy")), name);
			assertEquals(names(CheckMethod.values()), values(answer.path("method")), name);
			assertEquals(names(CheckNumber.values()), values(answer.path("numbersUsed").path("items")), name);
			assertEquals(senders, values(answer.path("leadSentBy")), name);
		}
		Set<String> fields = new TreeSet<>();
		schema("PaperCheckAccountConfirmations").properties().forEach(field -> fields.add(field.getKey()));
		assertEquals(Set.of("questionVersion", "canStop", "endable", "managerChecked", "callAfter", "lastTriedInVain", "total",
				"answers"), fields);
	}

	/** The checker's screen says why the lead's phone may not be called, so it needs every reason, in the order of the policy. */
	@Test
	void leadPhoneReason_sameAsTheEnum() throws IOException {
		assertEquals(names(LeadPhoneReason.values()), values(schema("PaperCheckContext").path("leadPhoneReason")));
		assertEquals(names(LeadPhoneReason.values()), values(schema("PaperCheckRecheck").path("leadPhoneReason")));
	}

	/** What each operation of the check can answer beside 200, by status. */
	private static void assertCodes(JsonNode responses, String status, String... codes) {
		String description = responses.path(status).path("description").asString();
		for (String code : codes) {
			assertTrue(description.contains(code), code + " in: " + description);
		}
	}

	@Test
	void landlordErrors_onTheirOperations() throws IOException {
		JsonNode paths = contract().path("paths");
		JsonNode evidence = paths.path(LANDLORD + "-evidence").path("put").path("responses");
		JsonNode read = paths.path(LANDLORD).path("get").path("responses");

		assertTrue(evidence.path("400").path("description").asString().contains("LANDLORD_CONTACT_NOT_ACCEPTED"));
		for (String code : List.of("OWNER_PATH_CLOSED", "LANDLORD_ALREADY_CHECKED", "LANDLORD_NOT_OF_RESULT",
				"CONCURRENT_MODIFICATION")) {
			assertTrue(evidence.path("409").path("description").asString().contains(code), code);
		}
		assertTrue(evidence.path("429").path("description").asString().contains("LANDLORD_EVIDENCE_LIMIT"));
		String intake = LANDLORD.substring(0, LANDLORD.lastIndexOf("/"));
		JsonNode context = paths.path(intake + "/paper-check-context").path("get").path("responses");
		JsonNode accept = paths.path(intake + "/paper-check").path("post").path("responses");
		JsonNode refuse = paths.path(intake + "/paper-check/refusal").path("post").path("responses");
		JsonNode cancel = paths.path(intake + "/paper-check/cancellation").path("post").path("responses");
		JsonNode answer = paths.path(intake + "/paper-check/old-confirmations").path("post").path("responses");
		for (JsonNode responses : List.of(evidence, read, context, accept, refuse, cancel, answer)) {
			for (String status : List.of("401", "403", "404")) {
				assertEquals("#/components/schemas/ErrorResponse",
						responses.path(status).path("content").path("*/*").path("schema").path("$ref").asString(), status);
			}
		}
		for (JsonNode responses : List.of(context, accept, refuse, cancel, answer)) {
			assertCodes(responses, "403", "OWNER_CHECK_NOT_ALLOWED");
			assertCodes(responses, "409", "OWNER_PATH_CLOSED", "INTAKE_STATE");
		}
		assertCodes(accept, "400", "VALIDATION_FAILED", "PAPER_CHECK_INCOMPLETE", "LANDLORD_CONTACT_NOT_ACCEPTED");
		assertCodes(accept, "409", "INTAKE_GATE_FAILED", "LANDLORD_PHONE_DIFFERS", "LANDLORD_RECHECK_PENDING",
				"CONCURRENT_MODIFICATION");
		assertCodes(refuse, "400", "VALIDATION_FAILED", "PAPER_CHECK_INCOMPLETE");
		assertCodes(refuse, "409", "CONCURRENT_MODIFICATION");
		assertCodes(cancel, "400", "VALIDATION_FAILED");
		assertCodes(cancel, "403", "CASE_NOT_ALLOWED");
		assertCodes(cancel, "409", "CONCURRENT_MODIFICATION");
		assertCodes(answer, "400", "VALIDATION_FAILED", "PAPER_CHECK_INCOMPLETE");
		assertCodes(answer, "403", "CASE_NOT_ALLOWED");
		assertCodes(answer, "409", "CONCURRENT_MODIFICATION");
		JsonNode correct = paths.path(LANDLORD + "-evidence/corrections").path("post").path("responses");
		assertCodes(correct, "400", "VALIDATION_FAILED");
		assertCodes(correct, "409", "INTAKE_STATE", "INTAKE_GATE_FAILED", "CONCURRENT_MODIFICATION", "LANDLORD_RECHECK_PENDING");
		JsonNode change = paths.path(LANDLORD + "/contact").path("put").path("responses");
		assertCodes(change, "400", "VALIDATION_FAILED", "LANDLORD_CONTACT_NOT_ACCEPTED", "LANDLORD_UNCHANGED");
		assertCodes(change, "409", "CONCURRENT_MODIFICATION", "AFFECTED_PROPERTIES_CHANGED", "LANDLORD_NUMBER_TAKEN",
				"LANDLORD_DEAD_END");
		assertCodes(change, "429", "LANDLORD_EVIDENCE_LIMIT");
		JsonNode release = paths.path(LANDLORD + "/phone-release").path("post").path("responses");
		assertCodes(release, "400", "VALIDATION_FAILED", "LANDLORD_UNCHANGED");
		assertCodes(release, "409", "CONCURRENT_MODIFICATION", "AFFECTED_PROPERTIES_CHANGED", "LANDLORD_DEAD_END");
		assertCodes(release, "429", "LANDLORD_EVIDENCE_LIMIT");
		JsonNode restoration = paths.path(LANDLORD + "/lead-phone-restoration").path("post").path("responses");
		assertCodes(restoration, "400", "VALIDATION_FAILED");
		assertCodes(restoration, "403", "OWNER_CHECK_NOT_ALLOWED");
		assertCodes(restoration, "409", "CONCURRENT_MODIFICATION", "LANDLORD_RECHECK_STATE");
		JsonNode recheck = paths.path(LANDLORD + "/contact-check").path("post").path("responses");
		assertCodes(recheck, "400", "VALIDATION_FAILED", "PAPER_CHECK_INCOMPLETE", "LANDLORD_CONTACT_NOT_ACCEPTED");
		assertCodes(recheck, "403", "OWNER_CHECK_NOT_ALLOWED");
		assertCodes(recheck, "409", "CONCURRENT_MODIFICATION", "LANDLORD_RECHECK_STATE");
		for (JsonNode account : List.of(paths.path(intake + "/owner-confirmation").path("post"),
				paths.path(intake + "/owner-check-context").path("get"), paths.path(intake + "/owner-check/start").path("post"),
				paths.path(intake + "/owner-check/refusal").path("post"))) {
			assertTrue(account.path("responses").path("409").path("description").asString().contains("OWNER_PATH_CLOSED"),
					account.path("operationId").asString());
		}
	}

	/** What a withdrawal sends and what is read about earlier ones, with each value in the order of its enum. */
	@Test
	void withdrawal_enumsAndNullsListed() throws IOException {
		JsonNode request = schema("LandlordWithdrawalRequest");
		assertEquals(names(WithdrawalScope.values()), values(request.path("scope")));
		assertEquals(names(WithdrawalScope.values()), values(schema("LandlordWithdrawalsView").path("scopes").path("items")));
		for (JsonNode said : List.of(request, schema("LandlordStopEntry"))) {
			assertEquals(names(WithdrawalChannel.values()), values(said.path("channel")));
			assertEquals(names(WithdrawalInformant.values()), values(said.path("informant")));
		}
		for (JsonNode sometimes : List.of(schema("LandlordWithdrawalsView").path("landlord"),
				schema("LandlordWithdrawalsView").path("withdrawals"))) {
			assertTrue(sometimes.path("anyOf").toString().contains("{\"type\":\"null\"}"), sometimes.toString());
		}
		JsonNode returned = schema("PaperCheckContext").path("returnAfterWithdrawal").path("anyOf");
		assertEquals("#/components/schemas/PaperCheckReturn", returned.path(0).path("$ref").asString());
		assertEquals("null", returned.path(1).path("type").asString(), "who only rechecks a contact reads nothing of the check");
		assertEquals("boolean", schema("IntakeBlockView").path("takesEvidence").path("type").asString());
	}

	/** A preview goes on after another lead stopped the home, and says so. */
	@Test
	void preview_landlordStates_listed() throws IOException {
		assertEquals(List.of("CHECKED", "PROPERTY_PAUSED"), values(schema("IntakePreviewLandlord").path("state")));
	}

	@Test
	void withdrawalErrors_onTheirOperations() throws IOException {
		String intake = LANDLORD.substring(0, LANDLORD.lastIndexOf("/"));
		JsonNode withdrawals = contract().path("paths").path(intake + "/landlord-withdrawals");
		JsonNode read = withdrawals.path("get").path("responses");
		JsonNode command = withdrawals.path("post").path("responses");

		for (JsonNode responses : List.of(read, command)) {
			assertCodes(responses, "403", "INTAKE_NOT_ASSIGNEE");
			assertCodes(responses, "409", "NOTHING_TO_WITHDRAW");
			for (String status : List.of("400", "401", "403", "404", "409")) {
				assertEquals("#/components/schemas/ErrorResponse",
						responses.path(status).path("content").path("*/*").path("schema").path("$ref").asString(), status);
			}
		}
		assertCodes(command, "400", "VALIDATION_FAILED");
		assertCodes(command, "403", "OWNER_CHECK_NOT_ALLOWED");
		assertCodes(command, "409", "CONCURRENT_MODIFICATION", "AFFECTED_PROPERTIES_CHANGED");
		assertCodes(contract().path("paths").path(intake + "/paper-check").path("post").path("responses"), "409",
				"LANDLORD_AGREEMENT_OPEN");
	}

	private static final String CASE = "/api/v1/staff/inventory-cases/{caseId}";

	private static List<String> required(String name) throws IOException {
		List<String> required = new ArrayList<>();
		contract().path("components").path("schemas").path(name).path("required").forEach(field -> required.add(field.asString()));
		return required;
	}

	/** Both lists are always there, empty when there is nothing to show, and every entry has all of its fields (SP-7). */
	@Test
	void case_surveyedPlacesAndEarlierRulings_requiredLists() throws IOException {
		JsonNode candidate = schema("InventoryCaseCandidate");
		assertTrue(required("InventoryCaseCandidate").containsAll(List.of("surveyedPlaces", "earlierRulings")));
		assertEquals("#/components/schemas/InventoryCaseSurveyedPlace",
				candidate.path("surveyedPlaces").path("items").path("$ref").asString());
		assertEquals("#/components/schemas/InventoryCaseEarlierRuling",
				candidate.path("earlierRulings").path("items").path("$ref").asString());
		assertEquals("The places at which completed links to this home were surveyed, by intake id; empty when there is none or the"
				+ " candidate is an intake.", candidate.path("surveyedPlaces").path("description").asString());
		assertEquals("The other decisions made before this one on this intake and this home, or on this intake and one that"
				+ " completed on this home, the oldest first.", candidate.path("earlierRulings").path("description").asString());

		assertEquals(Set.of("leadCode", "addressText", "codes", "atIntakePlace", "markedWrongAsset", "surveyCurrent", "ruledOut"),
				Set.copyOf(required("InventoryCaseSurveyedPlace")));
		assertEquals(Set.of("caseId", "signal", "outcome", "decidedAt"), Set.copyOf(required("InventoryCaseEarlierRuling")));
		assertEquals(names(CaseSignal.values()), values(schema("InventoryCaseEarlierRuling").path("signal")));
		assertEquals(names(CaseOutcome.values()), values(schema("InventoryCaseEarlierRuling").path("outcome")));
		assertEquals("Whether the lead still stands on this survey. When false, the survey cannot be marked any more. True does not say"
				+ " that it can be: a closed lead takes no mark.",
				schema("InventoryCaseSurveyedPlace").path("surveyCurrent").path("description").asString());
	}

	/** What the pages of a case label, in the order of the enums; who the owners are can always be missing. */
	@Test
	void caseAnswer_enumsListed() throws IOException {
		assertEquals(names(OwnerAnswer.values()), values(schema("CaseOwnerAnswerRequest").path("answer")));
		assertEquals(names(OwnerAnswer.values()), values(schema("CaseDecisionRequest").path("ownerAnswer")));
		assertEquals(names(OwnerAnswer.values()), values(schema("InventoryCaseOwnerAnswer").path("answer")));
		assertEquals(List.of("ACCOUNT", "PAPER"), values(schema("InventoryCaseOwner").path("kind")));
		assertEquals(names(PaperDocumentType.values()), values(schema("InventoryCaseOwner").path("documentType")));
		for (JsonNode owner : List.of(schema("InventoryCaseOwnerSide").path("owner"), schema("InventoryCaseOwnerAnswer").path("owner"),
				schema("InventoryCaseOwnerAnswer").path("otherOwner"))) {
			assertTrue(owner.path("anyOf").toString().contains("{\"type\":\"null\"}"), owner.toString());
		}
		JsonNode status = contract().path("paths").path("/api/v1/staff/inventory-cases").path("get").path("parameters");
		assertTrue(status.toString().contains("ANSWER_DUE"), status.toString());
	}

	@Test
	void caseErrors_onTheirOperations() throws IOException {
		JsonNode paths = contract().path("paths");
		JsonNode decision = paths.path(CASE + "/decision").path("post").path("responses");
		JsonNode answer = paths.path(CASE + "/owner-answers").path("post").path("responses");

		assertCodes(decision, "400", "VALIDATION_FAILED", "OWNER_ANSWER_REQUIRED", "ownerAnswer");
		assertCodes(decision, "409", "CONCURRENT_MODIFICATION", "INTAKE_STATE", "case.<id>");
		assertCodes(answer, "400", "VALIDATION_FAILED");
		assertCodes(answer, "409", "CONCURRENT_MODIFICATION", "INTAKE_STATE");
		for (JsonNode responses : List.of(decision, answer)) {
			assertCodes(responses, "403", "CASE_NOT_ALLOWED");
			assertCodes(responses, "503", "CHANGE_IN_PROGRESS");
			assertFalse(responses.path("503").path("headers").path("Retry-After").isMissingNode());
			for (String status : List.of("400", "401", "403", "404", "409", "503")) {
				assertEquals("#/components/schemas/ErrorResponse",
						responses.path(status).path("content").path("*/*").path("schema").path("$ref").asString(), status);
			}
		}
	}

	/** The list alone has a request limit, so it alone can answer 429, with the seconds to wait. */
	@Test
	void caseList_rateLimited_documented() throws IOException {
		JsonNode paths = contract().path("paths");
		JsonNode responses = paths.path("/api/v1/staff/inventory-cases").path("get").path("responses");

		assertCodes(responses, "429", "RATE_LIMITED");
		assertEquals("#/components/schemas/ErrorResponse",
				responses.path("429").path("content").path("*/*").path("schema").path("$ref").asString());
		assertEquals("integer", responses.path("429").path("headers").path("Retry-After").path("schema").path("type").asString());
		assertTrue(paths.path(CASE).path("get").path("responses").path("429").isMissingNode());
	}

	/** Every body can fail to be read, and its answer then has a code of its own. */
	@Test
	void bodies_unreadable_isDocumented() throws IOException {
		int bodies = 0;
		for (Map.Entry<String, JsonNode> path : contract().path("paths").properties()) {
			if (!path.getKey().contains("/inventory-") && !path.getKey().contains("/property-confirmations")) {
				continue;
			}
			for (Map.Entry<String, JsonNode> operation : path.getValue().properties()) {
				if (operation.getValue().path("requestBody").isMissingNode()) {
					continue;
				}
				bodies++;
				String refusal = operation.getValue().path("responses").path("400").path("description").asString("");
				assertTrue(refusal.contains("MALFORMED_REQUEST"), operation.getKey() + " " + path.getKey() + ": " + refusal);
			}
		}
		assertEquals(28, bodies);
	}

	/** An example of a person is the invented number, or none. */
	@Test
	void landlordExamples_areInvented() throws IOException {
		for (String name : LANDLORD_SCHEMAS) {
			JsonNode fields = schema(name);
			for (String field : List.of("phone", "fullName")) {
				String example = fields.path(field).path("example").asString("");
				assertTrue(example.isEmpty() || field.equals("phone") && example.equals("+84900000000"), name + " " + field);
			}
		}
		assertEquals("+84900000000", schema("LandlordEvidenceRequest").path("phone").path("example").asString());
	}
}
