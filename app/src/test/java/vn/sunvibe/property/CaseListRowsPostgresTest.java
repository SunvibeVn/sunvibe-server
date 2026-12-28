package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.shared.external.persistence.LoadedRowsPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseUseCase;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseUseCase.CasePage;

/**
 * No row outlives its part in a list of duplicate cases, whichever module loaded it, and only a transaction that reads can let
 * its rows go. The import is the one of {@link CaseListApiPostgresTest}, for one context. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class CaseListRowsPostgresTest extends CaseAnswerApiTestBase {

	private static final List<String> STATUSES = List.of("OPEN", "DECIDED", "ANSWER_DUE");

	@Autowired
	private InventoryCaseUseCase useCase;

	@Autowired
	private LoadedRowsPort loaded;

	@Autowired
	private IntakeLeadPort leads;

	@PersistenceContext
	private EntityManager entityManager;

	@Override
	String phonePrefix() {
		return "0811";
	}

	private TransactionTemplate transaction(boolean readOnly) {
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.setReadOnly(readOnly);
		return transaction;
	}

	/** What the persistence context of this transaction holds: each key names its entity class and id. */
	private List<String> managed() {
		return new ArrayList<>(new TreeSet<>(entityManager.unwrap(Session.class).getStatistics().getEntityKeys().stream()
				.map(String::valueOf).toList()));
	}

	/** The rows that are still loaded when a list of one case for each page is done, by the status it asked for. */
	private Map<String, List<String>> managedAfterList(Map<String, Long> totals) {
		IntakeActor actor = new IntakeActor(new IntakeViewer(manager.userId(), true), false, true, true);
		Map<String, List<String>> managed = new LinkedHashMap<>();
		for (String status : STATUSES) {
			managed.put(status, transaction(true).execute(running -> {
				CasePage page = useCase.list(actor, status, 0, 1);
				assertEquals(1, page.items().size(), status);
				totals.put(status, page.totalElements());
				return managed();
			}));
		}
		return managed;
	}

	/** Cases that wait for a decision, and decided ones that wait for an answer. */
	private void grow(String text, int cases) throws Exception {
		Home home = home("Rows Home " + text);
		for (int number = 0; number < cases; number++) {
			askedAbout("Rows " + text + " Open " + number, home);
			paperOwners().caseDecided(intakeId(waiting("Rows " + text + " Due " + number, paperOwners().record(recordPhone()), 7200)
					.leadId()), home.propertyId());
		}
	}

	/** The first case of the list is the same both times, so its page loads the same rows. */
	@Test
	void list_fewCasesOrMany_sameRowsLoadedAfterIt() throws Exception {
		grow("Few", 1);
		Map<String, Long> fewTotals = new LinkedHashMap<>();
		Map<String, List<String>> few = managedAfterList(fewTotals);

		grow("Many", 4);

		Map<String, Long> manyTotals = new LinkedHashMap<>();
		Map<String, List<String>> many = managedAfterList(manyTotals);
		STATUSES.forEach(status -> {
			assertEquals(fewTotals.get(status) + 4, manyTotals.get(status), status);
			assertTrue(!few.get(status).isEmpty(), "the page of " + status + " loads rows, so this test can see them");
		});
		assertEquals(few, many);
	}

	/** Loads the lead of a survey through its module and answers what is managed then. */
	private List<String> loadLead(String leadId) {
		assertEquals(leadId, leads.systemFacts(List.of(leadId)).get(leadId).leadId());
		List<String> rows = managed();
		assertTrue(rows.stream().anyMatch(row -> row.contains(leadId)), rows.toString());
		return rows;
	}

	@Test
	void release_readOnly_rowsOfOtherModulesGo() throws Exception {
		String leadId = house(unique("Rows Read Only")).leadId();

		assertEquals(List.of(), transaction(true).execute(running -> {
			loadLead(leadId);
			loaded.release();
			return managed();
		}));
	}

	@Test
	void release_transactionThatCanWrite_refusedAndRowsStay() throws Exception {
		String leadId = house(unique("Rows Can Write")).leadId();

		assertDoesNotThrow(() -> transaction(false).executeWithoutResult(running -> {
			List<String> before = loadLead(leadId);
			assertThrows(IllegalStateException.class, loaded::release);
			assertEquals(before, managed());
		}));
	}

	/** A read inside a command is a part of the command's transaction, whatever it says about itself. */
	@Test
	void release_readInsideACommand_refused() {
		transaction(false).executeWithoutResult(running -> transaction(true).executeWithoutResult(
				inner -> assertThrows(IllegalStateException.class, loaded::release)));
	}

	@Test
	void release_noTransaction_refused() {
		assertThrows(IllegalStateException.class, loaded::release);
	}
}
