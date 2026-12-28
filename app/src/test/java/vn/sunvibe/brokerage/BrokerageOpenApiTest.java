package vn.sunvibe.brokerage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The brokerage agreement eligibility operation in the contract (E05-S1 spec 4, S1-D11, EL-13): its own explicit and
 * unique operationId, its tag, its answers and its two schemas with their enums and the nullable unit code. Read from
 * {@code /v3/api-docs} on the H2 test profile as {@code SurveyOpenApiTest} does, so no database is needed.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BrokerageOpenApiTest {

	private static final String PATH = "/api/v1/staff/owner-leads/{leadId}/brokerage-eligibility";
	private static final String OPERATION_ID = "getBrokerageEligibility";

	@Value("${local.server.port}")
	private int port;

	private JsonNode contract;

	@BeforeAll
	void readContract() throws Exception {
		try (HttpClient http = HttpClient.newHttpClient()) {
			HttpResponse<String> response = http.send(
					HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v3/api-docs")).GET().build(),
					HttpResponse.BodyHandlers.ofString());
			assertEquals(200, response.statusCode(), "status " + response.statusCode());
			contract = JsonMapper.builder().build().readTree(response.body());
		}
	}

	@Test
	void openApi_eligibilityOperation_idTagAndAnswers() {
		JsonNode path = contract.path("paths").path(PATH);
		assertEquals(List.of("get"), names(path));
		JsonNode get = path.path("get");
		assertEquals(OPERATION_ID, get.path("operationId").asString());
		assertEquals("[\"Brokerage agreement\"]", get.path("tags").toString());

		List<String> withTheId = new ArrayList<>();
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			if (OPERATION_ID.equals(operation.getValue().path("operationId").asString())) {
				withTheId.add(operation.getKey() + " " + entry.getKey());
			}
		}));
		assertEquals(List.of("get " + PATH), withTheId);

		JsonNode responses = get.path("responses");
		assertEquals(List.of("200", "401", "403", "404"), names(responses).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageEligibility", schemaRef(responses.path("200")));
		for (String status : List.of("401", "403", "404")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(responses.path(status)), status);
		}
	}

	@Test
	void openApi_eligibilitySchemas_enumsAndNullableCode() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode eligibility = schemas.path("BrokerageEligibility").path("properties");
		assertEquals("[\"NONE\",\"USABLE\",\"SUSPENDED\",\"ENDED\"]", eligibility.path("basisState").path("enum").toString());
		assertEquals("boolean", eligibility.path("viewerIsAssignedSale").path("type").asString());
		assertEquals("#/components/schemas/BrokerageEligibilityUnit",
				eligibility.path("units").path("items").path("$ref").asString());

		JsonNode unit = schemas.path("BrokerageEligibilityUnit").path("properties");
		assertEquals("[\"string\",\"null\"]", unit.path("unitCode").path("type").toString());
		assertEquals("string", unit.path("unitId").path("type").asString());
		assertEquals("boolean", unit.path("eligible").path("type").asString());
		assertEquals("[\"BASIS\",\"PROPERTY\",\"UNIT\",\"OWNER\"]",
				unit.path("reasonGroups").path("items").path("enum").toString());
		assertTrue(unit.path("reasonGroups").path("description").asString().contains("No group names a lead."),
				unit.toString());
	}

	/** E05-S2 spec 4, S2-D1, AD-12: two operations, each with its explicit and unique operationId, tag and answers. */
	@Test
	void openApi_agreementOperations_idsTagsAndAnswers() {
		JsonNode collection = contract.path("paths").path("/api/v1/staff/brokerage-agreements");
		JsonNode item = contract.path("paths").path("/api/v1/staff/brokerage-agreements/{agreementId}");
		assertEquals(List.of("get", "post"), names(collection).stream().sorted().toList());
		assertEquals(List.of("get"), names(item));
		JsonNode post = collection.path("post");
		JsonNode get = item.path("get");
		assertEquals("createBrokerageAgreement", post.path("operationId").asString());
		assertEquals("getBrokerageAgreement", get.path("operationId").asString());
		assertEquals("[\"Brokerage agreement\"]", post.path("tags").toString());
		assertEquals("[\"Brokerage agreement\"]", get.path("tags").toString());
		for (String operationId : List.of("createBrokerageAgreement", "getBrokerageAgreement")) {
			List<String> withTheId = new ArrayList<>();
			contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
				if (operationId.equals(operation.getValue().path("operationId").asString())) {
					withTheId.add(operation.getKey() + " " + entry.getKey());
				}
			}));
			assertEquals(1, withTheId.size(), operationId + " " + withTheId);
		}

		JsonNode created = post.path("responses");
		assertEquals(List.of("201", "400", "401", "403", "404", "409", "413", "503"), names(created).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageAgreementCreated", schemaRef(created.path("201")));
		for (String status : List.of("400", "401", "403", "404", "409", "413", "503")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(created.path(status)), status);
		}
		JsonNode read = get.path("responses");
		assertEquals(List.of("200", "401", "403", "404"), names(read).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageAgreementDetail", schemaRef(read.path("200")));
		for (String status : List.of("401", "403", "404")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(read.path(status)), status);
		}
	}

	/** E05-S2 spec 4, S2-D4, S2-D5, AD-12: the whole BR-5 vocabulary, the one type, calendar dates, the nullable code. */
	@Test
	void openApi_agreementSchemas_enumsDatesAndNullableCode() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode detail = schemas.path("BrokerageAgreementDetail").path("properties");
		assertEquals("[\"DRAFTING\",\"AWAITING_CONFIRMATION\",\"ACTIVE\",\"SUSPENDED\",\"EXPIRED\",\"TERMINATED\",\"CANCELLED\"]",
				detail.path("status").path("enum").toString());
		assertEquals("[\"LONG_TERM_RENT\"]", detail.path("transactionType").path("enum").toString());
		assertEquals("[\"string\",\"null\"]", detail.path("unitCode").path("type").toString());
		assertEquals("#/components/schemas/BrokerageAgreementVersion",
				detail.path("versions").path("items").path("$ref").asString());

		JsonNode version = schemas.path("BrokerageAgreementVersion").path("properties");
		assertEquals("[\"DRAFT\",\"AWAITING_OWNER\",\"OWNER_CONFIRMED\",\"ACTIVATED\",\"EFFECTIVE\",\"SUPERSEDED\","
				+ "\"OWNER_REJECTED\",\"LAPSED\",\"ACTIVATION_REFUSED\",\"CANCELLED\"]", version.path("status").path("enum").toString());
		assertEquals("date", version.path("startDate").path("format").asString());
		assertEquals("date", version.path("endDate").path("format").asString());

		JsonNode request = schemas.path("BrokerageAgreementCreateRequest");
		assertEquals("[\"LONG_TERM_RENT\"]", request.path("properties").path("transactionType").path("enum").toString());
		assertEquals("date", request.path("properties").path("startDate").path("format").asString());
		assertEquals("date", request.path("properties").path("endDate").path("format").asString());
		List<String> required = new ArrayList<>();
		request.path("required").forEach(field -> required.add(field.asString()));
		assertEquals(List.of("endDate", "leadId", "startDate", "transactionType", "unitId"),
				required.stream().sorted().toList());
		assertEquals(List.of("agreementId"), names(schemas.path("BrokerageAgreementCreated").path("properties")));
	}

	/** E05-S2 spec S2-D11, AD-12: the unit of the eligibility answer says when it has an agreement in progress. */
	@Test
	void openApi_eligibilityUnit_agreementFields() {
		JsonNode unit = contract.path("components").path("schemas").path("BrokerageEligibilityUnit").path("properties");
		assertEquals("boolean", unit.path("unfinishedAgreement").path("type").asString(), unit.toString());
		assertEquals("[\"string\",\"null\"]", unit.path("agreementId").path("type").toString(), unit.toString());
	}

	// ==================== E05-S3 (ED-14) ====================

	/** E05-S3 spec 4, S3-D1: the draft write and the survey reference, each with its explicit unique operationId. */
	@Test
	void openApi_draftAndSurveyTermsOperations_idsTagAndAnswers() {
		JsonNode draft = contract.path("paths").path("/api/v1/staff/brokerage-agreements/{agreementId}/draft");
		JsonNode surveyTerms = contract.path("paths").path("/api/v1/staff/brokerage-agreements/{agreementId}/survey-terms");
		assertEquals(List.of("post", "put"), names(draft).stream().sorted().toList());
		assertEquals(List.of("get"), names(surveyTerms));
		JsonNode put = draft.path("put");
		JsonNode get = surveyTerms.path("get");
		assertEquals("updateBrokerageAgreementDraft", put.path("operationId").asString());
		assertEquals("getBrokerageAgreementSurveyTerms", get.path("operationId").asString());
		assertEquals("[\"Brokerage agreement\"]", put.path("tags").toString());
		assertEquals("[\"Brokerage agreement\"]", get.path("tags").toString());
		for (String operationId : List.of("updateBrokerageAgreementDraft", "getBrokerageAgreementSurveyTerms")) {
			List<String> withTheId = new ArrayList<>();
			contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
				if (operationId.equals(operation.getValue().path("operationId").asString())) {
					withTheId.add(operation.getKey() + " " + entry.getKey());
				}
			}));
			assertEquals(1, withTheId.size(), operationId + " " + withTheId);
		}
		assertEquals("#/components/schemas/BrokerageAgreementDraftRequest",
				put.path("requestBody").path("content").path("application/json").path("schema").path("$ref").asString());

		JsonNode written = put.path("responses");
		assertEquals(List.of("204", "400", "401", "403", "404", "409", "413", "500", "503"), names(written).stream().sorted().toList());
		assertTrue(written.path("204").path("content").isMissingNode(), written.path("204").toString());
		for (String status : List.of("400", "401", "403", "404", "409", "413", "500", "503")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(written.path(status)), status);
		}
		for (String code : List.of("AGREEMENT_NOT_DRAFT", "AGREEMENT_NOT_ELIGIBLE", "CONCURRENT_MODIFICATION")) {
			assertTrue(written.path("409").path("description").asString().contains(code), code);
		}
		JsonNode read = get.path("responses");
		assertEquals(List.of("200", "401", "403", "404", "409", "500"), names(read).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageAgreementSurveyTerms", schemaRef(read.path("200")));
		for (String status : List.of("401", "403", "404", "409", "500")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(read.path(status)), status);
		}
	}

	/** E05-S3 spec 4, S3-D8: every new schema's closed values, nullable parts and bounds. */
	@Test
	void openApi_termsSchemas_enumsBoundsAndNullables() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode request = schemas.path("BrokerageAgreementDraftRequest").path("properties");
		assertEquals("[\"LONG_TERM_RENT\"]", request.path("transactionType").path("enum").toString());
		assertEquals(0, request.path("expectedDataVersion").path("minimum").asInt());
		assertEquals("int64", request.path("expectedDataVersion").path("format").asString());
		assertEquals("[\"boolean\",\"null\"]", request.path("photoConsent").path("type").toString());
		assertEquals("boolean", request.path("exteriorPhotoConsent").path("type").asString());
		List<String> required = new ArrayList<>();
		schemas.path("BrokerageAgreementDraftRequest").path("required").forEach(field -> required.add(field.asString()));
		assertEquals(List.of("endDate", "expectedDataVersion", "exteriorPhotoConsent", "startDate", "terms",
				"transactionType"), required.stream().sorted().toList());

		JsonNode termsInput = schemas.path("BrokerageAgreementTermsInput").path("properties");
		assertEquals(20, termsInput.path("mandatoryFees").path("maxItems").asInt());
		assertEquals("[\"array\",\"null\"]", termsInput.path("mandatoryFees").path("type").toString());
		assertEquals(120, termsInput.path("minimumTermMonths").path("maximum").asInt());
		assertEquals(12, termsInput.path("paymentPeriodMonths").path("maximum").asInt());
		JsonNode rentInput = schemas.path("BrokerageAgreementRentInput").path("properties");
		assertEquals(999_999_999_999_999L, rentInput.path("amount").path("maximum").asLong());
		assertEquals(1, rentInput.path("amount").path("minimum").asInt());
		assertEquals("[\"VND\"]", rentInput.path("currency").path("enum").toString());
		assertEquals("[\"MONTH\"]", rentInput.path("unit").path("enum").toString());
		assertEquals("[\"MONTHS\",\"AMOUNT\"]",
				schemas.path("BrokerageAgreementDepositInput").path("properties").path("basis").path("enum").toString());
		JsonNode feeInput = schemas.path("BrokerageAgreementFeeInput").path("properties");
		assertEquals(100, feeInput.path("name").path("maxLength").asInt());
		assertEquals("[\"AMOUNT\",\"INCLUDED\",\"PROVIDER_TARIFF\"]", feeInput.path("basis").path("enum").toString());

		JsonNode terms = schemas.path("BrokerageAgreementTerms").path("properties");
		for (String part : List.of("minimumTermMonths", "paymentPeriodMonths")) {
			assertEquals("[\"integer\",\"null\"]", terms.path(part).path("type").toString(), part);
		}
		assertEquals("[\"array\",\"null\"]", terms.path("mandatoryFees").path("type").toString());
		assertEquals("#/components/schemas/BrokerageAgreementFee",
				terms.path("mandatoryFees").path("items").path("$ref").asString());
		JsonNode rent = schemas.path("BrokerageAgreementRent").path("properties");
		assertEquals("int64", rent.path("amount").path("format").asString());
		assertEquals("[\"VND\"]", rent.path("currency").path("enum").toString());
		assertEquals("[\"MONTH\"]", rent.path("unit").path("enum").toString());
		JsonNode deposit = schemas.path("BrokerageAgreementDeposit").path("properties");
		assertEquals("[\"MONTHS\",\"AMOUNT\"]", deposit.path("basis").path("enum").toString());
		for (String part : List.of("months", "amount", "currency")) {
			assertTrue(deposit.path(part).path("type").toString().contains("null"), part);
		}
		JsonNode fee = schemas.path("BrokerageAgreementFee").path("properties");
		assertEquals("[\"AMOUNT\",\"INCLUDED\",\"PROVIDER_TARIFF\"]", fee.path("basis").path("enum").toString());
		assertEquals("[\"PER_MONTH\",\"PER_KWH\",\"PER_M3\",\"PER_PERSON_PER_MONTH\",\"PER_VEHICLE_PER_MONTH\",\"ONE_OFF\",null]",
				fee.path("chargeUnit").path("enum").toString());
		for (String part : List.of("amount", "currency", "chargeUnit")) {
			assertTrue(fee.path(part).path("type").toString().contains("null"), part);
		}
		JsonNode survey = schemas.path("BrokerageAgreementSurveyTerms").path("properties");
		assertEquals("#/components/schemas/BrokerageAgreementTerms", survey.path("terms").path("$ref").asString());
		assertEquals("#/components/schemas/BrokerageAgreementTermSource",
				survey.path("sources").path("items").path("$ref").asString());
		JsonNode source = schemas.path("BrokerageAgreementTermSource").path("properties");
		assertEquals("[\"OBSERVED_ON_SITE\",\"OWNER_STATED\",\"OWNER_FORM\",null]", source.path("source").path("enum").toString());
		assertEquals("date", source.path("date").path("format").asString());
	}

	/** E05-S3 spec S3-D14: the detail's data version and viewer flag, and the content of each version. */
	@Test
	void openApi_detailAndVersion_contentProperties() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode detail = schemas.path("BrokerageAgreementDetail").path("properties");
		assertEquals("integer", detail.path("dataVersion").path("type").asString());
		assertEquals("int64", detail.path("dataVersion").path("format").asString());
		assertEquals("boolean", detail.path("viewerIsAssignedSale").path("type").asString());
		JsonNode version = schemas.path("BrokerageAgreementVersion").path("properties");
		assertEquals("[\"SUNVIBE_CHANNELS\"]", version.path("advertisingScope").path("enum").toString());
		assertEquals("[\"boolean\",\"null\"]", version.path("photoConsent").path("type").toString());
		assertEquals("boolean", version.path("exteriorPhotoConsent").path("type").asString());
		assertEquals("#/components/schemas/BrokerageAgreementTerms", version.path("terms").path("$ref").asString());
	}

	// ==================== E05-S4 (SD-11) ====================

	/** E05-S4 spec S4-D1, 4: the draft request's fee policy is optional and nullable; its required list is unchanged. */
	@Test
	void draftRequest_feePolicy_optionalWithItsSchemas() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode request = schemas.path("BrokerageAgreementDraftRequest");
		assertEquals("[{\"$ref\":\"#/components/schemas/BrokerageAgreementFeePolicyInput\"},{\"type\":\"null\"}]",
				request.path("properties").path("feePolicy").path("anyOf").toString(), request.toString());
		List<String> required = new ArrayList<>();
		request.path("required").forEach(field -> required.add(field.asString()));
		assertEquals(List.of("endDate", "expectedDataVersion", "exteriorPhotoConsent", "startDate", "terms",
				"transactionType"), required.stream().sorted().toList());

		JsonNode policy = schemas.path("BrokerageAgreementFeePolicyInput");
		assertTrue(policy.path("required").isMissingNode(), policy.toString());
		JsonNode policyProperties = policy.path("properties");
		assertEquals(List.of("dueDays", "earlyLeaseEnd", "formula", "protectionDays", "renewal"),
				names(policyProperties).stream().sorted().toList());
		assertNullableRef("BrokerageAgreementFeeFormulaInput", policyProperties.path("formula"));
		assertNullableRef("BrokerageAgreementFeeFormulaInput", policyProperties.path("renewal"));
		assertNullableRef("BrokerageAgreementEarlyLeaseEndInput", policyProperties.path("earlyLeaseEnd"));
		assertBounds(policyProperties.path("dueDays"), 0, 30, true);
		assertBounds(policyProperties.path("protectionDays"), 0, 180, true);

		JsonNode formula = schemas.path("BrokerageAgreementFeeFormulaInput");
		assertEquals("[\"type\"]", formula.path("required").toString());
		JsonNode formulaProperties = formula.path("properties");
		assertEquals("[\"PERCENT_OF_RENT\",\"FIXED_AMOUNT\",\"FREE\",\"NOT_CHARGED\"]",
				formulaProperties.path("type").path("enum").toString());
		assertEquals(20, formulaProperties.path("type").path("maxLength").asInt());
		assertEquals(5, formulaProperties.path("tiers").path("maxItems").asInt());
		assertEquals("[\"array\",\"null\"]", formulaProperties.path("tiers").path("type").toString());
		assertEquals("#/components/schemas/BrokerageAgreementFeeTierInput",
				formulaProperties.path("tiers").path("items").path("$ref").asString());
		assertBounds(formulaProperties.path("amount"), 1, 999_999_999_999_999L, true);
		assertEquals("int64", formulaProperties.path("amount").path("format").asString());
		assertEquals("[\"VND\",null]", formulaProperties.path("currency").path("enum").toString());
		assertEquals(500, formulaProperties.path("freeReason").path("maxLength").asInt());
		assertEquals("[\"string\",\"null\"]", formulaProperties.path("freeReason").path("type").toString());

		JsonNode tier = schemas.path("BrokerageAgreementFeeTierInput");
		assertEquals(List.of("fromMonths", "percent"), requiredOf(tier));
		assertBounds(tier.path("properties").path("fromMonths"), 1, 120, false);
		assertBounds(tier.path("properties").path("percent"), 1, 300, false);

		JsonNode early = schemas.path("BrokerageAgreementEarlyLeaseEndInput");
		assertEquals("[\"type\"]", early.path("required").toString());
		assertEquals("[\"NO_REFUND\",\"PARTIAL_REFUND\"]", early.path("properties").path("type").path("enum").toString());
		assertEquals(20, early.path("properties").path("type").path("maxLength").asInt());
		assertBounds(early.path("properties").path("refundPercent"), 1, 100, true);
		assertBounds(early.path("properties").path("withinMonths"), 1, 12, true);
	}

	/** E05-S4 spec S4-D10, SD-11: the version's fee policy and sending time, in no required list. */
	@Test
	void version_feePolicyAndSentAt_notRequired() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode version = schemas.path("BrokerageAgreementVersion");
		assertTrue(version.path("required").isMissingNode(), version.toString());
		assertEquals("#/components/schemas/BrokerageAgreementFeePolicy",
				version.path("properties").path("feePolicy").path("$ref").asString(), version.toString());
		assertEquals("[\"string\",\"null\"]", version.path("properties").path("sentAt").path("type").toString());
		assertEquals("date-time", version.path("properties").path("sentAt").path("format").asString());
		for (String name : List.of("BrokerageAgreementFeePolicy", "BrokerageAgreementFeeFormula",
				"BrokerageAgreementFeeTier", "BrokerageAgreementEarlyLeaseEnd")) {
			assertTrue(schemas.path(name).path("required").isMissingNode(), name + " " + schemas.path(name));
		}

		JsonNode policy = schemas.path("BrokerageAgreementFeePolicy").path("properties");
		assertEquals(List.of("chargedWhen", "dueDays", "earlyLeaseEnd", "formula", "payer", "protectionDays", "renewal"),
				names(policy).stream().sorted().toList());
		assertEquals("[\"OWNER\"]", policy.path("payer").path("enum").toString());
		assertEquals("string", policy.path("payer").path("type").asString());
		assertEquals("[\"LEASE_SIGNED\"]", policy.path("chargedWhen").path("enum").toString());
		assertNullableRef("BrokerageAgreementFeeFormula", policy.path("formula"));
		assertNullableRef("BrokerageAgreementFeeFormula", policy.path("renewal"));
		assertNullableRef("BrokerageAgreementEarlyLeaseEnd", policy.path("earlyLeaseEnd"));
		assertEquals("[\"integer\",\"null\"]", policy.path("dueDays").path("type").toString());
		assertEquals("[\"integer\",\"null\"]", policy.path("protectionDays").path("type").toString());

		JsonNode formula = schemas.path("BrokerageAgreementFeeFormula").path("properties");
		assertEquals("[\"PERCENT_OF_RENT\",\"FIXED_AMOUNT\",\"FREE\",\"NOT_CHARGED\"]",
				formula.path("type").path("enum").toString());
		assertEquals("array", formula.path("tiers").path("type").asString());
		assertEquals("#/components/schemas/BrokerageAgreementFeeTier",
				formula.path("tiers").path("items").path("$ref").asString());
		assertEquals("[\"integer\",\"null\"]", formula.path("amount").path("type").toString());
		assertEquals("int64", formula.path("amount").path("format").asString());
		assertEquals("[\"VND\",null]", formula.path("currency").path("enum").toString());
		assertEquals("[\"string\",\"null\"]", formula.path("freeReason").path("type").toString());
		JsonNode tier = schemas.path("BrokerageAgreementFeeTier").path("properties");
		assertEquals("integer", tier.path("fromMonths").path("type").asString());
		assertEquals("integer", tier.path("percent").path("type").asString());
		JsonNode early = schemas.path("BrokerageAgreementEarlyLeaseEnd").path("properties");
		assertEquals("[\"NO_REFUND\",\"PARTIAL_REFUND\"]", early.path("type").path("enum").toString());
		assertEquals("[\"integer\",\"null\"]", early.path("refundPercent").path("type").toString());
		assertEquals("[\"integer\",\"null\"]", early.path("withinMonths").path("type").toString());
	}

	/** E05-S4 spec S4-D2, S4-D11, SD-11: the submission's operation, its answers and its request schema. */
	@Test
	void submission_operation_asTheContract() {
		String submissionPath = "/api/v1/staff/brokerage-agreements/{agreementId}/draft/submission";
		JsonNode submission = contract.path("paths").path(submissionPath);
		assertEquals(List.of("post"), names(submission));
		JsonNode post = submission.path("post");
		assertEquals("submitBrokerageAgreementDraft", post.path("operationId").asString());
		assertEquals("[\"Brokerage agreement\"]", post.path("tags").toString());
		List<String> withTheId = new ArrayList<>();
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			if ("submitBrokerageAgreementDraft".equals(operation.getValue().path("operationId").asString())) {
				withTheId.add(operation.getKey() + " " + entry.getKey());
			}
		}));
		assertEquals(List.of("post " + submissionPath), withTheId);
		assertEquals("#/components/schemas/BrokerageAgreementDraftSubmissionRequest",
				post.path("requestBody").path("content").path("application/json").path("schema").path("$ref").asString());

		JsonNode responses = post.path("responses");
		assertEquals(List.of("204", "400", "401", "403", "404", "409", "413", "500", "503"),
				names(responses).stream().sorted().toList());
		assertTrue(responses.path("204").path("content").isMissingNode(), responses.path("204").toString());
		for (String status : List.of("400", "401", "403", "404", "409", "413", "500", "503")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(responses.path(status)), status);
		}
		for (String code : List.of("AGREEMENT_NOT_DRAFT", "CONCURRENT_MODIFICATION", "AGREEMENT_VERSION_INCOMPLETE",
				"AGREEMENT_NOT_ELIGIBLE", "AGREEMENT_SENDING_NOT_AVAILABLE")) {
			assertTrue(responses.path("409").path("description").asString().contains(code), code);
		}

		JsonNode request = contract.path("components").path("schemas").path("BrokerageAgreementDraftSubmissionRequest");
		assertEquals(List.of("expectedDataVersion"), names(request.path("properties")));
		assertEquals("[\"expectedDataVersion\"]", request.path("required").toString());
		assertEquals("int64", request.path("properties").path("expectedDataVersion").path("format").asString());
		assertEquals(0, request.path("properties").path("expectedDataVersion").path("minimum").asInt());

		// the export orders the paths by key (OpenApiExportTest: springdoc.writer-with-order-by-keys)
		List<String> paths = names(contract.path("paths")).stream().sorted().toList();
		int draft = paths.indexOf("/api/v1/staff/brokerage-agreements/{agreementId}/draft");
		int surveyTerms = paths.indexOf("/api/v1/staff/brokerage-agreements/{agreementId}/survey-terms");
		assertEquals(draft + 1, paths.indexOf(submissionPath), paths.toString());
		assertTrue(paths.indexOf(submissionPath) < surveyTerms, paths.toString());
	}

	// ==================== E05-S5 (SD-2) ====================

	/** E05-S5 spec 4, S5-D15, SD-2: the owner's three operations, their ids, tag, security and answers. */
	@Test
	void openApi_ownerOperations_idsTagSecurityAndAnswers() {
		Map<String, List<String>> answers = Map.of(
				"get /api/v1/me/brokerage-agreements listMyBrokerageAgreements", List.of("200", "401", "403", "404", "500"),
				"post /api/v1/me/brokerage-agreements/confirmations confirmMyBrokerageAgreementVersions",
				List.of("204", "400", "401", "403", "404", "409", "413", "423", "429", "500", "503"),
				"post /api/v1/me/brokerage-agreements/{agreementId}/rejection rejectMyBrokerageAgreementVersion",
				List.of("204", "400", "401", "403", "404", "409", "413", "429", "500", "503"));
		for (Map.Entry<String, List<String>> expected : answers.entrySet()) {
			String[] parts = expected.getKey().split(" ");
			JsonNode path = contract.path("paths").path(parts[1]);
			assertEquals(List.of(parts[0]), names(path), parts[1]);
			JsonNode operation = path.path(parts[0]);
			assertEquals(parts[2], operation.path("operationId").asString());
			assertEquals("[\"Brokerage agreement\"]", operation.path("tags").toString());
			assertEquals("[{\"bearerAuth\":[]}]", operation.path("security").toString(), parts[2]);
			List<String> withTheId = new ArrayList<>();
			contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(each -> {
				if (parts[2].equals(each.getValue().path("operationId").asString())) {
					withTheId.add(each.getKey() + " " + entry.getKey());
				}
			}));
			assertEquals(List.of(parts[0] + " " + parts[1]), withTheId);
			JsonNode responses = operation.path("responses");
			assertEquals(expected.getValue(), names(responses).stream().sorted().toList(), parts[2]);
			for (String status : expected.getValue()) {
				if (status.startsWith("2")) {
					continue;
				}
				assertEquals("#/components/schemas/ErrorResponse", schemaRef(responses.path(status)), parts[2] + status);
			}
			assertEquals("No valid access token (security chain)", responses.path("401").path("description").asString());
			assertEquals("Access denied (security chain)", responses.path("403").path("description").asString());
		}
		JsonNode list = contract.path("paths").path("/api/v1/me/brokerage-agreements").path("get").path("responses");
		assertEquals("#/components/schemas/BrokerageAgreementOwnerList", schemaRef(list.path("200")));
		JsonNode confirm = contract.path("paths").path("/api/v1/me/brokerage-agreements/confirmations").path("post");
		assertTrue(confirm.path("responses").path("204").path("content").isMissingNode());
		assertEquals("#/components/schemas/BrokerageAgreementConfirmationRequest", confirm.path("requestBody")
				.path("content").path("application/json").path("schema").path("$ref").asString());
		for (String code : List.of("AGREEMENT_STATEMENT_OUTDATED", "AGREEMENT_NOT_AWAITING_OWNER", "AGREEMENT_NOT_ELIGIBLE",
				"CONCURRENT_MODIFICATION")) {
			assertTrue(confirm.path("responses").path("409").path("description").asString().contains(code), code);
		}
		assertTrue(confirm.path("responses").path("423").path("description").asString().contains("ACCOUNT_LOCKED"));
		JsonNode reject = contract.path("paths").path("/api/v1/me/brokerage-agreements/{agreementId}/rejection")
				.path("post");
		assertEquals("#/components/schemas/BrokerageAgreementRejectionRequest", reject.path("requestBody")
				.path("content").path("application/json").path("schema").path("$ref").asString());
		assertTrue(reject.path("responses").path("409").path("description").asString()
				.contains("AGREEMENT_NOT_AWAITING_OWNER"));
	}

	/** E05-S5 spec 4, S5-D13, SD-2: every nullable declared, the closed values listed, the password write-only. */
	@Test
	void openApi_ownerSchemas_nullableEnumsAndWriteOnly() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode ownerList = schemas.path("BrokerageAgreementOwnerList").path("properties");
		assertEquals(List.of("items", "more"), names(ownerList).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageAgreementOwnerItem",
				ownerList.path("items").path("items").path("$ref").asString());
		assertEquals("boolean", ownerList.path("more").path("type").asString());

		JsonNode item = schemas.path("BrokerageAgreementOwnerItem").path("properties");
		assertEquals(List.of("agreementId", "statement", "status", "street", "transactionType", "unitCode", "unitLocation",
				"versions", "wardName"), names(item).stream().sorted().toList());
		assertEquals("[\"DRAFTING\",\"AWAITING_CONFIRMATION\",\"ACTIVE\",\"SUSPENDED\",\"EXPIRED\",\"TERMINATED\",\"CANCELLED\"]",
				item.path("status").path("enum").toString());
		assertEquals("[\"LONG_TERM_RENT\"]", item.path("transactionType").path("enum").toString());
		for (String nullable : List.of("unitCode", "unitLocation", "street", "wardName")) {
			assertEquals("[\"string\",\"null\"]", item.path(nullable).path("type").toString(), nullable);
		}
		assertNullableRef("BrokerageAgreementStatement", item.path("statement"));
		assertEquals("array", item.path("versions").path("type").asString());
		assertEquals("#/components/schemas/BrokerageAgreementVersion",
				item.path("versions").path("items").path("$ref").asString());
		assertEquals(List.of("text", "version"),
				names(schemas.path("BrokerageAgreementStatement").path("properties")).stream().sorted().toList());

		JsonNode version = schemas.path("BrokerageAgreementVersion");
		assertTrue(version.path("required").isMissingNode(), version.toString());
		for (String time : List.of("answerBy", "ownerAnsweredAt")) {
			assertEquals("[\"string\",\"null\"]", version.path("properties").path(time).path("type").toString(), time);
			assertEquals("date-time", version.path("properties").path(time).path("format").asString(), time);
		}
		assertEquals("[\"string\",\"null\"]",
				version.path("properties").path("ownerRejectionReason").path("type").toString());

		JsonNode confirmation = schemas.path("BrokerageAgreementConfirmationRequest");
		assertEquals(List.of("currentPassword", "statementVersion", "versions"), requiredOf(confirmation));
		JsonNode password = confirmation.path("properties").path("currentPassword");
		assertTrue(password.path("writeOnly").asBoolean(), password.toString());
		assertEquals(256, password.path("maxLength").asInt());
		assertEquals(40, confirmation.path("properties").path("statementVersion").path("maxLength").asInt());
		assertEquals(1, confirmation.path("properties").path("versions").path("minItems").asInt());
		assertEquals(20, confirmation.path("properties").path("versions").path("maxItems").asInt());
		JsonNode confirmationItem = schemas.path("BrokerageAgreementConfirmationItemInput");
		assertEquals(List.of("agreementId", "versionNo"), requiredOf(confirmationItem));
		assertEquals(26, confirmationItem.path("properties").path("agreementId").path("maxLength").asInt());
		assertBounds(confirmationItem.path("properties").path("versionNo"), 1, 10_000, false);

		JsonNode rejection = schemas.path("BrokerageAgreementRejectionRequest");
		assertEquals(List.of("versionNo"), requiredOf(rejection));
		assertBounds(rejection.path("properties").path("versionNo"), 1, 10_000, false);
		assertEquals("[\"string\",\"null\"]", rejection.path("properties").path("reason").path("type").toString());
		assertEquals(500, rejection.path("properties").path("reason").path("maxLength").asInt());
	}

	/** E05-S5 spec 4, S5-D10, S5-D15: the new draft's operation, its answers, bearerAuth, its request schema. */
	@Test
	void openApi_newDraftOperation_idTagAndAnswers() {
		String draftPath = "/api/v1/staff/brokerage-agreements/{agreementId}/draft";
		JsonNode post = contract.path("paths").path(draftPath).path("post");
		assertEquals("openBrokerageAgreementDraft", post.path("operationId").asString());
		assertEquals("[\"Brokerage agreement\"]", post.path("tags").toString());
		assertEquals("[{\"bearerAuth\":[]}]", post.path("security").toString(), post.toString());
		List<String> withTheId = new ArrayList<>();
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			if ("openBrokerageAgreementDraft".equals(operation.getValue().path("operationId").asString())) {
				withTheId.add(operation.getKey() + " " + entry.getKey());
			}
		}));
		assertEquals(List.of("post " + draftPath), withTheId);
		assertEquals("#/components/schemas/BrokerageAgreementNewDraftRequest",
				post.path("requestBody").path("content").path("application/json").path("schema").path("$ref").asString());
		JsonNode responses = post.path("responses");
		assertEquals(List.of("204", "400", "401", "403", "404", "409", "413", "500", "503"),
				names(responses).stream().sorted().toList());
		assertTrue(responses.path("204").path("content").isMissingNode(), responses.path("204").toString());
		for (String status : List.of("400", "401", "403", "404", "409", "413", "500", "503")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(responses.path(status)), status);
		}
		for (String code : List.of("AGREEMENT_NEW_DRAFT_NOT_ALLOWED", "CONCURRENT_MODIFICATION", "AGREEMENT_NOT_ELIGIBLE")) {
			assertTrue(responses.path("409").path("description").asString().contains(code), code);
		}
		assertTrue(responses.path("403").path("description").asString().contains("AGREEMENT_NOT_ASSIGNEE"));

		JsonNode request = contract.path("components").path("schemas").path("BrokerageAgreementNewDraftRequest");
		assertEquals(List.of("expectedDataVersion"), names(request.path("properties")));
		assertEquals("[\"expectedDataVersion\"]", request.path("required").toString());
		assertEquals("int64", request.path("properties").path("expectedDataVersion").path("format").asString());
		assertEquals(0, request.path("properties").path("expectedDataVersion").path("minimum").asInt());
	}

	/** E05-S6 spec section 4, SD-2: the activation and its refusal, each with its id, tag, request schema and codes. */
	@Test
	void openApi_activationPaths_operationsSchemasCodes() {
		Map<String, String> operations = Map.of(
				"/api/v1/staff/brokerage-agreements/{agreementId}/activation", "activateBrokerageAgreementVersion",
				"/api/v1/staff/brokerage-agreements/{agreementId}/activation-refusal", "refuseBrokerageAgreementActivation");
		Map<String, String> requests = Map.of(
				"activateBrokerageAgreementVersion", "BrokerageAgreementActivationRequest",
				"refuseBrokerageAgreementActivation", "BrokerageAgreementActivationRefusalRequest");
		for (Map.Entry<String, String> operation : operations.entrySet()) {
			JsonNode path = contract.path("paths").path(operation.getKey());
			assertEquals(List.of("post"), names(path), operation.getKey());
			JsonNode post = path.path("post");
			assertEquals(operation.getValue(), post.path("operationId").asString());
			assertEquals("[\"Brokerage agreement\"]", post.path("tags").toString());
			assertEquals("[{\"bearerAuth\":[]}]", post.path("security").toString(), post.toString());
			List<String> withTheId = new ArrayList<>();
			contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(each -> {
				if (operation.getValue().equals(each.getValue().path("operationId").asString())) {
					withTheId.add(each.getKey() + " " + entry.getKey());
				}
			}));
			assertEquals(List.of("post " + operation.getKey()), withTheId);
			assertEquals("#/components/schemas/" + requests.get(operation.getValue()),
					post.path("requestBody").path("content").path("application/json").path("schema").path("$ref").asString());
			JsonNode responses = post.path("responses");
			assertEquals(List.of("204", "400", "401", "403", "404", "409", "413", "500", "503"),
					names(responses).stream().sorted().toList());
			assertTrue(responses.path("204").path("content").isMissingNode(), responses.path("204").toString());
			for (String status : List.of("400", "401", "403", "404", "409", "413", "500", "503")) {
				assertEquals("#/components/schemas/ErrorResponse", schemaRef(responses.path(status)), status);
			}
			for (String code : List.of("FORBIDDEN", "AGREEMENT_ACTIVATOR_NOT_INDEPENDENT")) {
				assertTrue(responses.path("403").path("description").asString().contains(code), code);
			}
			for (String code : List.of("AGREEMENT_NOT_AWAITING_ACTIVATION", "CONCURRENT_MODIFICATION")) {
				assertTrue(responses.path("409").path("description").asString().contains(code), code);
			}
			assertTrue(responses.path("400").path("description").asString().contains("VALIDATION_FAILED"));
			assertTrue(responses.path("404").path("description").asString().contains("NOT_FOUND"));
		}
		JsonNode activation409 = contract.path("paths").path("/api/v1/staff/brokerage-agreements/{agreementId}/activation")
				.path("post").path("responses").path("409").path("description");
		for (String code : List.of("AGREEMENT_STATEMENT_OUTDATED", "AGREEMENT_VERSION_PERIOD_ENDED",
				"AGREEMENT_NOT_ELIGIBLE", "AGREEMENT_PAPER_RECORD_REQUIRED")) {
			assertTrue(activation409.asString().contains(code), code);
		}

		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode activation = schemas.path("BrokerageAgreementActivationRequest");
		assertEquals(List.of("expectedDataVersion", "statementVersion", "versionNo"), requiredOf(activation));
		JsonNode properties = activation.path("properties");
		assertTrue(properties.path("ownerCalledAt").path("type").toString().contains("string"),
				properties.path("ownerCalledAt").toString());
		assertEquals("date-time", properties.path("ownerCalledAt").path("format").asString());
		assertEquals("int64", properties.path("expectedDataVersion").path("format").asString());
		assertEquals(0, properties.path("expectedDataVersion").path("minimum").asInt());
		assertBounds(properties.path("versionNo"), 1, 10_000, false);
		assertEquals(40, properties.path("statementVersion").path("maxLength").asInt());
		assertEquals(50, properties.path("documentNumber").path("maxLength").asInt());
		assertEquals("date", properties.path("signedOn").path("format").asString());
		assertEquals(100, properties.path("sunvibeSignatoryName").path("maxLength").asInt());
		assertEquals(100, properties.path("sunvibeSignatoryTitle").path("maxLength").asInt());
		for (String text : List.of("statementVersion", "documentNumber", "sunvibeSignatoryName", "sunvibeSignatoryTitle")) {
			assertEquals(1, properties.path(text).path("minLength").asInt(), text);
		}

		JsonNode refusal = schemas.path("BrokerageAgreementActivationRefusalRequest");
		assertEquals(List.of("expectedDataVersion", "reasonType", "versionNo"), requiredOf(refusal));
		assertEquals("[\"DOCUMENT_DIFFERS\",\"SIGNER_NOT_OWNER\",\"RECORD_WRONG\",\"OWNER_DENIED\"]",
				refusal.path("properties").path("reasonType").path("enum").toString());
		assertEquals("[\"string\",\"null\"]", refusal.path("properties").path("note").path("type").toString());
		assertEquals(500, refusal.path("properties").path("note").path("maxLength").asInt());
		assertBounds(refusal.path("properties").path("versionNo"), 1, 10_000, false);
	}

	/**
	 * brokerage-agreement BR-8, E-16 (E05-S9b spec S9b-D11): the lock and the activation, and no other operation, name the
	 * refusal of an old English fee name with the form of its entries.
	 */
	@Test
	void openApi_feeNameRefusal_namedOnSendAndActivation() {
		List<String> naming = new ArrayList<>();
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			String conflict = operation.getValue().path("responses").path("409").path("description").asString("");
			if (conflict.contains("AGREEMENT_FEE_NAME_NOT_ALLOWED")) {
				assertTrue(conflict.contains("terms.mandatoryFees[i].name"), conflict);
				naming.add(operation.getValue().path("operationId").asString());
			}
		}));

		assertEquals(List.of("activateBrokerageAgreementVersion", "submitBrokerageAgreementDraft"),
				naming.stream().sorted().toList());
	}

	/**
	 * E05-S6 spec S6-D8, S6-D21, SD-2: the detail's and the version's new properties and the four new schemas are in no
	 * required list; each nullable property says so and each closed string lists its values.
	 */
	@Test
	void openApi_newResponseProperties_optionalNullableWithValues() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode detail = schemas.path("BrokerageAgreementDetail");
		assertTrue(detail.path("required").isMissingNode(), detail.toString());
		assertEquals("#/components/schemas/BrokerageAgreementAdvertising",
				detail.path("properties").path("advertising").path("$ref").asString());
		assertEquals("boolean", detail.path("properties").path("viewerMayDecideActivation").path("type").asString());
		assertNullableRef("BrokerageAgreementStatement", detail.path("properties").path("activationStatement"));

		JsonNode version = schemas.path("BrokerageAgreementVersion");
		assertTrue(version.path("required").isMissingNode(), version.toString());
		assertEquals("[\"string\",\"null\"]", version.path("properties").path("activateBy").path("type").toString());
		assertEquals("date-time", version.path("properties").path("activateBy").path("format").asString());
		assertNullableRef("BrokerageAgreementVersionActivation", version.path("properties").path("activation"));

		for (String name : List.of("BrokerageAgreementAdvertising", "BrokerageAgreementAdvertisingPhotoConsent",
				"BrokerageAgreementAdvertisingPendingVersion", "BrokerageAgreementVersionActivation")) {
			assertTrue(schemas.path(name).isObject(), name);
			assertTrue(schemas.path(name).path("required").isMissingNode(), name + " " + schemas.path(name));
		}
		JsonNode advertising = schemas.path("BrokerageAgreementAdvertising").path("properties");
		assertEquals(List.of("allowed", "endDate", "endsAt", "pendingVersion", "photoConsent", "reasonGroups",
				"termsInEffect"), names(advertising).stream().sorted().toList());
		assertEquals("boolean", advertising.path("allowed").path("type").asString());
		assertEquals("[\"NO_AGREEMENT\",\"NOT_IN_EFFECT\",\"NOT_STARTED\",\"SUSPENDED\",\"ENDED\",\"BASIS\",\"PROPERTY\","
				+ "\"UNIT\",\"OWNER\"]", advertising.path("reasonGroups").path("items").path("enum").toString());
		assertEquals("[\"string\",\"null\"]", advertising.path("endDate").path("type").toString());
		assertEquals("date", advertising.path("endDate").path("format").asString());
		assertEquals("[\"string\",\"null\"]", advertising.path("endsAt").path("type").toString());
		assertEquals("#/components/schemas/BrokerageAgreementAdvertisingPhotoConsent",
				advertising.path("photoConsent").path("$ref").asString());
		assertNullableRef("BrokerageAgreementTerms", advertising.path("termsInEffect"));
		assertNullableRef("BrokerageAgreementAdvertisingPendingVersion", advertising.path("pendingVersion"));

		JsonNode photo = schemas.path("BrokerageAgreementAdvertisingPhotoConsent").path("properties");
		assertEquals(List.of("exterior", "interior"), names(photo).stream().sorted().toList());
		JsonNode pending = schemas.path("BrokerageAgreementAdvertisingPendingVersion").path("properties");
		assertEquals(List.of("startDate", "startsAt", "terms"), names(pending).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageAgreementTerms", pending.path("terms").path("$ref").asString());

		JsonNode activation = schemas.path("BrokerageAgreementVersionActivation").path("properties");
		assertEquals(List.of("decidedAt", "decision", "documentNumber", "ownerCalledAt", "refusalNote", "refusalType",
				"signedOn", "sunvibeSignatoryName", "sunvibeSignatoryTitle"), names(activation).stream().sorted().toList());
		assertEquals("[\"ACTIVATED\",\"REFUSED\"]", activation.path("decision").path("enum").toString());
		assertTrue(activation.path("refusalType").path("enum").toString()
				.contains("\"DOCUMENT_DIFFERS\",\"SIGNER_NOT_OWNER\""), activation.path("refusalType").toString());
		for (String nullable : List.of("documentNumber", "signedOn", "sunvibeSignatoryName", "sunvibeSignatoryTitle",
				"refusalType", "refusalNote", "ownerCalledAt")) {
			assertTrue(activation.path(nullable).path("type").toString().contains("null"), nullable);
		}
	}

	// ==================== E05-S7 (OA-1) ====================

	/**
	 * E05-S7 spec section 4, S7-D1, S7-D13, A-2, OA-1: the list's id, tag, four parameters with their bounds and defaults,
	 * status an array of the seven codes, and its answers; MALFORMED_REQUEST is that of a query nobody can read (SV-458).
	 */
	@Test
	void openApi_listOperation_parametersAndAnswers() {
		String collectionPath = "/api/v1/staff/brokerage-agreements";
		JsonNode get = contract.path("paths").path(collectionPath).path("get");
		assertEquals("listBrokerageAgreements", get.path("operationId").asString());
		assertEquals("[\"Brokerage agreement\"]", get.path("tags").toString());
		assertEquals("[{\"bearerAuth\":[]}]", get.path("security").toString(), get.toString());
		assertEquals(List.of("get " + collectionPath), operationsWithId("listBrokerageAgreements"));

		Map<String, JsonNode> parameters = parameters(get);
		assertEquals(List.of("endsWithin30Days", "page", "size", "status"),
				parameters.keySet().stream().sorted().toList());
		for (JsonNode parameter : parameters.values()) {
			assertEquals("query", parameter.path("in").asString(), parameter.toString());
			assertTrue(!parameter.path("required").asBoolean(), parameter.toString());
		}
		JsonNode status = parameters.get("status").path("schema");
		assertEquals("array", status.path("type").asString(), status.toString());
		assertEquals("[\"DRAFTING\",\"AWAITING_CONFIRMATION\",\"ACTIVE\",\"SUSPENDED\",\"EXPIRED\",\"TERMINATED\",\"CANCELLED\"]",
				status.path("items").path("enum").toString(), status.toString());
		JsonNode ending = parameters.get("endsWithin30Days").path("schema");
		assertEquals("boolean", ending.path("type").asString(), ending.toString());
		assertEquals("false", ending.path("default").asString(), ending.toString());
		assertIntegerParameter(parameters.get("page"), 0, 9999, 0);
		assertIntegerParameter(parameters.get("size"), 1, 50, 20);

		JsonNode responses = get.path("responses");
		assertEquals(List.of("200", "400", "401", "403", "500"), names(responses).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageAgreementPage", schemaRef(responses.path("200")));
		for (String code : List.of("400", "401", "403", "500")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(responses.path(code)), code);
		}
		assertTrue(responses.path("400").path("description").asString().contains("VALIDATION_FAILED"));
		assertTrue(responses.path("400").path("description").asString().contains("MALFORMED_REQUEST"), responses.toString());
	}

	/** E05-S7 spec section 4, S7-D5, OA-1: the three list schemas, their closed values and nullable fields. */
	@Test
	void openApi_listSchemas_enumsDatesAndNullables() {
		JsonNode schemas = contract.path("components").path("schemas");
		for (String name : List.of("BrokerageAgreementPage", "BrokerageAgreementListItem",
				"BrokerageAgreementListAdvertising")) {
			assertTrue(schemas.path(name).isObject(), name);
			assertTrue(schemas.path(name).path("required").isMissingNode(), name + " " + schemas.path(name));
		}
		JsonNode page = schemas.path("BrokerageAgreementPage").path("properties");
		assertEquals(List.of("items", "page", "size", "totalElements"), names(page).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageAgreementListItem", page.path("items").path("items").path("$ref").asString());
		assertEquals("int32", page.path("page").path("format").asString());
		assertEquals("int32", page.path("size").path("format").asString());
		assertEquals("int64", page.path("totalElements").path("format").asString());

		JsonNode item = schemas.path("BrokerageAgreementListItem").path("properties");
		assertEquals(List.of("advertising", "agreementId", "createdAt", "latestVersionNo", "latestVersionStatus", "status",
				"transactionType", "unitCode"), names(item).stream().sorted().toList());
		assertEquals("[\"string\",\"null\"]", item.path("unitCode").path("type").toString());
		assertEquals("[\"LONG_TERM_RENT\"]", item.path("transactionType").path("enum").toString());
		assertEquals("[\"DRAFTING\",\"AWAITING_CONFIRMATION\",\"ACTIVE\",\"SUSPENDED\",\"EXPIRED\",\"TERMINATED\",\"CANCELLED\"]",
				item.path("status").path("enum").toString());
		assertEquals("int32", item.path("latestVersionNo").path("format").asString());
		assertEquals("[\"DRAFT\",\"AWAITING_OWNER\",\"OWNER_CONFIRMED\",\"ACTIVATED\",\"EFFECTIVE\",\"SUPERSEDED\","
				+ "\"OWNER_REJECTED\",\"LAPSED\",\"ACTIVATION_REFUSED\",\"CANCELLED\"]",
				item.path("latestVersionStatus").path("enum").toString());
		assertEquals("date-time", item.path("createdAt").path("format").asString());
		assertEquals("#/components/schemas/BrokerageAgreementListAdvertising", item.path("advertising").path("$ref").asString());

		JsonNode advertising = schemas.path("BrokerageAgreementListAdvertising").path("properties");
		assertEquals(List.of("allowed", "endDate", "endsAt", "reasonGroups", "startDate"),
				names(advertising).stream().sorted().toList());
		assertEquals("boolean", advertising.path("allowed").path("type").asString());
		assertEquals("[\"NO_AGREEMENT\",\"NOT_IN_EFFECT\",\"NOT_STARTED\",\"SUSPENDED\",\"ENDED\",\"BASIS\",\"PROPERTY\","
				+ "\"UNIT\",\"OWNER\"]", advertising.path("reasonGroups").path("items").path("enum").toString());
		for (String date : List.of("endDate", "startDate")) {
			assertEquals("[\"string\",\"null\"]", advertising.path(date).path("type").toString(), date);
			assertEquals("date", advertising.path(date).path("format").asString(), date);
		}
		assertEquals("[\"string\",\"null\"]", advertising.path("endsAt").path("type").toString());
		assertEquals("date-time", advertising.path("endsAt").path("format").asString());
	}

	/**
	 * E05-S7 spec section 4, S7-D7, S7-D13, OA-1: the history's id, tag, two parameters with their bounds and defaults,
	 * and its answers; MALFORMED_REQUEST is that of a query nobody can read (SV-458).
	 */
	@Test
	void openApi_historyOperation_parametersAndAnswers() {
		String historyPath = "/api/v1/staff/brokerage-agreements/{agreementId}/history";
		JsonNode path = contract.path("paths").path(historyPath);
		assertEquals(List.of("get"), names(path));
		JsonNode get = path.path("get");
		assertEquals("getBrokerageAgreementHistory", get.path("operationId").asString());
		assertEquals("[\"Brokerage agreement\"]", get.path("tags").toString());
		assertEquals("[{\"bearerAuth\":[]}]", get.path("security").toString(), get.toString());
		assertEquals(List.of("get " + historyPath), operationsWithId("getBrokerageAgreementHistory"));

		Map<String, JsonNode> parameters = parameters(get);
		assertEquals(List.of("agreementId", "page", "size"), parameters.keySet().stream().sorted().toList());
		assertEquals("path", parameters.get("agreementId").path("in").asString());
		assertIntegerParameter(parameters.get("page"), 0, 9999, 0);
		assertIntegerParameter(parameters.get("size"), 1, 100, 50);
		for (String name : List.of("page", "size")) {
			assertEquals("query", parameters.get(name).path("in").asString(), name);
			assertTrue(!parameters.get(name).path("required").asBoolean(), name);
		}

		JsonNode responses = get.path("responses");
		assertEquals(List.of("200", "400", "401", "403", "404", "500"), names(responses).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageAgreementHistory", schemaRef(responses.path("200")));
		for (String code : List.of("400", "401", "403", "404", "500")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(responses.path(code)), code);
		}
		assertTrue(responses.path("400").path("description").asString().contains("VALIDATION_FAILED"));
		assertTrue(responses.path("404").path("description").asString().contains("NOT_FOUND"));
		assertTrue(responses.path("400").path("description").asString().contains("MALFORMED_REQUEST"), responses.toString());
	}

	/** E05-S7 spec section 4, S7-D7, S7-D8, OA-1: the two history schemas, their closed values and nullable fields. */
	@Test
	void openApi_historySchemas_enumsAndNullables() {
		JsonNode schemas = contract.path("components").path("schemas");
		for (String name : List.of("BrokerageAgreementHistory", "BrokerageAgreementHistoryEntry")) {
			assertTrue(schemas.path(name).isObject(), name);
			assertTrue(schemas.path(name).path("required").isMissingNode(), name + " " + schemas.path(name));
		}
		JsonNode history = schemas.path("BrokerageAgreementHistory").path("properties");
		assertEquals(List.of("entries", "page", "size", "totalElements"), names(history).stream().sorted().toList());
		assertEquals("#/components/schemas/BrokerageAgreementHistoryEntry",
				history.path("entries").path("items").path("$ref").asString());
		assertEquals("int64", history.path("totalElements").path("format").asString());

		JsonNode entry = schemas.path("BrokerageAgreementHistoryEntry").path("properties");
		assertEquals(List.of("actorName", "actorType", "occurredAt", "type", "versionNo"),
				names(entry).stream().sorted().toList());
		assertEquals("[\"CREATED\",\"DRAFT_EDITED\",\"VERSION_SENT\",\"OWNER_CONFIRMED\",\"OWNER_REJECTED\","
				+ "\"VERSION_LAPSED\",\"DRAFT_OPENED\",\"ACTIVATED\",\"ACTIVATION_REFUSED\",\"VERSION_STARTED\",\"SUSPENDED\","
				+ "\"SUSPENSION_RELEASED\",\"TERMINATED\",\"EXPIRED\",\"CANCELLED\",\"PAPER_RECORDED\",\"OWNER_NOT_SIGNED\","
				+ "\"PHOTO_CONSENT_WITHDRAWN\",\"OTHER\"]",
				entry.path("type").path("enum").toString());
		assertEquals("[\"STAFF\",\"OWNER\",\"SYSTEM\"]", entry.path("actorType").path("enum").toString());
		assertEquals("[\"integer\",\"null\"]", entry.path("versionNo").path("type").toString());
		assertEquals("int32", entry.path("versionNo").path("format").asString());
		assertEquals("[\"string\",\"null\"]", entry.path("actorName").path("type").toString());
		assertEquals("date-time", entry.path("occurredAt").path("format").asString());
	}

	// ==================== E05-S8 (API-1) ====================

	/**
	 * E05-S8 spec section 4, S8-D12, S8-D15, API-1: the four stop operations, each with its id, tag, request schema,
	 * the method rule of the suspension and its release, and every code a step of section 3 answers.
	 */
	@Test
	void stopOperations_idsRulesStatusesAndCodes() {
		String base = "/api/v1/staff/brokerage-agreements/{agreementId}/";
		Map<String, List<String>> operations = Map.of(
				"suspension", List.of("suspendBrokerageAgreement", "BrokerageAgreementSuspensionRequest"),
				"suspension-release", List.of("releaseBrokerageAgreementSuspension",
						"BrokerageAgreementSuspensionReleaseRequest"),
				"termination", List.of("terminateBrokerageAgreement", "BrokerageAgreementTerminationRequest"),
				"cancellation", List.of("cancelBrokerageAgreement", "BrokerageAgreementCancellationRequest"));
		Map<String, Map<String, List<String>>> codes = Map.of(
				"suspension", Map.of("403", List.of("FORBIDDEN"), "409", List.of("AGREEMENT_ENDED",
						"AGREEMENT_NOT_IN_EFFECT", "AGREEMENT_ALREADY_SUSPENDED", "CONCURRENT_MODIFICATION")),
				"suspension-release", Map.of("403", List.of("FORBIDDEN", "AGREEMENT_RELEASER_NOT_INDEPENDENT"), "409",
						List.of("AGREEMENT_ENDED", "AGREEMENT_NOT_SUSPENDED", "CONCURRENT_MODIFICATION")),
				"termination", Map.of("403", List.of("FORBIDDEN", "AGREEMENT_ASSIGNEE_ONLY",
						"AGREEMENT_TERMINATION_NOT_ALLOWED"), "409", List.of("AGREEMENT_ENDED", "CONCURRENT_MODIFICATION")),
				"cancellation", Map.of("403", List.of("FORBIDDEN", "AGREEMENT_ASSIGNEE_ONLY"), "409",
						List.of("AGREEMENT_ENDED", "AGREEMENT_TOOK_EFFECT", "CONCURRENT_MODIFICATION")));
		for (Map.Entry<String, List<String>> operation : operations.entrySet()) {
			String path = base + operation.getKey();
			JsonNode post = contract.path("paths").path(path).path("post");
			assertEquals(List.of("post"), names(contract.path("paths").path(path)), path);
			assertEquals(operation.getValue().get(0), post.path("operationId").asString(), path);
			assertEquals(List.of("post " + path), operationsWithId(operation.getValue().get(0)));
			assertEquals("[\"Brokerage agreement\"]", post.path("tags").toString());
			assertEquals("[{\"bearerAuth\":[]}]", post.path("security").toString(), post.toString());
			assertEquals("#/components/schemas/" + operation.getValue().get(1),
					post.path("requestBody").path("content").path("application/json").path("schema").path("$ref").asString());
			JsonNode responses = post.path("responses");
			assertEquals(List.of("204", "400", "401", "403", "404", "409", "413", "500", "503"),
					names(responses).stream().sorted().toList(),
					path);
			assertTrue(responses.path("204").path("content").isMissingNode(), responses.path("204").toString());
			for (String status : List.of("400", "401", "403", "404", "409", "413", "500", "503")) {
				assertEquals("#/components/schemas/ErrorResponse", schemaRef(responses.path(status)), path + " " + status);
			}
			for (String code : List.of("VALIDATION_FAILED", "MALFORMED_REQUEST")) {
				assertTrue(responses.path("400").path("description").asString().contains(code), path + " " + code);
			}
			assertTrue(responses.path("404").path("description").asString().contains("NOT_FOUND"), path);
			assertTrue(responses.path("500").path("description").asString().contains("INTERNAL_ERROR"), path);
			codes.get(operation.getKey()).forEach((status, expected) -> {
				for (String code : expected) {
					assertTrue(responses.path(status).path("description").asString().contains(code),
							path + " " + status + " " + code);
				}
			});
		}
	}

	/**
	 * E05-S8 spec section 4, API-1, plan E05S8-P5, P17: each request's required fields, its nullable optional fields, the
	 * closed values of its codes and the 500 bound of its texts.
	 */
	@Test
	void stopRequestSchemas_requiredNullableClosedValues() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode suspension = schemas.path("BrokerageAgreementSuspensionRequest");
		assertEquals(List.of("reasonType"), requiredOf(suspension));
		assertEquals("[\"COMPLAINT\",\"SUSPECTED_FRAUD\",\"DISPUTE\",\"NEEDS_CHECK\"]",
				suspension.path("properties").path("reasonType").path("enum").toString());
		assertEquals("[\"string\",\"null\"]", suspension.path("properties").path("note").path("type").toString());
		assertEquals(500, suspension.path("properties").path("note").path("maxLength").asInt());

		JsonNode release = schemas.path("BrokerageAgreementSuspensionReleaseRequest");
		assertEquals(List.of("expectedDataVersion", "reason"), requiredOf(release));
		assertEquals("int64", release.path("properties").path("expectedDataVersion").path("format").asString());
		assertEquals(0, release.path("properties").path("expectedDataVersion").path("minimum").asInt());
		assertEquals(500, release.path("properties").path("reason").path("maxLength").asInt());

		JsonNode termination = schemas.path("BrokerageAgreementTerminationRequest");
		assertEquals(List.of("type"), requiredOf(termination));
		JsonNode properties = termination.path("properties");
		assertEquals("[\"OWNER_WITHDREW\",\"UNIT_LET\",\"SUNVIBE_TERMINATED\"]", properties.path("type").path("enum")
				.toString());
		assertEquals("[\"string\",\"null\"]", properties.path("reportedOn").path("type").toString());
		assertEquals("date", properties.path("reportedOn").path("format").asString());
		assertTrue(properties.path("channel").path("type").toString().contains("null"), properties.toString());
		assertTrue(properties.path("channel").path("enum").toString()
				.contains("\"PHONE_CALL\",\"IN_PERSON\",\"MESSAGE\",\"EMAIL\",\"OTHER\""), properties.toString());
		assertTrue(properties.path("introducedBySunvibe").path("type").toString().contains("null"), properties.toString());
		assertTrue(properties.path("introducedBySunvibe").path("enum").toString().contains("\"YES\",\"NO\",\"UNKNOWN\""),
				properties.toString());
		assertEquals("[\"string\",\"null\"]", properties.path("note").path("type").toString());
		assertEquals(500, properties.path("note").path("maxLength").asInt());

		JsonNode cancellation = schemas.path("BrokerageAgreementCancellationRequest");
		assertEquals(List.of("expectedDataVersion"), requiredOf(cancellation));
		assertEquals("int64", cancellation.path("properties").path("expectedDataVersion").path("format").asString());
		assertEquals(0, cancellation.path("properties").path("expectedDataVersion").path("minimum").asInt());
	}

	/**
	 * E05-S8 spec S8-D11, section 4, API-1: the two response schemas and the detail's five new properties are in no
	 * required list; each nullable one says so and each closed string lists its values (S6-D8).
	 */
	@Test
	void stopResponseSchemas_nullableClosedValuesNoRequired() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode detail = schemas.path("BrokerageAgreementDetail");
		assertTrue(detail.path("required").isMissingNode(), detail.toString());
		JsonNode properties = detail.path("properties");
		assertEquals("[\"string\",\"null\"]", properties.path("endedAt").path("type").toString());
		assertEquals("date-time", properties.path("endedAt").path("format").asString());
		assertNullableRef("BrokerageAgreementTermination", properties.path("termination"));
		assertEquals("array", properties.path("suspensions").path("type").asString());
		assertEquals("#/components/schemas/BrokerageAgreementSuspension",
				properties.path("suspensions").path("items").path("$ref").asString());
		assertEquals("boolean", properties.path("moreSuspensions").path("type").asString());
		assertEquals("[\"CANCEL\",\"SUSPEND\",\"RELEASE_SUSPENSION\",\"TERMINATE_OWNER_WITHDREW\",\"TERMINATE_UNIT_LET\","
				+ "\"TERMINATE_SUNVIBE\"]", properties.path("viewerStopActions").path("items").path("enum").toString());

		for (String name : List.of("BrokerageAgreementTermination", "BrokerageAgreementSuspension")) {
			assertTrue(schemas.path(name).isObject(), name);
			assertTrue(schemas.path(name).path("required").isMissingNode(), name + " " + schemas.path(name));
		}
		JsonNode termination = schemas.path("BrokerageAgreementTermination").path("properties");
		assertEquals(List.of("channel", "introducedBySunvibe", "note", "reportedOn", "terminatedAt", "type"),
				names(termination).stream().sorted().toList());
		assertEquals("[\"OWNER_WITHDREW\",\"UNIT_LET\",\"SUNVIBE_TERMINATED\"]", termination.path("type").path("enum")
				.toString());
		for (String nullable : List.of("reportedOn", "channel", "introducedBySunvibe", "note")) {
			assertTrue(termination.path(nullable).path("type").toString().contains("null"), nullable);
		}
		assertEquals("date-time", termination.path("terminatedAt").path("format").asString());

		JsonNode suspension = schemas.path("BrokerageAgreementSuspension").path("properties");
		assertEquals(List.of("note", "reasonType", "releaseReason", "releasedAt", "suspendedAt"),
				names(suspension).stream().sorted().toList());
		assertEquals("[\"COMPLAINT\",\"SUSPECTED_FRAUD\",\"DISPUTE\",\"NEEDS_CHECK\"]",
				suspension.path("reasonType").path("enum").toString());
		for (String nullable : List.of("note", "releasedAt", "releaseReason")) {
			assertTrue(suspension.path(nullable).path("type").toString().contains("null"), nullable);
		}
		assertEquals("date-time", suspension.path("suspendedAt").path("format").asString());
	}

	// ==================== E05-S11 (PR-2, section 4) ====================

	/**
	 * E05-S11 spec 4.1, PR-2: the paper record's operation with its id, tag, request schema and answers, and the bounds
	 * of every field of its body, versions[i].agreementId among them.
	 */
	@Test
	void paperRecords_operation_schemaBoundsAndAnswers() {
		String path = "/api/v1/staff/brokerage-agreements/paper-records";
		JsonNode post = commandOperation(path, "recordBrokerageAgreementPaper", "BrokerageAgreementPaperRecordRequest");
		JsonNode responses = post.path("responses");
		for (String code : List.of("VALIDATION_FAILED", "MALFORMED_REQUEST", "document.type", "versions[i].agreementId")) {
			assertTrue(responses.path("400").path("description").asString().contains(code), code);
		}
		for (String code : List.of("FORBIDDEN", "AGREEMENT_ASSIGNEE_ONLY")) {
			assertTrue(responses.path("403").path("description").asString().contains(code), code);
		}
		for (String code : List.of("AGREEMENT_NOT_AWAITING_PAPER_RECORD", "CONCURRENT_MODIFICATION",
				"AGREEMENT_STATEMENT_OUTDATED", "AGREEMENT_PAPER_OWNERS_DIFFER", "AGREEMENT_NOT_ELIGIBLE")) {
			assertTrue(responses.path("409").path("description").asString().contains(code), code);
		}

		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode request = schemas.path("BrokerageAgreementPaperRecordRequest");
		assertEquals(List.of("document", "statementVersion", "versions"), requiredOf(request));
		JsonNode properties = request.path("properties");
		assertEquals(1, properties.path("statementVersion").path("minLength").asInt());
		assertEquals(40, properties.path("statementVersion").path("maxLength").asInt());
		assertEquals("#/components/schemas/BrokerageAgreementPaperDocumentInput",
				properties.path("document").path("$ref").asString(), properties.path("document").toString());
		assertEquals(1, properties.path("versions").path("minItems").asInt());
		assertEquals(20, properties.path("versions").path("maxItems").asInt());
		assertEquals("#/components/schemas/BrokerageAgreementPaperItemInput",
				properties.path("versions").path("items").path("$ref").asString());

		JsonNode document = schemas.path("BrokerageAgreementPaperDocumentInput");
		assertEquals(List.of("number", "ownerSignatoryName", "signedOn", "sunvibeSignatoryName", "sunvibeSignatoryTitle",
				"type"), requiredOf(document));
		JsonNode documentFields = document.path("properties");
		assertEquals("[\"CONTRACT\",\"ANNEX\"]", documentFields.path("type").path("enum").toString());
		assertEquals(1, documentFields.path("number").path("minLength").asInt());
		assertEquals(50, documentFields.path("number").path("maxLength").asInt());
		assertEquals("date", documentFields.path("signedOn").path("format").asString());
		for (String name : List.of("ownerSignatoryName", "sunvibeSignatoryName", "sunvibeSignatoryTitle")) {
			assertEquals(1, documentFields.path(name).path("minLength").asInt(), name);
			assertEquals(100, documentFields.path(name).path("maxLength").asInt(), name);
		}

		JsonNode item = schemas.path("BrokerageAgreementPaperItemInput");
		assertEquals(List.of("agreementId", "expectedDataVersion", "versionNo"), requiredOf(item));
		JsonNode itemFields = item.path("properties");
		assertEquals(1, itemFields.path("agreementId").path("minLength").asInt());
		assertEquals(26, itemFields.path("agreementId").path("maxLength").asInt());
		assertBounds(itemFields.path("versionNo"), 1, 10_000, false);
		assertEquals("int32", itemFields.path("versionNo").path("format").asString());
		assertEquals("int64", itemFields.path("expectedDataVersion").path("format").asString());
		assertEquals(0, itemFields.path("expectedDataVersion").path("minimum").asInt());
	}

	/** E05-S11 spec 4.2, NS-*: the not-signed record's operation, its answers and its request schema. */
	@Test
	void ownerRefusal_operation_schemaAndAnswers() {
		String path = "/api/v1/staff/brokerage-agreements/{agreementId}/owner-refusal";
		JsonNode post = commandOperation(path, "recordBrokerageAgreementNotSigned", "BrokerageAgreementNotSignedRequest");
		JsonNode responses = post.path("responses");
		for (String code : List.of("VALIDATION_FAILED", "MALFORMED_REQUEST")) {
			assertTrue(responses.path("400").path("description").asString().contains(code), code);
		}
		for (String code : List.of("FORBIDDEN", "AGREEMENT_ASSIGNEE_ONLY")) {
			assertTrue(responses.path("403").path("description").asString().contains(code), code);
		}
		for (String code : List.of("AGREEMENT_NOT_AWAITING_PAPER_RECORD", "CONCURRENT_MODIFICATION")) {
			assertTrue(responses.path("409").path("description").asString().contains(code), code);
		}

		JsonNode request = contract.path("components").path("schemas").path("BrokerageAgreementNotSignedRequest");
		assertEquals(List.of("expectedDataVersion", "versionNo"), requiredOf(request));
		JsonNode properties = request.path("properties");
		assertEquals(List.of("expectedDataVersion", "reason", "versionNo"), names(properties).stream().sorted().toList());
		assertEquals("int64", properties.path("expectedDataVersion").path("format").asString());
		assertEquals(0, properties.path("expectedDataVersion").path("minimum").asInt());
		assertBounds(properties.path("versionNo"), 1, 10_000, false);
		assertEquals("[\"string\",\"null\"]", properties.path("reason").path("type").toString());
		assertEquals(500, properties.path("reason").path("maxLength").asInt());
	}

	/**
	 * E05-S11 spec 4.6, S11-D12: the detail's statement and each version's paper record are nullable references in no
	 * required list; the record's closed values list theirs, the document type null among them, and it has no user id.
	 */
	@Test
	void detail_paperRecordAndStatement_nullableReferences() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode detail = schemas.path("BrokerageAgreementDetail");
		assertTrue(detail.path("required").isMissingNode(), detail.toString());
		assertNullableRef("BrokerageAgreementStatement", detail.path("properties").path("paperRecordStatement"));
		JsonNode version = schemas.path("BrokerageAgreementVersion");
		assertTrue(version.path("required").isMissingNode(), version.toString());
		assertNullableRef("BrokerageAgreementPaperRecord", version.path("properties").path("paperRecord"));

		JsonNode record = schemas.path("BrokerageAgreementPaperRecord");
		assertTrue(record.isObject(), schemas.toString());
		assertTrue(record.path("required").isMissingNode(), record.toString());
		JsonNode properties = record.path("properties");
		assertEquals(List.of("documentNumber", "documentType", "notSignedReason", "outcome", "ownerSignatoryName",
				"recordedAt", "signedOn", "sunvibeSignatoryName", "sunvibeSignatoryTitle"),
				names(properties).stream().sorted().toList());
		assertEquals("[\"SIGNED\",\"NOT_SIGNED\"]", properties.path("outcome").path("enum").toString());
		assertEquals("date-time", properties.path("recordedAt").path("format").asString());
		assertEquals("[\"string\",\"null\"]", properties.path("documentType").path("type").toString());
		assertEquals("[\"CONTRACT\",\"ANNEX\",null]", properties.path("documentType").path("enum").toString());
		assertEquals("date", properties.path("signedOn").path("format").asString());
		for (String nullable : List.of("documentType", "documentNumber", "signedOn", "ownerSignatoryName",
				"sunvibeSignatoryName", "sunvibeSignatoryTitle", "notSignedReason")) {
			assertTrue(properties.path(nullable).path("type").toString().contains("null"), nullable);
		}
	}

	/**
	 * E05-S11 spec 4.3, 4.5, 4.8: the activation names the call time and the recorder, the submission locks the draft for
	 * signing on paper, and each landlord operation says it answers 404 where online answers are switched off.
	 */
	@Test
	void paperTexts_activationSubmissionAndOwnerOperations() {
		JsonNode paths = contract.path("paths");
		JsonNode activation = paths.path("/api/v1/staff/brokerage-agreements/{agreementId}/activation").path("post")
				.path("responses");
		assertTrue(activation.path("400").path("description").asString().contains("ownerCalledAt"));
		assertTrue(activation.path("403").path("description").asString().contains("recorded"),
				activation.path("403").toString());
		assertEquals("Lock the draft for signing with the owner on paper",
				paths.path("/api/v1/staff/brokerage-agreements/{agreementId}/draft/submission").path("post")
						.path("summary").asString());
		String refused = "Refused with 404 where the landlord's online answers are switched off, which is every deployed"
				+ " environment (brokerage-agreement BR-10); answered only in the dev, test and lan profiles.";
		for (String owner : List.of("get /api/v1/me/brokerage-agreements",
				"post /api/v1/me/brokerage-agreements/confirmations",
				"post /api/v1/me/brokerage-agreements/{agreementId}/rejection")) {
			String[] parts = owner.split(" ");
			JsonNode operation = paths.path(parts[1]).path(parts[0]);
			assertTrue(operation.path("description").asString().contains(refused), owner);
			assertTrue(operation.path("responses").path("404").path("description").asString().contains("NOT_FOUND"),
					owner);
		}
	}

	// ==================== E05-S9b (API-1) ====================

	/**
	 * E05-S9b spec 4.1, API-1: the operation that records a withdrawal of the photo permission, every code of its table in
	 * the text of its answer, the 503's header, and its request schema: four required fields, two closed lists, a date and
	 * the bound of the source.
	 */
	@Test
	void openApi_photoConsentWithdrawal_operationSchemaAndCodes() {
		String path = "/api/v1/staff/brokerage-agreements/{agreementId}/photo-consent-withdrawals";
		JsonNode responses = commandOperation(path, "recordBrokerageAgreementPhotoConsentWithdrawal",
				"BrokerageAgreementPhotoConsentWithdrawalRequest").path("responses");
		Map<String, List<String>> codes = Map.of(
				"400", List.of("VALIDATION_FAILED", "MALFORMED_REQUEST"),
				"401", List.of("UNAUTHORIZED"),
				"403", List.of("FORBIDDEN"),
				"404", List.of("NOT_FOUND"),
				"409", List.of("AGREEMENT_ENDED", "CONCURRENT_MODIFICATION"),
				"413", List.of("PAYLOAD_TOO_LARGE"),
				"500", List.of("INTERNAL_ERROR"),
				"503", List.of("CHANGE_IN_PROGRESS"));
		codes.forEach((status, expected) -> {
			for (String code : expected) {
				assertTrue(responses.path(status).path("description").asString().contains(code), status + " " + code);
			}
		});
		JsonNode termination = contract.path("paths").path("/api/v1/staff/brokerage-agreements/{agreementId}/termination")
				.path("post").path("responses").path("503");
		assertEquals("integer", responses.path("503").path("headers").path("Retry-After").path("schema").path("type")
				.asString());
		assertEquals(termination, responses.path("503"));

		JsonNode request = contract.path("components").path("schemas")
				.path("BrokerageAgreementPhotoConsentWithdrawalRequest");
		assertEquals(List.of("channel", "reportedOn", "source", "type"), requiredOf(request));
		JsonNode properties = request.path("properties");
		assertEquals(List.of("channel", "reportedOn", "source", "type"), names(properties).stream().sorted().toList());
		assertEquals("[\"INTERIOR\",\"EXTERIOR\",\"BOTH\"]", properties.path("type").path("enum").toString());
		assertEquals("[\"PHONE_CALL\",\"IN_PERSON\",\"MESSAGE\",\"EMAIL\",\"OTHER\"]",
				properties.path("channel").path("enum").toString());
		assertEquals("string", properties.path("reportedOn").path("type").asString());
		assertEquals("date", properties.path("reportedOn").path("format").asString());
		assertEquals("string", properties.path("source").path("type").asString());
		assertEquals(500, properties.path("source").path("maxLength").asInt());
		assertUncheckedWord(properties.path("source"));
	}

	/** brokerage-agreement BR-9, E-18: the owner's word is recorded as it came, also through a channel nobody can check. */
	private static void assertUncheckedWord(JsonNode source) {
		String text = source.path("description").asString();
		assertTrue(text.contains("who passed on the owner's word and how"), text);
		assertTrue(text.contains("recorded as staff entered it, without a check"), text);
		assertFalse(text.contains("how it was checked"), text);
	}

	/**
	 * E05-S9b spec 4.2, S9b-D4, S9b-D8, API-1: the detail's three new properties are in no required list, the record's
	 * schema lists its closed values and no user id, and the photo answer says that each item is answered on its own.
	 */
	@Test
	void openApi_detailPhotoConsent_fieldsAndSchemas() {
		JsonNode schemas = contract.path("components").path("schemas");
		JsonNode detail = schemas.path("BrokerageAgreementDetail");
		assertTrue(detail.path("required").isMissingNode(), detail.toString());
		JsonNode properties = detail.path("properties");
		assertEquals("array", properties.path("photoConsentWithdrawals").path("type").asString());
		assertEquals("#/components/schemas/BrokerageAgreementPhotoConsentWithdrawal",
				properties.path("photoConsentWithdrawals").path("items").path("$ref").asString());
		assertEquals("boolean", properties.path("morePhotoConsentWithdrawals").path("type").asString());
		assertEquals("boolean", properties.path("viewerMayRecordPhotoConsentWithdrawal").path("type").asString());

		JsonNode record = schemas.path("BrokerageAgreementPhotoConsentWithdrawal");
		assertTrue(record.isObject(), schemas.toString());
		assertTrue(record.path("required").isMissingNode(), record.toString());
		JsonNode fields = record.path("properties");
		assertEquals(List.of("channel", "recordedAt", "reportedOn", "source", "type"),
				names(fields).stream().sorted().toList());
		assertEquals("[\"INTERIOR\",\"EXTERIOR\",\"BOTH\"]", fields.path("type").path("enum").toString());
		assertEquals("[\"PHONE_CALL\",\"IN_PERSON\",\"MESSAGE\",\"EMAIL\",\"OTHER\"]",
				fields.path("channel").path("enum").toString());
		assertEquals("date", fields.path("reportedOn").path("format").asString());
		assertEquals("date-time", fields.path("recordedAt").path("format").asString());
		assertEquals("string", fields.path("source").path("type").asString());
		assertUncheckedWord(fields.path("source"));

		String photo = schemas.path("BrokerageAgreementAdvertisingPhotoConsent").path("description").asString("");
		assertTrue(photo.contains("Each item is answered on its own: after a withdrawal the exterior may be on while the"
				+ " interior is off"), photo);
	}

	/** A staff command operation: its one method, id, tag, bearerAuth, request schema and seven answers. */
	private JsonNode commandOperation(String path, String operationId, String requestSchema) {
		assertEquals(List.of("post"), names(contract.path("paths").path(path)), path);
		JsonNode post = contract.path("paths").path(path).path("post");
		assertEquals(operationId, post.path("operationId").asString());
		assertEquals(List.of("post " + path), operationsWithId(operationId));
		assertEquals("[\"Brokerage agreement\"]", post.path("tags").toString());
		assertEquals("[{\"bearerAuth\":[]}]", post.path("security").toString(), post.toString());
		assertEquals("#/components/schemas/" + requestSchema,
				post.path("requestBody").path("content").path("application/json").path("schema").path("$ref").asString());
		JsonNode responses = post.path("responses");
		assertEquals(List.of("204", "400", "401", "403", "404", "409", "413", "500", "503"),
				names(responses).stream().sorted().toList(),
				path);
		assertTrue(responses.path("204").path("content").isMissingNode(), responses.path("204").toString());
		for (String status : List.of("400", "401", "403", "404", "409", "413", "500", "503")) {
			assertEquals("#/components/schemas/ErrorResponse", schemaRef(responses.path(status)), path + " " + status);
		}
		assertTrue(responses.path("404").path("description").asString().contains("NOT_FOUND"), path);
		assertTrue(responses.path("500").path("description").asString().contains("INTERNAL_ERROR"), path);
		return post;
	}

	private List<String> operationsWithId(String operationId) {
		List<String> withTheId = new ArrayList<>();
		contract.path("paths").properties().forEach(entry -> entry.getValue().properties().forEach(operation -> {
			if (operationId.equals(operation.getValue().path("operationId").asString())) {
				withTheId.add(operation.getKey() + " " + entry.getKey());
			}
		}));
		return withTheId;
	}

	private static Map<String, JsonNode> parameters(JsonNode operation) {
		Map<String, JsonNode> parameters = new java.util.LinkedHashMap<>();
		operation.path("parameters").forEach(parameter -> parameters.put(parameter.path("name").asString(), parameter));
		return parameters;
	}

	private static void assertIntegerParameter(JsonNode parameter, int minimum, int maximum, int defaultValue) {
		JsonNode schema = parameter.path("schema");
		assertEquals("integer", schema.path("type").asString(), parameter.toString());
		assertEquals("int32", schema.path("format").asString(), parameter.toString());
		assertEquals(minimum, schema.path("minimum").asInt(), parameter.toString());
		assertEquals(maximum, schema.path("maximum").asInt(), parameter.toString());
		assertEquals(defaultValue, schema.path("default").asInt(-1), parameter.toString());
	}

	private static void assertNullableRef(String schema, JsonNode property) {
		assertEquals("[{\"$ref\":\"#/components/schemas/" + schema + "\"},{\"type\":\"null\"}]",
				property.path("anyOf").toString(), property.toString());
	}

	private static void assertBounds(JsonNode property, long minimum, long maximum, boolean nullable) {
		assertEquals(minimum, property.path("minimum").asLong(), property.toString());
		assertEquals(maximum, property.path("maximum").asLong(), property.toString());
		assertEquals(nullable, property.path("type").toString().contains("null"), property.toString());
	}

	private static List<String> requiredOf(JsonNode schema) {
		List<String> required = new ArrayList<>();
		schema.path("required").forEach(field -> required.add(field.asString()));
		return required.stream().sorted().toList();
	}

	private static List<String> names(JsonNode node) {
		List<String> names = new ArrayList<>();
		node.properties().forEach(entry -> names.add(entry.getKey()));
		return names;
	}

	/** The schema reference of an answer's one content type. */
	private static String schemaRef(JsonNode response) {
		List<JsonNode> contents = new ArrayList<>();
		response.path("content").forEach(contents::add);
		assertEquals(1, contents.size(), response.toString());
		return contents.get(0).path("schema").path("$ref").asString();
	}
}
