package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Who counts as having worked a lead, and so checks nothing there (property-create intake spec 4.3, paper-owner spec 5.2, PL-50).
 * People confirm with an account of their own while they have no role; some join the staff later. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class WorkedLeadApiPostgresTest extends OldConfirmationApiTestBase {

	/** The accounts that joined the staff, which leave it after the test: other classes count the checkers of this database. */
	private final List<String> joined = new ArrayList<>();

	@Override
	String phonePrefix() {
		return "0380";
	}

	@AfterEach
	void leaveTheStaff() {
		joined.forEach(user -> jdbc.update("delete from user_roles where user_id = ?", user));
		joined.clear();
	}

	/** The account gets this role on top of what it has, and signs in again. */
	private TestUser joins(TestUser account, String role) throws Exception {
		assertEquals(1, jdbc.update("insert into user_roles (user_id, role_id) select ?, id from roles where name = ?",
				account.userId(), role));
		joined.add(account.userId());
		return api.logIn(new TestUser(account.userId(), account.username(), passwordOf(account)));
	}

	// ==================== the leads ====================

	/** A house whose lead asked this account to confirm; nobody confirmed. */
	private Passed askedOnly(String text, TestUser account) throws Exception {
		Passed passed = selectedHouse(text);
		onAccountPath(() -> issued(passed.leadId(), address(account)));
		return passed;
	}

	/** The lead asks one more account, which confirms. */
	private Confirmed confirmedNext(Passed passed) throws Exception {
		TestUser account = owner();
		Issued issued = onAccountPath(() -> {
			Issued next = issued(passed.leadId(), address(account));
			confirmed(account, next);
			return next;
		});
		return new Confirmed(passed, account, issued.requestId(), proofOf(issued), null);
	}

	/** Evidence of a record of its own, accepted two hours ago on the intake of this lead. */
	private String acceptedBefore(Passed passed) {
		return paperOwners().accepted(intakeId(passed.leadId()), paperOwners().record(recordPhone()),
				Instant.now().minusSeconds(7200));
	}

	private Passed recordedOnPaper(Passed passed) throws Exception {
		recorded(passed.leadId(), NAME, recordPhone());
		return passed;
	}

	// ==================== the checks, each of them allowed ====================

	/** They read the context of the account's confirmation and ask for its phrase; on the other lead they refuse it. */
	private void assertChecksAccounts(TestUser checker, String leadId, String otherLeadId) throws Exception {
		onAccountPath(() -> {
			SurveyApiTestSupport.ok(context(checker, leadId));
			started(checker, leadId);
			SurveyApiTestSupport.ok(refuse(checker, otherLeadId, proofIdOf(otherLeadId), "Somebody else answered",
					versionOf(checker, otherLeadId)));
			return null;
		});
	}

	/** They read the context of the evidence and accept it; on the other lead they refuse it. */
	private void assertChecksPaper(TestUser checker, String leadId, String otherLeadId) throws Exception {
		acceptedRightNow(checker, leadId);
		paperRefused(checker, otherLeadId, "OTHER_PERSON");
	}

	private List<String> casesListed(TestUser reader, String status) throws Exception {
		List<String> listed = new ArrayList<>();
		int total = 1;
		for (int page = 0; page * 50 < total; page++) {
			Result answer = api.get(reader, CASES + "?status=" + status + "&size=50&page=" + page);
			SurveyApiTestSupport.ok(answer);
			total = answer.body().path("totalElements").asInt();
			for (JsonNode item : answer.body().path("items")) {
				listed.add(item.path("caseId").asString());
			}
		}
		return listed;
	}

	// ==================== who may check ====================

	/** A request that nobody confirmed excludes nobody, also when another account confirmed the lead. */
	@Test
	void check_byWhoWasOnlyAsked_ok() throws Exception {
		TestUser asked = owner();
		List<Passed> ofAccounts = List.of(askedOnly("Asked Account", asked), askedOnly("Asked Account Refused", asked));
		for (Passed passed : ofAccounts) {
			confirmedNext(passed);
		}
		Passed onPaper = askedOnly("Asked Paper", asked);
		confirmedNext(onPaper);
		recordedOnPaper(onPaper);
		Passed refused = recordedOnPaper(askedOnly("Asked Paper Refused", asked));
		Passed contact = askedOnly("Asked Contact", asked);
		String accepted = acceptedBefore(contact);
		leadPhone(contact.leadId(), (String) party(partyOf(contact.leadId())).get("phone"));
		phoneReleased(admin, contact.leadId());
		Passed side = askedOnly("Asked Side", asked);
		acceptedBefore(side);
		String caseId = openCase(side.leadId(), home("Asked Side Home"));

		assertChecksAccounts(joins(asked, "SALE_LEADER"), ofAccounts.getFirst().leadId(), ofAccounts.getLast().leadId());

		TestUser checker = joins(asked, "SALES_MANAGER");
		assertChecksPaper(checker, onPaper.leadId(), refused.leadId());
		SurveyApiTestSupport.ok(answerOldConfirmations(checker, onPaper.leadId(),
				oldConfirmations(latestEvidence(onPaper.leadId()), "AGREED")));
		paperCancelled(checker, onPaper.leadId());
		SurveyApiTestSupport.ok(restoreLeadPhone(checker, contact.leadId(), leadPhoneRestoration(accepted)));
		contactChanged(admin, contact.leadId(), null, recordPhone());
		contactRechecked(checker, contact.leadId(), "NEW_CONTACT");
		assertTrue(casesListed(checker, "OPEN").contains(caseId));
		SurveyApiTestSupport.ok(api.get(checker, CASES + "/" + caseId));
		SurveyApiTestSupport.ok(decide(checker, caseId, decision(caseId, "SAME_ASSET", null, OTHER)));
	}

	/** Also of the same home, which came from the lead that they confirmed. */
	@Test
	void check_byWhoConfirmedAnotherLead_ok() throws Exception {
		TestUser account = owner();
		String street = unique("Confirmed Another");
		Passed own = house(street);
		onAccountPath(() -> createdHouse(own, account));
		List<Passed> others = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			Passed passed = house(street);
			selected(passed.leadId(), passed.spaceIds());
			others.add(passed);
		}
		confirmedNext(others.get(0));
		confirmedNext(others.get(1));
		recordedOnPaper(others.get(2));
		recordedOnPaper(others.get(3));

		assertChecksAccounts(joins(account, "SALE_LEADER"), others.get(0).leadId(), others.get(1).leadId());
		assertChecksPaper(joins(account, "SALES_MANAGER"), others.get(2).leadId(), others.get(3).leadId());
	}
}
