package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.property.core.application.service.intake.IntakeDuplicateGate;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.property.core.domain.policy.intake.PairKey;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;

/**
 * The duplicate gate over many homes at one place (property-create intake spec 4.10): which of them open a case, that their
 * unit codes are read after every wait for a lock, and that homes without the code take no statement each. The surveyed
 * space is always {@code A1}. Needs Docker.
 */
@Import(StatementCounter.Config.class)
class IntakeDuplicateGatePostgresTest extends IntakeApiTestBase {

	private static final String WARD_NAME = "Hải Châu";
	private static final String CODE = "A1";

	@Autowired
	private IntakeDuplicateGate gate;

	@Autowired
	private InventoryIntakeDomainRepository intakes;

	@Autowired
	private InventoryReadRepository inventory;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private StatementCounter counter;

	@Override
	String phonePrefix() {
		return "0372";
	}

	private InventoryIntake intakeOf(String assetType, String address) throws Exception {
		Passed passed = fixture.whole(leader, sale, assetType, address);
		selected(passed.leadId(), passed.spaceIds());
		return intakes.findById((String) intakeRow(passed.leadId()).get("id")).orElseThrow();
	}

	private String home(String address, String assetTypeOrNull, String... codes) {
		String id = property(sale.userId(), WARD, WARD_NAME, address, assetTypeOrNull, AddressNormalizer.normalize(address));
		for (String code : codes) {
			unit(id, code, "AVAILABLE");
		}
		return id;
	}

	private void surveyedAs(InventoryIntake earlier, String unitId, String spaceCode) {
		jdbc.update("insert into inventory_unit_mappings (intake_id, space_id, space_code, unit_id, canonical)"
				+ " values (?, ?, ?, ?, false)", earlier.getId(), ids.generateId(), spaceCode, unitId);
	}

	private boolean holdsCreate(InventoryIntake row) {
		return new TransactionTemplate(transactionManager).execute(status -> gate.holdsCreate(row, WARD_NAME, Instant.now()));
	}

	/** The homes that this intake has a case about, with the signal of each. */
	private Map<String, String> casesOf(InventoryIntake row) {
		Map<String, String> cases = new TreeMap<>();
		jdbc.query("select candidate_property_id, signal from inventory_duplicate_cases where intake_id = ?", found -> {
			cases.put(found.getString(1), found.getString(2));
		}, row.getId());
		return cases;
	}

	private static Map<String, String> byAddress(String... propertyIds) {
		Map<String, String> cases = new TreeMap<>();
		for (String id : propertyIds) {
			cases.put(id, "ADDRESS");
		}
		return cases;
	}

	/** D5-14: for flats the code of a unit, or of the space it was surveyed as; a home without a type hits on its place. */
	@Test
	void apartment_manyAtOneAddress_aCaseForEachWithTheCode() throws Exception {
		String address = unique("Gate Tower");
		InventoryIntake earlier = intakeOf("APARTMENT", unique("Gate Earlier"));
		InventoryIntake row = intakeOf("APARTMENT", address);
		home(address, "APARTMENT", "A2");
		home(address, "APARTMENT");
		String byUnit = home(address, "APARTMENT", "B7", "a-1");
		String otherSurveyed = home(address, "APARTMENT");
		surveyedAs(earlier, unit(otherSurveyed, "CODE-OF-HOME-1", "AVAILABLE"), "A3");
		String bySurvey = home(address, "APARTMENT");
		surveyedAs(earlier, unit(bySurvey, "CODE-OF-HOME-2", "AVAILABLE"), CODE);
		String withoutType = home(address, null, "A9");
		String house = home(address, "HOUSE", "A9");
		home(unique("Gate Other Tower"), "APARTMENT", CODE);
		home(address, "APARTMENT", "A4");

		holdsCreate(row);

		assertEquals(byAddress(byUnit, bySurvey, withoutType, house), casesOf(row));
	}

	@Test
	void house_manyAtOneAddress_aCaseForEachWhateverTheCode() throws Exception {
		String address = unique("Gate House");
		InventoryIntake row = intakeOf("HOUSE", address);
		String other = home(address, "HOUSE", "B1");
		String withoutUnits = home(address, "HOUSE");
		String apartment = home(address, "APARTMENT", "B2");

		holdsCreate(row);

		assertEquals(byAddress(other, withoutUnits, apartment), casesOf(row));
	}

	/**
	 * Another command holds the pair of the first home, and the second home gets the code while the gate waits for it: the gate
	 * reads the codes of the second one after the wait.
	 */
	@Test
	void apartment_codeStoredWhileTheGateWaits_isSeen() throws Exception {
		String address = unique("Gate Waiting");
		InventoryIntake row = intakeOf("APARTMENT", address);
		home(address, "APARTMENT");
		home(address, "APARTMENT");
		List<String> inOrder = inventory.propertiesOfWard(WARD, AddressNormalizer.normalize(WARD_NAME)).stream()
				.filter(property -> address.equals(property.street())).map(PropertyFacts::id).toList();
		assertEquals(2, inOrder.size());
		unit(inOrder.getFirst(), CODE, "AVAILABLE");
		unit(inOrder.getLast(), "A2", "AVAILABLE");

		try (ExecutorService others = Executors.newFixedThreadPool(2)) {
			Future<Boolean> gateRun = new TransactionTemplate(transactionManager).execute(status -> {
				status.setRollbackOnly();
				jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_property_id, pair_key, scope_hash,"
								+ " signal, status, created_at) values (?, ?, ?, ?, ?, 'ADDRESS', 'OPEN', now())", ids.generateId(),
						row.getId(), inOrder.getFirst(), PairKey.property(inOrder.getFirst(), row.getId(), row.scopeHash()),
						row.scopeHash());
				Future<Boolean> run = others.submit(() -> holdsCreate(row));
				awaitWaiterOnThisTransaction(run);
				finished(others.submit(() -> unit(inOrder.getLast(), CODE, "AVAILABLE")));
				return run;
			});
			finished(gateRun);
		}

		assertEquals(byAddress(inOrder.getFirst(), inOrder.getLast()), casesOf(row));
	}

	private static <T> T finished(Future<T> task) {
		try {
			return task.get(20, TimeUnit.SECONDS);
		}
		catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** Until the gate waits for the row that this transaction has inserted and not committed. */
	private void awaitWaiterOnThisTransaction(Future<?> gateRun) {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		while (jdbc.queryForObject("select count(*) from pg_locks where locktype = 'transactionid' and not granted"
				+ " and transactionid = pg_current_xact_id()::xid", Integer.class) == 0) {
			assertFalse(gateRun.isDone(), "the gate ended without waiting for the pair");
			assertTrue(System.nanoTime() < deadline, "the gate never waited for the pair");
			LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
		}
	}

	private long statements(InventoryIntake row) {
		return counter.count(() -> assertFalse(holdsCreate(row), "no home of the building has the code"));
	}

	/** Flats with other codes open no case, so the gate has nothing to write or to wait for between them. */
	@Test
	void apartment_fewOrManyWithOtherCodes_sameStatements() throws Exception {
		String address = unique("Gate Counted");
		InventoryIntake earlier = intakeOf("APARTMENT", unique("Gate Counted Earlier"));
		InventoryIntake row = intakeOf("APARTMENT", address);
		surveyedAs(earlier, unit(home(address, "APARTMENT"), "CODE-OF-HOME-3", "AVAILABLE"), "B0");
		long one = statements(row);
		for (int number = 1; number < 12; number++) {
			surveyedAs(earlier, unit(home(address, "APARTMENT"), "CODE-OF-HOME-3" + number, "AVAILABLE"), "B" + number);
		}

		assertEquals(one, statements(row));
		assertEquals(Map.of(), casesOf(row));
	}
}
