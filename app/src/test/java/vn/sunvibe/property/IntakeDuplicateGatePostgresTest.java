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
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.IntakeTarget;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerRequest;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.intake.SelectedSpace;
import vn.sunvibe.property.core.domain.model.intake.SpaceUnitMapping;
import vn.sunvibe.property.core.domain.model.intake.TargetMode;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.policy.intake.AddressNormalizer;
import vn.sunvibe.property.core.domain.policy.intake.PairKey;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerRequestDomainRepository;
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
	private OwnerProofDomainRepository proofs;

	@Autowired
	private OwnerRequestDomainRepository requests;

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

	// ==================== surveyed places (property-create intake spec 4.10, SP-1 to SP-3) ====================

	/** The same row in a ward of its own, so that nothing else of this context is compared with it. */
	private InventoryIntake movedTo(String ward, InventoryIntake row) {
		jdbc.update("update inventory_intakes set ward_code = ? where id = ?", ward, row.getId());
		return intakes.findById(row.getId()).orElseThrow();
	}

	/** A home of this ward that stands at another address. */
	private String homeIn(String ward, String address, String assetType, String... codes) {
		String id = property(sale.userId(), ward, WARD_NAME, address, assetType, AddressNormalizer.normalize(address));
		for (String code : codes) {
			unit(id, code, "AVAILABLE");
		}
		return id;
	}

	/** A completed link onto this home, of a lead that is gone, surveyed at this place. */
	private InventoryIntake linked(String ward, String home, AssetType assetType, String address, Double latitude, Double longitude) {
		Instant now = Instant.now();
		SelectedSpace space = new SelectedSpace(ids.generateId(), CODE, "Floor 1");
		InventoryIntake link = InventoryIntake.create(ids.generateId(), 1, ids.generateId(), 1, new IntakeSourceRef(ids.generateId(),
				"a".repeat(64), RentalLayout.WHOLE, assetType, ward, AddressNormalizer.normalize(address), latitude, longitude),
				List.of(space), now);
		link.awaitOwner(now);
		link.confirmOwner(now);
		link.target(new IntakeTarget(TargetMode.LINK, home, null, List.of(new SpaceUnitMapping(space.spaceId(), ids.generateId()))), now);
		OwnerRequest request = OwnerRequest.create(ids.generateId(), link.getId(), sale.userId(), "h".repeat(64), "{}",
				now.plusSeconds(600), sale.userId(), now);
		OwnerProof proof = OwnerProof.create(ids.generateId(), link.getId(), request.getId(), new ProofBinding(link.getLeadId(), 1,
				link.getSourceChecklistId(), link.scopeHash()), sale.userId(), STATEMENT, 0, now);
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			intakes.insert(link);
			requests.save(request);
			proofs.save(proof);
			link.complete(home, proof.getId(), Map.of(), "h".repeat(64), sale.userId(), now);
			intakes.update(link);
		});
		return link;
	}

	private int rowsOf(InventoryIntake row) {
		return count("select count(*) from inventory_duplicate_cases where intake_id = ?", row.getId());
	}

	/** A home is compared where its links were surveyed, whatever ward name its own row has. */
	@Test
	void house_linkedLegacyHomeOutsideTheWardList_case() throws Exception {
		String address = unique("Gate Renamed Ward");
		InventoryIntake row = movedTo("20961", intakeOf("HOUSE", address));
		String home = property(sale.userId(), null, "Phường Tên Cũ", unique("Gate Legacy"), null, null);
		linked("20961", home, AssetType.HOUSE, address, null, null);

		holdsCreate(row);

		assertEquals(byAddress(home), casesOf(row));
	}

	@Test
	void apartment_storedAndSurveyedPlaceMeet_oneCase() throws Exception {
		String address = unique("Gate Both Places");
		InventoryIntake row = movedTo("20962", intakeOf("APARTMENT", address));
		String home = homeIn("20962", address, "APARTMENT", CODE);
		linked("20962", home, AssetType.APARTMENT, address, null, null);
		linked("20962", home, AssetType.APARTMENT, address, null, null);

		holdsCreate(row);

		assertEquals(byAddress(home), casesOf(row));
		assertEquals(1, rowsOf(row));
	}

	/** SP-1: the stored place is asked first, then the links by intake id, and the first hit names the signal. */
	@Test
	void house_manyPlacesMeet_signalOfTheFirst() throws Exception {
		String address = unique("Gate Signals");
		InventoryIntake asking = intakeOf("HOUSE", address);
		jdbc.update("update inventory_intakes set latitude = 16.2300000, longitude = 108.1300000 where id = ?", asking.getId());
		InventoryIntake row = movedTo("20963", asking);
		String storedNear = homeIn("20963", unique("Gate Stored Near"), "HOUSE");
		jdbc.update("update properties set latitude = 16.2300000, longitude = 108.1300000 where id = ?", storedNear);
		linked("20963", storedNear, AssetType.HOUSE, address, null, null);
		String linkedNear = homeIn("20963", unique("Gate Stored Far"), "HOUSE");
		linked("20963", linkedNear, AssetType.HOUSE, unique("Gate Elsewhere"), null, null);
		linked("20963", linkedNear, AssetType.HOUSE, unique("Gate Linked Near"), 16.23, 108.13);
		linked("20963", linkedNear, AssetType.HOUSE, address, null, null);
		String linkedThere = homeIn("20963", unique("Gate Stored Further"), "HOUSE");
		linked("20963", linkedThere, AssetType.HOUSE, address, null, null);
		linked("20963", linkedThere, AssetType.HOUSE, unique("Gate Linked Near"), 16.23, 108.13);

		holdsCreate(row);

		assertEquals(new TreeMap<>(Map.of(storedNear, "PIN", linkedNear, "PIN", linkedThere, "ADDRESS")), casesOf(row));
	}

	/** The key names every link of the home, whichever place hit, so one more link anywhere is one more question. */
	@Test
	void house_oneMoreLinkElsewhere_askedAgain() throws Exception {
		String address = unique("Gate Keys");
		InventoryIntake row = movedTo("20964", intakeOf("HOUSE", address));
		String home = homeIn("20964", address, "HOUSE");
		holdsCreate(row);
		holdsCreate(row);
		assertEquals(1, rowsOf(row), "the same home with the same links is the same question");
		jdbc.update("update inventory_duplicate_cases set status = 'DECIDED', outcome = 'DIFFERENT_ASSET', decided_at = created_at"
				+ " where intake_id = ?", row.getId());
		holdsCreate(row);
		assertEquals(1, rowsOf(row), "the ruling covers the home as it was");

		linked("20965", home, AssetType.HOUSE, unique("Gate Other Ward"), null, null);
		holdsCreate(row);
		assertEquals(1, rowsOf(row), "a link of another ward does not count here");
		linked("20964", home, AssetType.HOUSE, unique("Gate Another Place"), null, null);

		holdsCreate(row);
		assertEquals(2, rowsOf(row));
	}

	/** The home that only a link brings here gets the code while the gate waits for the pair of the home before it. */
	@Test
	void apartment_codeOfALinkedHomeStoredWhileTheGateWaits_isSeen() throws Exception {
		String address = unique("Gate Linked Waiting");
		InventoryIntake row = movedTo("20966", intakeOf("APARTMENT", address));
		String stored = homeIn("20966", address, "APARTMENT", CODE);
		String brought = property(sale.userId(), null, "Phường Tên Cũ", unique("Gate Linked Stored"), "APARTMENT", null);
		unit(brought, "A2", "AVAILABLE");
		linked("20966", brought, AssetType.APARTMENT, address, null, null);

		try (ExecutorService others = Executors.newFixedThreadPool(2)) {
			finished(new TransactionTemplate(transactionManager).execute(status -> {
				status.setRollbackOnly();
				jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_property_id, pair_key, scope_hash,"
								+ " signal, status, created_at) values (?, ?, ?, ?, ?, 'ADDRESS', 'OPEN', now())", ids.generateId(),
						row.getId(), stored, PairKey.property(stored, row.getId(), row.scopeHash()), row.scopeHash());
				Future<Boolean> run = others.submit(() -> holdsCreate(row));
				awaitWaiterOnThisTransaction(run);
				finished(others.submit(() -> unit(brought, CODE, "AVAILABLE")));
				return run;
			}));
		}

		assertEquals(byAddress(stored, brought), casesOf(row));
	}

	/** Flats that were linked from this building and have other codes: neither more homes nor more links cost a statement. */
	@Test
	void apartment_fewOrManyLinksElsewhere_sameStatements() throws Exception {
		String ward = "20967";
		String address = unique("Gate Linked Counted");
		InventoryIntake row = movedTo(ward, intakeOf("APARTMENT", address));
		linked(ward, homeIn(ward, unique("Gate Counted Home"), "APARTMENT", "A2"), AssetType.APARTMENT, address, null, null);
		long one = statements(row);
		for (int number = 1; number < 8; number++) {
			String home = homeIn(ward, unique("Gate Counted Home"), "APARTMENT", "C" + number);
			for (int link = 0; link < 3; link++) {
				linked(ward, home, AssetType.APARTMENT, address, null, null);
			}
		}

		assertEquals(one, statements(row));
		assertEquals(Map.of(), casesOf(row));
	}
}
