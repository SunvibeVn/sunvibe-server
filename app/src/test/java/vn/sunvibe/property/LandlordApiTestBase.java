package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What the API tests of the paper path share (property-create paper-owner spec 4.8, 7): the intake tests' users and calls
 * with the paper switch on, and the ports of {@link LandlordTestPorts}. One more Spring context for all of them. Needs Docker.
 */
@Import(LandlordTestPorts.Config.class)
abstract class LandlordApiTestBase extends IntakeApiTestBase {

	/** The version of the questions a checker asks. */
	static final String QUESTIONS = "landlord-check-2027-01";
	/** The access log rows of a check. */
	static final String READ = "PAPER_CHECK_READ";
	static final String DENIED = "PAPER_CHECK_DENIED";
	static final String UNKNOWN_ID = "01UNKN0WN00000000000000000";

	@Autowired
	LandlordTestPorts ports;

	@Autowired
	PlatformTransactionManager transactionManager;

	final ExecutorService executor = Executors.newCachedThreadPool();

	/** The users of this class: its attempts are forgotten before each test, its records after the class. */
	private final List<String> users = new ArrayList<>();

	/** The attempts count for a user over an hour, and a class has one Sale: each test starts without any. */
	@BeforeEach
	void forgetAttempts() {
		for (String user : usersOfClass()) {
			jdbc.update("delete from inventory_access_logs where user_id = ? and action in ('LANDLORD_EVIDENCE_TRIED',"
					+ " 'LANDLORD_CONTACT_TRIED')", user);
		}
	}

	@AfterEach
	void resetPorts() {
		ports.reset();
	}

	/** Runs before the clean-up of the base, which deletes the records it was handed. */
	@AfterAll
	void handOverRecords() {
		for (String user : usersOfClass()) {
			deleteAfterClass(jdbc.queryForList("select id from landlord_parties where created_by_user_id = ?", String.class, user));
		}
	}

	@AfterAll
	void stopExecutor() {
		executor.shutdownNow();
	}

	private List<String> usersOfClass() {
		List<String> all = new ArrayList<>(users);
		for (TestUser user : List.of(sale, otherSale, leader, manager, admin)) {
			all.add(user.userId());
		}
		return all;
	}

	/** A staff member with these roles, one of the users of this class. */
	TestUser staff(String fullName, String... roles) throws Exception {
		TestUser user = survey.user(fullName, roles);
		users.add(user.userId());
		return user;
	}

	/** Runs the helper of an account's flow, which an intake on the paper path refuses; its rows keep their path (4.8). */
	<T> T onAccountPath(Callable<T> accountFlow) throws Exception {
		ports.paperPath(false);
		try {
			return accountFlow.call();
		} finally {
			ports.paperPath(true);
		}
	}

	/** A house with its space selected and no owner work yet. */
	Passed selectedHouse(String text) throws Exception {
		Passed passed = house(unique(text));
		selected(passed.leadId(), passed.spaceIds());
		return passed;
	}

	String intakeId(String leadId) {
		return (String) intakeRow(leadId).get("id");
	}

	// ==================== recording ====================

	/** What the assignee types about this landlord, as a whole body. */
	static Map<String, Object> evidence(String fullName, String phone, Long expectedVersion) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("fullName", fullName);
		body.put("phone", phone);
		body.put("documentType", "TITLE_CERTIFICATE");
		body.put("documentDate", "2020-05-04");
		body.put("fileReference", "HS-2026-00012");
		body.put("expectedVersion", expectedVersion);
		return body;
	}

	Result record(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.put(caller, base(leadId) + "/landlord-evidence", body);
	}

	/** The assignee records this landlord on the block as it is now. */
	Result record(String leadId, String fullName, String phone) throws Exception {
		return record(sale, leadId, evidence(fullName, phone, versionOf(sale, leadId)));
	}

	/** The same; the answer must be 200. */
	JsonNode recorded(String leadId, String fullName, String phone) throws Exception {
		Result answer = record(leadId, fullName, phone);
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	Result landlord(TestUser caller, String leadId) throws Exception {
		return api.get(caller, base(leadId) + "/landlord");
	}

	/** The record of this accepted evidence, as a manager may ask for it. */
	Result landlord(TestUser caller, String leadId, String proofId) throws Exception {
		return api.get(caller, base(leadId) + "/landlord?proofId=" + proofId);
	}

	JsonNode landlordOk(TestUser caller, String leadId) throws Exception {
		Result answer = landlord(caller, leadId);
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	// ==================== the check ====================

	Result checkContext(TestUser caller, String leadId) throws Exception {
		return api.get(caller, base(leadId) + "/paper-check-context");
	}

	/** What this checker reads before a call; the answer must be 200. */
	JsonNode checkContextOk(TestUser caller, String leadId) throws Exception {
		Result answer = checkContext(caller, leadId);
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** A meeting with the landlord, as a whole body of an acceptance; a minute ago. */
	static Map<String, Object> meeting(String proofId, long landlordVersion, long expectedVersion) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("landlordVersion", landlordVersion);
		body.put("method", "IN_PERSON");
		body.put("contactedAt", Instant.now().minusSeconds(60).toString());
		body.put("leadSentBy", "LANDLORD");
		body.put("nameMatchesPaper", true);
		body.put("questionVersion", QUESTIONS);
		body.put("basis", "Met the landlord with the original paper");
		body.put("expectedVersion", expectedVersion);
		return body;
	}

	/** The same about the evidence that a checker has just read; asked about the lead's stopped home, the landlord wants it let. */
	static Map<String, Object> meeting(JsonNode context) {
		Map<String, Object> body = meeting(context.path("proofId").asString(), context.path("landlordVersion").asLong(),
				context.path("version").asLong());
		if (context.path("returnAfterWithdrawal").path("ownHome").asBoolean(false)) {
			body.put("stillWantsAdvertising", true);
		}
		return body;
	}

	/** A call instead of the meeting. */
	static Map<String, Object> call(JsonNode context, String leadSentBy, String... numbersUsed) {
		Map<String, Object> body = meeting(context);
		body.put("method", "CALL");
		body.put("numbersUsed", List.of(numbersUsed));
		body.put("leadSentBy", leadSentBy);
		body.put("basis", "Called the landlord");
		return body;
	}

	Result accept(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.post(caller, base(leadId) + "/paper-check", body);
	}

	/** This checker met the landlord of the evidence that waits; the answer must be 200. */
	JsonNode accepted(TestUser caller, String leadId) throws Exception {
		Result answer = accept(caller, leadId, meeting(checkContextOk(caller, leadId)));
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** The evidence is refused for this reason, as a whole body. */
	static Map<String, Object> refusal(String proofId, String reason, long expectedVersion) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("reason", reason);
		body.put("leadSentBy", "NOT_ASKED");
		body.put("basis", "The checker noted this");
		body.put("expectedVersion", expectedVersion);
		return body;
	}

	static Map<String, Object> refusal(JsonNode context, String reason) {
		return refusal(context.path("proofId").asString(), reason, context.path("version").asLong());
	}

	Result refusePaper(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.post(caller, base(leadId) + "/paper-check/refusal", body);
	}

	/** This checker refuses the evidence that waits; the answer must be 200. */
	JsonNode paperRefused(TestUser caller, String leadId, String reason) throws Exception {
		Result answer = refusePaper(caller, leadId, refusal(checkContextOk(caller, leadId), reason));
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** An acceptance is cancelled, as a whole body. */
	static Map<String, Object> cancellation(String proofId, long landlordVersion, long expectedVersion) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("landlordVersion", landlordVersion);
		body.put("basis", "The call reached another person");
		body.put("expectedVersion", expectedVersion);
		return body;
	}

	static Map<String, Object> cancellation(JsonNode context) {
		return cancellation(context.path("proofId").asString(), context.path("landlordVersion").asLong(),
				context.path("version").asLong());
	}

	Result cancelPaper(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.post(caller, base(leadId) + "/paper-check/cancellation", body);
	}

	/** This checker cancels the latest acceptance; the answer must be 200. */
	JsonNode paperCancelled(TestUser caller, String leadId) throws Exception {
		Result answer = cancelPaper(caller, leadId, cancellation(checkContextOk(caller, leadId)));
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** What a check path does for this caller about evidence of the lead. */
	interface CheckCall {
		Result send(TestUser caller, String leadId, String proofId) throws Exception;
	}

	/** Every path of a landlord's check: its command, sent with versions that are never the current ones, so it stores nothing. */
	Map<String, CheckCall> checkPaths() {
		Map<String, CheckCall> paths = new LinkedHashMap<>();
		paths.put("paper-check-context", (caller, leadId, proofId) -> checkContext(caller, leadId));
		paths.put("paper-check", (caller, leadId, proofId) -> accept(caller, leadId, meeting(proofId, 99, 99)));
		paths.put("paper-check/refusal", (caller, leadId, proofId) -> refusePaper(caller, leadId, refusal(proofId, "OTHER", 99)));
		paths.put("paper-check/cancellation", (caller, leadId, proofId) -> cancelPaper(caller, leadId, cancellation(proofId, 99, 99)));
		// It has no version; without an account on the lead there is nothing to answer about
		paths.put("paper-check/old-confirmations", (caller, leadId, proofId) -> answerOldConfirmations(caller, leadId,
				oldConfirmations(proofId, "AGREED")));
		return paths;
	}

	/** The landlord of this evidence, met right now, says this about the accounts that once confirmed the lead, as a whole body. */
	static Map<String, Object> oldConfirmations(String proofId, String answer) {
		boolean asked = !"IN_DOUBT".equals(answer);
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("answer", answer);
		body.put("confirmedBy", "NOT_KNOWN");
		if (asked) {
			body.put("method", "IN_PERSON");
			body.put("contactedAt", Instant.now().toString());
		}
		body.put("leadSentBy", asked ? "LANDLORD" : "NOT_ASKED");
		body.put("questionVersion", "old-confirmations-2027-01");
		body.put("basis", "Asked who had confirmed before");
		return body;
	}

	Result answerOldConfirmations(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.post(caller, base(leadId) + "/paper-check/old-confirmations", body);
	}

	// ==================== a correction and the contact ====================

	/** The commands of a manager about a landlord, by path, each with its method: who is refused by role never gets to the body. */
	static final Map<String, String> MANAGER_PATHS = managerPaths();

	private static Map<String, String> managerPaths() {
		Map<String, String> paths = new LinkedHashMap<>();
		paths.put("landlord-evidence/corrections", "POST");
		paths.put("landlord/contact", "PUT");
		paths.put("landlord/phone-release", "POST");
		paths.put("landlord/lead-phone-restoration", "POST");
		paths.put("landlord/contact-check", "POST");
		return paths;
	}

	/** What the paper of the same landlord says after all, as a whole body. */
	static Map<String, Object> correction(String proofId, long landlordVersion, Long expectedVersion) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("fullName", "Nguyễn Thị Sửa");
		body.put("documentType", "SALE_CONTRACT");
		body.put("documentDate", "2021-03-09");
		body.put("fileReference", "HS-2026-00034");
		body.put("landlordVersion", landlordVersion);
		body.put("expectedVersion", expectedVersion);
		return body;
	}

	/** The same about the evidence in force on the lead's current intake, with the versions as they are now. */
	Map<String, Object> correction(String leadId) throws Exception {
		return correction(proofInForce(leadId), (Long) party(partyOf(leadId)).get("version"), versionOf(leader, leadId));
	}

	Result correct(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.post(caller, base(leadId) + "/landlord-evidence/corrections", body);
	}

	/** This manager corrects the evidence in force; the answer must be 200. Answers the id of the new evidence. */
	String corrected(TestUser caller, String leadId) throws Exception {
		SurveyApiTestSupport.ok(correct(caller, leadId, correction(leadId)));
		return proofInForce(leadId);
	}

	/** The landlord of this accepted evidence, with the version and the homes that a manager would have read just now. */
	Map<String, Object> aboutLandlord(String proofId) {
		Object party = proofRow(proofId).get("party_id");
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("landlordVersion", party(party).get("version"));
		body.put("affectedProperties", ownersOf(party).size());
		body.put("deadEndConfirmed", false);
		return body;
	}

	/** This name and phone are what a manager types now, as a whole body; null leaves the value as it is. */
	Map<String, Object> contact(String proofId, String fullName, String phone) {
		return with(with(aboutLandlord(proofId), "fullName", fullName), "phone", phone);
	}

	Result changeContact(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.put(caller, base(leadId) + "/landlord/contact", body);
	}

	/** This manager changes the contact of the landlord whose evidence is in force, whoever is left; the answer must be 200. */
	JsonNode contactChanged(TestUser caller, String leadId, String fullName, String phone) throws Exception {
		Result answer = changeContact(caller, leadId,
				with(contact(proofInForce(leadId), fullName, phone), "deadEndConfirmed", true));
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** The landlord of this accepted evidence gives up the phone, as a whole body. */
	Map<String, Object> phoneRelease(String proofId) {
		return with(aboutLandlord(proofId), "basis", "The number belongs to somebody else now");
	}

	Result releasePhone(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.post(caller, base(leadId) + "/landlord/phone-release", body);
	}

	/** This manager releases the phone of the landlord whose evidence is in force, whoever is left; the answer must be 200. */
	JsonNode phoneReleased(TestUser caller, String leadId) throws Exception {
		Result answer = releasePhone(caller, leadId, with(phoneRelease(proofInForce(leadId)), "deadEndConfirmed", true));
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** The own phone of the lead of this evidence counts again, as a whole body. */
	Map<String, Object> leadPhoneRestoration(String proofId) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("landlordVersion", party(proofRow(proofId).get("party_id")).get("version"));
		body.put("basis", "The owner of the lead answered on it");
		return body;
	}

	Result restoreLeadPhone(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.post(caller, base(leadId) + "/landlord/lead-phone-restoration", body);
	}

	/** A checker meets the landlord of this accepted evidence right now about the contact, as a whole body. */
	Map<String, Object> contactCheck(String proofId, String outcome) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("landlordVersion", party(proofRow(proofId).get("party_id")).get("version"));
		body.put("outcome", outcome);
		body.put("method", "IN_PERSON");
		body.put("contactedAt", Instant.now().toString());
		body.put("leadSentBy", "LANDLORD");
		body.put("nameMatchesPaper", true);
		body.put("questionVersion", QUESTIONS);
		body.put("basis", "Met the landlord about the new contact");
		return body;
	}

	/** A call instead of the meeting. */
	Map<String, Object> contactCall(String proofId, String outcome, String leadSentBy, String... numbersUsed) {
		Map<String, Object> body = contactCheck(proofId, outcome);
		body.put("method", "CALL");
		body.put("numbersUsed", List.of(numbersUsed));
		body.put("leadSentBy", leadSentBy);
		return body;
	}

	/** The checker heard that staff sent the lead, and nothing else, as a whole body. */
	Map<String, Object> staffSentLead(String proofId) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("proofId", proofId);
		body.put("landlordVersion", party(proofRow(proofId).get("party_id")).get("version"));
		body.put("outcome", "STAFF_SENT_LEAD");
		body.put("basis", "The landlord knows a member of staff");
		return body;
	}

	Result checkContact(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.post(caller, base(leadId) + "/landlord/contact-check", body);
	}

	/** This checker meets the landlord whose evidence is in force about the contact; the answer must be 200. */
	JsonNode contactRechecked(TestUser caller, String leadId, String outcome) throws Exception {
		Result answer = checkContact(caller, leadId, contactCheck(proofInForce(leadId), outcome));
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** This phone is the one that the owner of the lead left. */
	void leadPhone(String leadId, String phone) {
		assertEquals(1, jdbc.update("update owner_leads set phone_normalized = ? where id = ?", phone, leadId));
	}

	/** The verification of the OWNER row of each home of this record. */
	Map<String, String> ownersOf(Object party) {
		Map<String, String> states = new TreeMap<>();
		jdbc.queryForList("select property_id, verification_state from property_ownerships where party_id = ? and relation_type ="
				+ " 'OWNER'", party).forEach(row -> states.put((String) row.get("property_id"), (String) row.get("verification_state")));
		return states;
	}

	// ==================== a withdrawal ====================

	/** The landlord withdraws the home of a lead, as a whole body: they said so on the phone yesterday. */
	static Map<String, Object> withdrawal(Long expectedVersion) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("scope", "PROPERTY");
		body.put("toldOn", today().minusDays(1).toString());
		body.put("channel", "PHONE_CALL");
		body.put("informant", "LANDLORD");
		body.put("expectedVersion", expectedVersion);
		return body;
	}

	Result withdrawLandlord(TestUser caller, String leadId, Map<String, Object> body) throws Exception {
		return api.post(caller, base(leadId) + "/landlord-withdrawals", body);
	}

	/** What this caller reads before a withdrawal on the lead. */
	Result withdrawals(TestUser caller, String leadId) throws Exception {
		return api.get(caller, base(leadId) + "/landlord-withdrawals");
	}

	/** The same, about another accepted evidence of the lead than its latest. */
	Result withdrawals(TestUser caller, String leadId, String proofId) throws Exception {
		return api.get(caller, base(leadId) + "/landlord-withdrawals?proofId=" + proofId);
	}

	JsonNode withdrawalsOk(TestUser caller, String leadId) throws Exception {
		Result answer = withdrawals(caller, leadId);
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** This caller records it on the block as it is now; the answer must be 200. */
	JsonNode homeWithdrawn(TestUser caller, String leadId) throws Exception {
		Result answer = withdrawLandlord(caller, leadId, withdrawal(versionOf(caller, leadId)));
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** The landlord of this accepted evidence stops everything, as a whole body with the record and its homes as they are now. */
	Map<String, Object> landlordStop(String proofId, Long expectedVersion) {
		Object party = proofRow(proofId).get("party_id");
		Map<String, Object> body = withdrawal(expectedVersion);
		body.put("scope", "LANDLORD");
		body.put("proofId", proofId);
		body.put("landlordVersion", party(party).get("version"));
		body.put("affectedProperties", count("select count(*) from property_ownerships where party_id = ? and relation_type ="
				+ " 'OWNER'", party));
		return body;
	}

	/** This caller records the stop on the lead, by its accepted evidence; the answer must be 200. */
	JsonNode everyHomeStopped(TestUser caller, String leadId, String proofId) throws Exception {
		Result answer = withdrawLandlord(caller, leadId, landlordStop(proofId, versionOf(caller, leadId)));
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	/** This checker meets the landlord right now, after whatever the landlord said before; the answer must be 200. */
	JsonNode acceptedRightNow(TestUser caller, String leadId) throws Exception {
		Result answer = accept(caller, leadId, with(meeting(checkContextOk(caller, leadId)), "contactedAt", Instant.now().toString()));
		SurveyApiTestSupport.ok(answer);
		return answer.body();
	}

	String homeCode(String propertyId) {
		return jdbc.queryForObject("select property_code from properties where id = ?", String.class, propertyId);
	}

	/** New evidence of this landlord on the result of the lead, checked now, and the result restored with it. */
	void returned(String leadId, String fullName, String phone) throws Exception {
		recorded(leadId, fullName, phone);
		acceptedRightNow(manager, leadId);
		SurveyApiTestSupport.ok(sendRestoration(leadId));
	}

	void assertPaperState(String state, String leadId) throws Exception {
		assertEquals(state, blockOk(sale, leadId).path("paperOwner").path("state").asString(), leadId);
	}

	/** An account confirms on this lead and withdraws by itself; answers when. */
	Instant withdrawnByAccount(Passed passed) throws Exception {
		TestUser account = owner();
		return onAccountPath(() -> {
			Issued issued = proved(passed, account);
			assertEquals(204, withdraw(account, issued.requestId(), passwordOf(account)).status());
			return jdbc.queryForObject("select withdrawn_at from inventory_owner_proofs where request_id = ?", Timestamp.class,
					issued.requestId()).toInstant();
		});
	}

	/** The withdrawals that staff recorded on this lead, the oldest first. */
	List<Map<String, Object>> withdrawalsOf(String leadId) {
		return jdbc.queryForList("select * from inventory_owner_withdrawals where lead_id = ? order by recorded_at, id", leadId);
	}

	/** The History entries that say this lead's result was suspended, the oldest first. */
	List<Map<String, Object>> suspensionsInHistory(String leadId) {
		return jdbc.queryForList("select * from owner_lead_activities where lead_id = ? and type = 'INVENTORY_INTAKE_SUSPENDED'"
				+ " order by occurred_at, id", leadId);
	}

	int notices(TestUser account, String kind) {
		return count("select count(*) from auth_email_notifications where user_id = ? and kind = ?", account.userId(), kind);
	}

	/** Why the lead's result as a whole does not go on; what holds single units is not in it. */
	static Set<String> readinessReasons(JsonNode block) {
		Set<String> reasons = new TreeSet<>();
		block.path("readiness").path("reasons").forEach(reason -> reasons.add(reason.asString()));
		return reasons;
	}

	/** The result of the lead goes on, and so does each of its units. */
	boolean usable(String leadId) throws Exception {
		JsonNode readiness = blockOk(leader, leadId).path("readiness");
		boolean usable = "USABLE".equals(readiness.path("state").asString());
		for (JsonNode unit : readiness.path("units")) {
			usable &= unit.path("usable").asBoolean(false);
		}
		return usable;
	}

	Map<String, Object> proofRow(Object id) {
		return jdbc.queryForMap("select * from inventory_owner_proofs where id = ?", id);
	}

	Result sendRestoration(String leadId) throws Exception {
		return api.post(sale, base(leadId) + "/restoration", Map.of("expectedVersion", versionOf(sale, leadId)));
	}

	/** A manager closes the lead. */
	void closed(String leadId) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("toStatus", "WITHDRAWN");
		body.put("expectedVersion", survey.version(leadId));
		body.put("reason", "Told by the owner");
		SurveyApiTestSupport.ok(api.post(leader, LEADS + "/" + leadId + "/status-changes", body));
	}

	// ==================== the steps after an acceptance ====================

	/** Every space of the survey selected, and the evidence of this landlord recorded by the Sale and accepted by the manager. */
	void acceptedEvidence(Passed passed, String fullName, String phone) throws Exception {
		selected(passed.leadId(), passed.spaceIds());
		recorded(passed.leadId(), fullName, phone);
		accepted(manager, passed.leadId());
	}

	/** What a preview and a completion need on top: a target that is created, and today's availability. */
	void readyToComplete(Passed passed) throws Exception {
		SurveyApiTestSupport.ok(createTarget(passed.leadId(), null));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
	}

	/** The same for the one unit of a home that exists. */
	void readyToLink(Passed passed, String propertyId) throws Exception {
		SurveyApiTestSupport.ok(linkTarget(passed.leadId(), propertyId, passed.spaceIds(), List.of(unitOf(propertyId))));
		available(passed.leadId(), passed.spaceIds(), "VACANT");
	}

	String unitOf(String propertyId) {
		return jdbc.queryForObject("select id from units where property_id = ?", String.class, propertyId);
	}

	String streetOf(String propertyId) {
		return jdbc.queryForObject("select street from properties where id = ?", String.class, propertyId);
	}

	/** The result of a create on this landlord's evidence. */
	JsonNode completedOnPaper(Passed passed, String fullName, String phone) throws Exception {
		acceptedEvidence(passed, fullName, phone);
		readyToComplete(passed);
		return completed(passed.leadId());
	}

	/** A home of one landlord with the results of two leads, each on accepted evidence of its own. */
	record TwoLeads(String street, String home, String party, String phone, Passed first, String firstProof, Passed second,
			String secondProof) {
	}

	/** Both by a call at this time. The rows are those of two account results that the fixture turns into the record's. */
	TwoLeads twoLeadsOneHome(String text, Instant calledAt) throws Exception {
		String street = unique(text);
		Passed first = house(street);
		Passed second = house(street);
		String home = onAccountPath(() -> {
			TestUser account = owner();
			String made = createdHouse(first, account).path("propertyId").asString();
			checked(second, account);
			readyToLink(second, made);
			completed(second.leadId());
			return made;
		});
		String phone = recordPhone();
		String party = paperOwners().record(phone);
		return new TwoLeads(street, home, party, phone, first, paperOwners().paperResult(first.leadId(), party, calledAt), second,
				paperOwners().paperResult(second.leadId(), party, calledAt));
	}

	/** A manager takes the survey back, and a new one passes at another address, so the next selection makes a row of its own. */
	Passed newSurvey(Passed before, String text) throws Exception {
		fixture.requalify(leader, before.checklistId(), "OTHER");
		return fixture.revisit(leader, sale, before.leadId(), "WHOLE", "HOUSE", unique(text), "A1");
	}

	/** The home of the lead's result is surveyed again, and this account, which owns it, takes the lead to one more result there. */
	Passed oneMoreResult(Passed before, TestUser account) throws Exception {
		String home = (String) intakeRow(before.leadId()).get("result_property_id");
		fixture.requalify(leader, before.checklistId(), "OTHER");
		Passed again = fixture.revisit(leader, sale, before.leadId(), "WHOLE", "HOUSE", streetOf(home), "A1");
		return onAccountPath(() -> {
			checked(again, account);
			readyToLink(again, home);
			completed(again.leadId());
			return again;
		});
	}

	/** This confirmation becomes the one of another account, with its request. */
	void confirmedBy(TestUser account, String proofId) {
		jdbc.update("update inventory_owner_requests set target_user_id = ? where id = (select request_id from"
				+ " inventory_owner_proofs where id = ?)", account.userId(), proofId);
		jdbc.update("update inventory_owner_proofs set user_id = ? where id = ?", account.userId(), proofId);
	}

	/** A step of the assignee that asks for a checked proof, sent with this version of the intake. */
	interface StepCall {
		Result send(TestUser caller, Passed passed, Long expectedVersion) throws Exception;
	}

	/** The steps between an acceptance and a preview, in their order, for a home that is created. */
	Map<String, StepCall> laterSteps() {
		Map<String, StepCall> steps = new LinkedHashMap<>();
		steps.put("inventory-search", (caller, passed, version) -> search(caller, passed.leadId(), "q=abc"));
		steps.put("target", (caller, passed, version) -> api.put(caller, base(passed.leadId()) + "/target",
				with(with(Map.of("mode", "CREATE"), "canonicalSpaceId", null), "expectedVersion", version)));
		steps.put("availability", (caller, passed, version) -> api.put(caller, base(passed.leadId()) + "/availability",
				with(Map.of("items", passed.spaceIds().stream()
						.map(id -> availabilityItem(id, "VACANT", today(), "Landlord said so on the phone")).toList()),
						"expectedVersion", version)));
		return steps;
	}

	/** The steps above and the preview: what the gate closes for every reason. */
	Map<String, StepCall> gatedSteps() {
		Map<String, StepCall> steps = laterSteps();
		steps.put("preview", (caller, passed, version) -> preview(caller, passed.leadId()));
		return steps;
	}

	/** The steps above and the completion, which sends the hash that this caller's preview shows, if it shows one. */
	Map<String, StepCall> stepsToAResult() {
		Map<String, StepCall> steps = gatedSteps();
		steps.put("completion", (caller, passed, version) -> {
			Result shown = preview(caller, passed.leadId());
			String hash = shown.status() == 200 ? shown.body().path("previewHash").asString() : "0".repeat(64);
			return complete(caller, passed.leadId(), version, hash);
		});
		return steps;
	}

	/** Each step up to the preview answers 409 with the code and stores nothing. */
	void assertStepsRefused(String code, Passed passed) throws Exception {
		List<Map<String, Object>> before = jdbc.queryForList("select * from inventory_intakes where lead_id = ? order by id",
				passed.leadId());
		for (Map.Entry<String, StepCall> step : gatedSteps().entrySet()) {
			Result answer = step.getValue().send(sale, passed, versionOf(sale, passed.leadId()));
			assertEquals(409, answer.status(), step.getKey() + " " + answer.rawBody());
			assertEquals(code, answer.body().path("code").asString(), step.getKey());
		}
		assertEquals(before, jdbc.queryForList("select * from inventory_intakes where lead_id = ? order by id", passed.leadId()));
	}

	/** This caller goes through each step up to the preview. */
	void assertStepsOpen(TestUser caller, Passed passed) throws Exception {
		for (Map.Entry<String, StepCall> step : gatedSteps().entrySet()) {
			Result answer = step.getValue().send(caller, passed, versionOf(caller, passed.leadId()));
			assertEquals(200, answer.status(), step.getKey() + " " + answer.rawBody());
		}
	}

	/** Makes the user one who ran an assignee command on the lead's current intake. */
	void workedOn(String leadId, TestUser user) {
		jdbc.update("insert into inventory_intake_events (intake_id, actor_user_id, action, occurred_at) values (?, ?, 'SELECTION', ?)",
				intakeId(leadId), user.userId(), Timestamp.from(Instant.now()));
	}

	/** An active Sale has this phone from now on. */
	void becomesStaffPhone(String phone) throws Exception {
		jdbc.update("update users set phone_key = ? where id = ?", phone, staff("Phone Employee", "SALE").userId());
	}

	/** While the body runs, no access log row of this action can be stored. */
	void whileLogFails(String action, Callable<?> body) throws Exception {
		jdbc.execute("create function fail_landlord_access_log() returns trigger language plpgsql as"
				+ " $$ begin raise exception 'Test double: the access log insert failed.'; end $$");
		jdbc.execute("create trigger fail_landlord_access_log before insert on inventory_access_logs for each row"
				+ " when (new.action = '" + action + "') execute function fail_landlord_access_log()");
		try {
			body.call();
		} finally {
			jdbc.execute("drop trigger fail_landlord_access_log on inventory_access_logs");
			jdbc.execute("drop function fail_landlord_access_log()");
		}
	}

	/** Status, headers and body without what is this lead's own: its ids, those of its survey, and the time. */
	static List<Object> comparable(Result answer, Passed passed) {
		Map<String, List<String>> headers = new TreeMap<>(answer.response().headers().map());
		assertNotNull(headers.remove("date"));
		assertNotNull(headers.remove("x-correlation-id"));
		String body = answer.rawBody().replace(passed.leadId(), "LEAD").replace(passed.checklistId(), "REVISION");
		for (int i = 0; i < passed.spaceIds().size(); i++) {
			body = body.replace(passed.spaceIds().get(i), "SPACE-" + i);
		}
		return List.of(answer.status(), headers, body);
	}

	/** The same for a lead with a result: no time, and none of the codes and ids of its home. */
	static String withoutTimes(String text) {
		return text.replaceAll("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z", "TIME")
				.replaceAll("\"(propertyCode|unitCode|unitId)\":\"[^\"]+\"", "\"$1\":OWN");
	}

	String proofInForce(String leadId) {
		return (String) evidenceInForce(leadId).get("id");
	}

	String partyOf(String leadId) {
		return (String) evidenceInForce(leadId).get("party_id");
	}

	/** Every access log row about a landlord's check on this lead, by action. */
	Map<String, Integer> checkRows(String leadId) {
		Map<String, Integer> rows = new TreeMap<>();
		for (String action : List.of(READ, DENIED, "LANDLORD_PHONE_REFUSED")) {
			if (accessRows(leadId, action) > 0) {
				rows.put(action, accessRows(leadId, action));
			}
		}
		return rows;
	}

	void recordedBy(String proofId, TestUser recorder) {
		jdbc.update("update inventory_owner_proofs set recorded_by_user_id = ? where id = ?", recorder.userId(), proofId);
	}

	void voided(String proofId) {
		jdbc.update("update inventory_owner_proofs set voided_at = ? where id = ?", Timestamp.from(Instant.now()), proofId);
	}

	static Map<String, Object> with(Map<String, Object> body, String field, Object value) {
		Map<String, Object> changed = new LinkedHashMap<>(body);
		changed.put(field, value);
		return changed;
	}

	/** Everything a check could change: the lead's intakes and evidence, the record and its history, and the trail of actors. */
	List<Object> storedOf(String leadId) {
		String record = jdbc.queryForObject("select party_id from inventory_owner_proofs where lead_id = ? and party_id is not null"
				+ " order by recorded_at desc, id desc limit 1", String.class, leadId);
		return List.of(jdbc.queryForList("select * from inventory_intakes where lead_id = ? order by id", leadId),
				jdbc.queryForList("select * from inventory_owner_proofs where lead_id = ? order by id", leadId), party(record),
				jdbc.queryForList("select * from landlord_party_history where party_id = ? order by id", record),
				jdbc.queryForList("select e.* from inventory_intake_events e join inventory_intakes i on i.id = e.intake_id"
						+ " where i.lead_id = ? order by e.id", leadId));
	}

	/** This command is refused with the code at these fields, and nothing changes but the log. */
	Result assertNothingStored(int status, String code, String leadId, Callable<Result> command, String... fields) throws Exception {
		List<Object> before = storedOf(leadId);

		Result answer = command.call();

		assertRefused(status, code, answer);
		List<String> named = new ArrayList<>();
		answer.body().path("errors").forEach(error -> named.add(error.path("field").asString()));
		assertEquals(List.of(fields), named, answer.rawBody());
		assertEquals(before, storedOf(leadId));
		return answer;
	}

	/** The latest history entry of the record. */
	Map<String, Object> lastHistory(Object record) {
		return jdbc.queryForMap("select * from landlord_party_history where party_id = ? order by occurred_at desc, id desc limit 1", record);
	}

	/** The evidence in force on the lead's latest row. */
	Map<String, Object> evidenceInForce(String leadId) {
		return jdbc.queryForMap("select * from inventory_owner_proofs where intake_id = ? and withdrawn_at is null and voided_at is"
				+ " null", intakeId(leadId));
	}

	/** The records that have this phone and are not discarded: none or one. */
	List<Map<String, Object>> recordsWith(String phone) {
		return jdbc.queryForList("select * from landlord_parties where phone = ? and discarded_at is null", phone);
	}

	Map<String, Object> party(Object id) {
		return jdbc.queryForMap("select * from landlord_parties where id = ?", id);
	}

	List<String> historyOf(Object partyId) {
		return jdbc.queryForList("select type from landlord_party_history where party_id = ? order by occurred_at, id", String.class,
				partyId);
	}

	int attempts(String leadId) {
		return accessRows(leadId, "LANDLORD_EVIDENCE_TRIED");
	}

	int accessRows(String leadId, String action) {
		return count("select count(*) from inventory_access_logs where lead_id = ? and action = ?", leadId, action);
	}

	/** A row or advisory lock that another connection holds until this is closed. */
	final class Hold implements AutoCloseable {

		private final CountDownLatch held = new CountDownLatch(1);
		private final CountDownLatch release = new CountDownLatch(1);
		private final Future<?> holder;

		Hold(String sql, Object... arguments) throws Exception {
			this(() -> jdbc.query(sql, (RowCallbackHandler) row -> { }, arguments));
		}

		/** @param lock takes the lock on the connection of its transaction */
		Hold(Runnable lock) throws Exception {
			holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
				lock.run();
				held.countDown();
				try {
					release.await(120, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}));
			assertTrue(held.await(30, TimeUnit.SECONDS), "the test never took its lock");
		}

		@Override
		public void close() throws Exception {
			release.countDown();
			holder.get(30, TimeUnit.SECONDS);
		}
	}

	/** Returns once so many commands wait for a lock that somebody else holds. */
	void awaitWaiters(int count) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (System.nanoTime() < deadline) {
			if (count("select count(*) from pg_stat_activity where wait_event_type = 'Lock' and datname = current_database()") >= count) {
				return;
			}
			Thread.sleep(10);
		}
		throw new AssertionError(count + " commands never waited on a lock");
	}

	/** The lock a recording takes on the number it was sent (paper-owner spec 6.1). */
	Hold numberHeld(String phone) throws Exception {
		return new Hold("select pg_advisory_xact_lock(?, hashtext(?))", 0x4C4C504E, phone);
	}
}
