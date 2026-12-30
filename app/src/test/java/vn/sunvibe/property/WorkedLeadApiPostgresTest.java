package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * Who counts as having worked a lead, and so checks nothing there (property-create intake spec 4.3, paper-owner spec 5.2, PL-50).
 * People confirm with an account of their own while they have no role; some join the staff later. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class WorkedLeadApiPostgresTest extends OldConfirmationApiTestBase {

	@Autowired
	private IntakeTrailDomainRepository trail;

	@Autowired
	private StatementCounter counter;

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

	// ==================== who may not ====================

	/** Neither the context of the account's confirmation nor its two commands, which leave the confirmation as it is. */
	private void assertChecksNoAccount(TestUser caller, String leadId, String proofId) throws Exception {
		Map<String, Object> before = proofRow(proofId);
		onAccountPath(() -> {
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED", context(caller, leadId));
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED",
					startCheck(caller, leadId, proofId, "Called the number on the lead", versionOf(manager, leadId)));
			assertRefused(403, "OWNER_CHECK_NOT_ALLOWED",
					refuse(caller, leadId, proofId, "Somebody else answered", versionOf(manager, leadId)));
			return null;
		});
		assertEquals(before, proofRow(proofId));
	}

	private void assertChecksNoPaper(TestUser caller, String leadId) throws Exception {
		assertChecksNoPaper(caller, leadId, "OWNER_CHECK_NOT_ALLOWED");
	}

	/** No path of the check of evidence on paper; the manager reads the context. */
	private void assertChecksNoPaper(TestUser caller, String leadId, String code) throws Exception {
		String proofId = latestEvidence(leadId);
		for (Map.Entry<String, CheckCall> path : checkPaths().entrySet()) {
			Result answer = assertNothingStored(403, code, leadId, () -> path.getValue().send(caller, leadId, proofId));
			assertFalse(answer.rawBody().contains(NAME), path.getKey());
		}
		SurveyApiTestSupport.ok(checkContext(manager, leadId));
	}

	/** Neither the number of the lead given back nor the contact checked; the manager does both. */
	private void assertChecksNoContact(TestUser caller, String leadId, String proofId) throws Exception {
		leadPhone(leadId, (String) party(partyOf(leadId)).get("phone"));
		phoneReleased(admin, leadId);
		assertNothingStored(403, "OWNER_CHECK_NOT_ALLOWED", leadId,
				() -> restoreLeadPhone(caller, leadId, leadPhoneRestoration(proofId)));
		SurveyApiTestSupport.ok(restoreLeadPhone(manager, leadId, leadPhoneRestoration(proofId)));
		contactChanged(admin, leadId, null, recordPhone());
		assertNothingStored(403, "OWNER_CHECK_NOT_ALLOWED", leadId,
				() -> checkContact(caller, leadId, contactCheck(proofId, "NEW_CONTACT")));
		contactRechecked(manager, leadId, "NEW_CONTACT");
	}

	/** How many could still check the contact after the admin changed it. */
	private int checkersLeft(String leadId) throws Exception {
		return landlordOk(admin, leadId).path("managed").path("change").path("checkersLeft").asInt();
	}

	@Test
	void check_byWhoOnceConfirmed_403() throws Exception {
		Confirmed byAccount = confirmed(house(unique("Own Confirmation")));
		assertChecksNoAccount(joins(byAccount.account(), "SALE_LEADER"), byAccount.leadId(), byAccount.proofId());
		assertChecksNoAccount(joins(byAccount.account(), "SALES_MANAGER"), byAccount.leadId(), byAccount.proofId());

		Confirmed onPaper = acceptedOnPaper("Own Confirmation Paper");
		String lead = onPaper.leadId();
		int left = checkersLeft(lead);
		TestUser checker = joins(onPaper.account(), "SALES_MANAGER");
		assertEquals(left, checkersLeft(lead), "one more manager, who could not check here");
		assertChecksNoPaper(checker, lead);
		assertChecksNoContact(checker, lead, proofInForce(lead));
	}

	/** What became of a confirmation. */
	private interface End {
		void of(Confirmed confirmed) throws Exception;
	}

	@Test
	void check_byWhoOnceConfirmed_afterEachEnd_403() throws Exception {
		Map<String, End> ends = new LinkedHashMap<>();
		ends.put("withdrawn by the account", this::heard);
		ends.put("withdrawn by staff", confirmed -> homeWithdrawn(sale, confirmed.leadId()));
		ends.put("voided by a new selection", confirmed -> selected(confirmed.leadId(), confirmed.passed().spaceIds().subList(0, 1)));
		ends.put("refused", confirmed -> onAccountPath(() -> refuse(manager, confirmed.leadId(), confirmed.proofId(),
				"Somebody else answered", versionOf(manager, confirmed.leadId()))));
		ends.put("ended by what the landlord said", confirmed -> {
			recorded(confirmed.leadId(), NAME, recordPhone());
			yes(confirmed.leadId());
		});
		for (Map.Entry<String, End> end : ends.entrySet()) {
			Confirmed confirmed = confirmed(fixture.parts(leader, sale, "WHOLE_BUILDING", unique("Ended Confirmation"), "P101", "P102"));
			String lead = confirmed.leadId();

			end.getValue().of(confirmed);

			assertEquals(0, count("select count(*) from inventory_owner_proofs where id = ? and withdrawn_at is null and voided_at is null"
					+ " and owner_check <> 'REFUSED'", confirmed.proofId()), end.getKey());
			if (count("select count(*) from inventory_owner_proofs where lead_id = ? and party_id is not null", lead) == 0) {
				recorded(lead, NAME, recordPhone());
			}
			TestUser checker = joins(confirmed.account(), "SALES_MANAGER");
			assertChecksNoPaper(checker, lead);
			assertChecksNoAccount(checker, lead, confirmed.proofId());
		}
	}

	/** The contact is that of the landlord, so whoever confirmed any lead of the record checks it from none (spec 5.2). */
	@Test
	void check_byWhoConfirmedALeadOfTheRecord_403() throws Exception {
		Confirmed confirmed = acceptedOnPaper("Confirmed Of The Record");
		String second = selectedHouse("Confirmed Of The Record Second").leadId();
		String proof = paperOwners().accepted(intakeId(second), partyOf(confirmed.leadId()), Instant.now().minusSeconds(60));

		assertChecksNoContact(joins(confirmed.account(), "SALES_MANAGER"), second, proof);
	}

	// ==================== the cases ====================

	/** A house that this account confirmed, now with evidence of a record of its own in force. */
	private Passed confirmedBefore(String text, TestUser account) throws Exception {
		Passed passed = ofAccount(text, account, false);
		acceptedBefore(passed);
		return passed;
	}

	private Passed waitingOne(String text) throws Exception {
		return waiting(text, paperOwners().record(recordPhone()), 7200);
	}

	/** The home of a record whose lead this account had confirmed and completed. */
	private Home homeConfirmedBefore(String text, TestUser account) throws Exception {
		Home made = homeOfAccount(text, account);
		String record = paperOwners().record(recordPhone());
		paperOwners().paperResult(made.leadId(), record, Instant.now().minusSeconds(86_400));
		return new Home(made.propertyId(), record, made.leadId());
	}

	/** Another landlord's home, onto which a lead was completed that this account had confirmed. */
	private Home homeLinkedByConfirmed(String text, TestUser account) throws Exception {
		Home home = home(text);
		Passed linked = house(streetOf(home.propertyId()));
		onAccountPath(() -> proved(linked, account));
		paperOwners().accepted(intakeId(linked.leadId()), home.record(), Instant.now().minusSeconds(7200));
		readyToLink(linked, home.propertyId());
		completed(linked.leadId());
		return home;
	}

	/** Two leads are one home, and one side waits for the other: nobody who ever confirmed the first side checks the one that waits. */
	@Test
	void check_byWhoConfirmedTheFirstSide_403() throws Exception {
		TestUser account = owner();
		List<String> waiting = new ArrayList<>();
		for (Passed first : List.of(ofAccount("First Side Stands", account, true), confirmedBefore("First Side Before", account))) {
			Passed behind = confirmedBefore("First Side Behind", owner());
			paperOwners().pairDecided(intakeId(behind.leadId()), intakeId(first.leadId()));
			waiting.add(behind.leadId());
		}
		TestUser checker = joins(account, "SALES_MANAGER");

		for (String lead : waiting) {
			assertChecksNoPaper(checker, lead, "CASE_NOT_ALLOWED");
		}
	}

	@Test
	void cases_byWhoOnceConfirmed_notListedNotDecided() throws Exception {
		TestUser account = owner();
		Map<String, String> open = new LinkedHashMap<>();
		open.put(openCase(confirmedBefore("Case Asking", account).leadId(), home("Case Asking Home")), null);
		Passed winner = confirmedBefore("Case Winner", account);
		open.put(paperOwners().pairOpen(intakeId(waitingOne("Case Pair").leadId()), intakeId(winner.leadId())),
				intakeId(winner.leadId()));
		Passed tied = waitingOne("Case Origin");
		Home origin = homeConfirmedBefore("Case Origin Home", account);
		String ofOrigin = openCase(tied.leadId(), origin);
		open.put(ofOrigin, null);
		open.put(openCase(waitingOne("Case Linked").leadId(), homeLinkedByConfirmed("Case Linked Home", account)), null);
		String decided = openCase(confirmedBefore("Case Decided", account).leadId(), home("Case Decided Home"));
		paperOwners().ruledSame(decided, null);
		String decidedProof = jdbc.queryForObject("select p.id from inventory_owner_proofs p join inventory_duplicate_cases c on"
				+ " c.intake_id = p.intake_id where c.id = ? and p.voided_at is null", String.class, decided);
		TestUser reader = joins(account, "SALES_MANAGER");

		for (Map.Entry<String, String> each : open.entrySet()) {
			String caseId = each.getKey();
			assertHidden(reader, caseId, "OPEN");
			assertDecisionRefused(403, "CASE_NOT_ALLOWED", reader, caseId, decision(caseId, "SAME_ASSET", each.getValue(), OTHER));
			assertDecisionRefused(403, "CASE_NOT_ALLOWED", reader, caseId, decision(caseId, "DIFFERENT_ASSET", null, null));
		}
		assertHidden(reader, decided, "DECIDED");
		assertHidden(reader, decided, "ANSWER_DUE");
		assertAnswerRefused(403, "CASE_NOT_ALLOWED", reader, decided, ownerAnswer(decided, decidedProof, null, OTHER));

		// They may rule on another case of the lead that waits, and are not told of the one that they may not see
		paperOwners().ruledSame(ofOrigin, null);
		paperOwners().answered(ofOrigin, proofInForce(tied.leadId()), origin.owner(), SAME);
		String second = openCase(tied.leadId(), home("Case Second Home"));
		assertTrue(casesListed(reader, "OPEN").contains(second));
		assertDecisionRefused(409, "INTAKE_STATE", manager, second, decision(second, "SAME_ASSET", null, SAME), "case." + ofOrigin);
		assertDecisionRefused(409, "INTAKE_STATE", reader, second, decision(second, "SAME_ASSET", null, SAME));
	}

	/** The manager finds the case in this list and reads its owners; this reader finds and reads nothing of it. */
	private void assertHidden(TestUser reader, String caseId, String status) throws Exception {
		assertTrue(casesListed(manager, status).contains(caseId), caseId);
		assertFalse(casesListed(reader, status).contains(caseId), caseId);
		assertTrue(api.get(manager, CASES + "/" + caseId).rawBody().contains("Record Holder"), caseId);
		Result answer = api.get(reader, CASES + "/" + caseId);
		assertRefused(403, "CASE_NOT_ALLOWED", answer);
		assertFalse(answer.rawBody().contains("Record Holder"), answer.rawBody());
	}

	// ==================== the reads behind it ====================

	/** Both accounts of a lead and its Sale; evidence on paper names no account, and a request that nobody confirmed none either. */
	@Test
	void actorsOfLeads_confirmersToo_oneStatement() throws Exception {
		Confirmed first = confirmed(house(unique("Actors Twice")));
		selected(first.leadId(), first.passed().spaceIds());
		heard(first);
		Confirmed second = confirmedNext(first.passed());
		recordedOnPaper(first.passed());
		String askedOnly = askedOnly("Actors Asked", owner()).leadId();
		String untouched = house(unique("Actors None")).leadId();
		List<String> leads = List.of(first.leadId(), askedOnly, untouched);
		AtomicReference<Map<String, Set<String>>> together = new AtomicReference<>();

		assertEquals(1, counter.count(() -> together.set(trail.actorsOfLeads(leads))));

		assertEquals(Map.of(first.leadId(), Set.of(sale.userId(), first.account().userId(), second.account().userId()), askedOnly,
				Set.of(sale.userId())), together.get());
		for (String lead : leads) {
			AtomicReference<Set<String>> alone = new AtomicReference<>();
			assertEquals(1, counter.count(() -> alone.set(trail.actorsOfLead(lead))));
			assertEquals(together.get().getOrDefault(lead, Set.of()), alone.get());
		}
	}
}
