package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.property.core.application.service.intake.InventoryCaseService;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * A duplicate case whose home has no row any more has an incomplete side: it is left out of every list, and no command or read
 * of it answers anything but an error. A home that no intake made is complete. Needs Docker.
 */
class CaseIncompleteSideApiPostgresTest extends CaseAnswerApiTestBase {

	private static final String LINE = "CASE_SIDE_MISSING";
	private static final String NOT_ALLOWED = "CASE_NOT_ALLOWED";
	private static final String WARD_NAME = "Hải Châu";

	private final List<String> incomplete = new ArrayList<>();

	@Override
	String phonePrefix() {
		return "0961";
	}

	/** The other tests of this class ask for a list without a warning. */
	@AfterEach
	void removeIncomplete() {
		for (String caseId : incomplete) {
			jdbc.update("delete from inventory_case_owner_answers where case_id = ?", caseId);
			jdbc.update("delete from inventory_duplicate_cases where id = ?", caseId);
		}
		incomplete.clear();
	}

	private void removeHome(Home home, String... caseIds) {
		for (String table : List.of("property_ownerships", "units")) {
			jdbc.update("delete from " + table + " where property_id = ?", home.propertyId());
		}
		assertEquals(1, jdbc.update("delete from properties where id = ?", home.propertyId()));
		incomplete.addAll(List.of(caseIds));
	}

	/** An intake with evidence of its own, and a decision that says it is this home. */
	private String decidedOn(Passed waiting, Home home) {
		return paperOwners().caseDecided(intakeId(waiting.leadId()), home.propertyId());
	}

	private Passed ofRecord(String text) throws Exception {
		return waiting(text, paperOwners().record(recordPhone()), 7200);
	}

	/** The ids on every page; the pages hold as many as the total says. */
	private List<String> listed(TestUser reader, String status) throws Exception {
		List<String> ids = new ArrayList<>();
		for (int page = 0; ; page++) {
			Result answer = api.get(reader, CASES + "?status=" + status + "&size=50&page=" + page);
			SurveyApiTestSupport.ok(answer);
			if (answer.body().path("items").isEmpty()) {
				assertEquals(ids.size(), answer.body().path("totalElements").asInt());
				return ids;
			}
			answer.body().path("items").forEach(item -> ids.add(item.path("caseId").asString()));
		}
	}

	private static List<String> without(List<String> ids, String removed) {
		assertTrue(ids.contains(removed), "listed while its home was there");
		return ids.stream().filter(id -> !id.equals(removed)).toList();
	}

	/** What the list logs about incomplete sides during one request for its first page. */
	private List<String> warningsOf(TestUser reader, String status) throws Exception {
		Logger logger = (Logger) LoggerFactory.getLogger(InventoryCaseService.class);
		ListAppender<ILoggingEvent> log = new ListAppender<>();
		log.start();
		logger.addAppender(log);
		try {
			SurveyApiTestSupport.ok(api.get(reader, CASES + "?status=" + status + "&size=1"));
		} finally {
			logger.detachAppender(log);
		}
		List<ILoggingEvent> lines = log.list.stream().filter(line -> line.getFormattedMessage().contains(LINE)).toList();
		lines.forEach(line -> assertEquals(Level.WARN, line.getLevel()));
		return lines.stream().map(ILoggingEvent::getFormattedMessage).toList();
	}

	@Test
	void list_homeWithoutARow_caseLeftOutAndLoggedOnce() throws Exception {
		TestUser worker = staff("Incomplete Worker", "SALE_LEADER", "SALES_MANAGER");
		Home home = home("Incomplete Home");
		workedOn(home.leadId(), worker);
		String open = askedAbout("Incomplete Open", home).caseId();
		String decided = decidedOn(ofRecord("Incomplete Decided"), home);
		Home other = home("Complete Home");
		String openToo = askedAbout("Complete Open", other).caseId();
		String decidedToo = decidedOn(ofRecord("Complete Decided"), other);
		List<String> openBefore = without(listed(manager, "OPEN"), open);
		List<String> decidedBefore = without(listed(manager, "DECIDED"), decided);
		List<String> dueBefore = without(listed(manager, "ANSWER_DUE"), decided);
		assertTrue(openBefore.contains(openToo) && decidedBefore.contains(decidedToo) && dueBefore.contains(decidedToo));
		List<String> openOfWorker = listed(worker, "OPEN");
		List<String> decidedOfWorker = listed(worker, "DECIDED");
		assertEquals(List.of(), warningsOf(manager, "OPEN"));

		removeHome(home, open, decided);

		assertEquals(openBefore, listed(manager, "OPEN"));
		assertEquals(decidedBefore, listed(manager, "DECIDED"));
		assertEquals(dueBefore, listed(manager, "ANSWER_DUE"));
		assertEquals(openOfWorker, listed(worker, "OPEN"));
		assertEquals(decidedOfWorker, listed(worker, "DECIDED"));
		for (TestUser reader : List.of(manager, worker)) {
			assertEquals(List.of(LINE + " cases=1 first=[" + open + "]"), warningsOf(reader, "OPEN"));
			assertEquals(List.of(LINE + " cases=1 first=[" + decided + "]"), warningsOf(reader, "DECIDED"));
		}
	}

	@Test
	void openDecideAndAnswer_homeWithoutARow_errorWithoutContent() throws Exception {
		TestUser worker = staff("Incomplete Reader", "SALES_MANAGER");
		Home home = home("Incomplete Commands Home");
		workedOn(home.leadId(), worker);
		Asked open = askedAbout("Incomplete Commands", home);
		Passed waiting = ofRecord("Incomplete Answer");
		String decided = decidedOn(waiting, home);
		String proof = proofInForce(waiting.leadId());
		String openCode = leadCode(open.leadId());
		String decidedCode = leadCode(waiting.leadId());
		assertTrue(api.get(manager, CASES + "/" + open.caseId()).rawBody().contains(openCode));

		removeHome(home, open.caseId(), decided);

		List<Result> answers = new ArrayList<>();
		for (TestUser caller : List.of(manager, worker)) {
			answers.add(api.get(caller, CASES + "/" + open.caseId()));
			answers.add(api.get(caller, CASES + "/" + decided));
			for (Map<String, Object> body : List.of(decision(open.caseId(), "DIFFERENT_ASSET", null, null),
					decision(open.caseId(), "SAME_ASSET", null, null), decision(open.caseId(), "SAME_ASSET", null, OTHER))) {
				answers.add(assertDecisionRefused(500, "INTERNAL_ERROR", caller, open.caseId(), body));
			}
			answers.add(assertAnswerRefused(500, "INTERNAL_ERROR", caller, decided, ownerAnswer(decided, proof, null, SAME)));
		}
		for (Result answer : answers) {
			assertRefused(500, "INTERNAL_ERROR", answer);
			assertFalse(answer.rawBody().contains(openCode) || answer.rawBody().contains(decidedCode), answer.rawBody());
		}
		assertEquals(1, accessRows(open.leadId(), "CASE_READ"), "only the read before the home went");
	}

	/** The side that is there is enough to refuse, and the attempt on the evidence stays in the access log. */
	@Test
	void openDecideAndAnswer_homeWithoutARowOwnLead_caseNotAllowed() throws Exception {
		TestUser own = staff("Incomplete Own Lead", "SALES_MANAGER");
		Home home = home("Incomplete Own Home");
		Asked open = askedAbout("Incomplete Own Open", home);
		Passed waiting = ofRecord("Incomplete Own Decided");
		String decided = decidedOn(waiting, home);
		String proof = proofInForce(waiting.leadId());
		workedOn(open.leadId(), own);
		workedOn(waiting.leadId(), own);

		removeHome(home, open.caseId(), decided);

		assertRefused(403, NOT_ALLOWED, api.get(own, CASES + "/" + open.caseId()));
		assertDecisionRefused(403, NOT_ALLOWED, own, open.caseId(), decision(open.caseId(), "DIFFERENT_ASSET", null, null));
		assertAnswerRefused(403, NOT_ALLOWED, own, decided, ownerAnswer(decided, proof, null, SAME));
		assertEquals(1, accessRows(waiting.leadId(), DENIED));
	}

	private String leadCode(String leadId) {
		return jdbc.queryForObject("select request_code from owner_leads where id = ?", String.class, leadId);
	}

	@Test
	void list_homeThatNoIntakeMade_listedAndOpened() throws Exception {
		String street = unique("Legacy Street");
		TestUser owner = owner();
		String home = property(owner.userId(), WARD, WARD_NAME, street, "HOUSE", AddressNormalizer.normalize(street));
		ownership(home, owner.userId());
		Passed waiting = ofRecord("Legacy Home");
		String caseId = openCase(waiting.leadId(), new Home(home, null, null));

		assertTrue(listed(manager, "OPEN").contains(caseId));
		assertEquals(List.of(), warningsOf(manager, "OPEN"));
		SurveyApiTestSupport.ok(api.get(manager, CASES + "/" + caseId));
	}
}
