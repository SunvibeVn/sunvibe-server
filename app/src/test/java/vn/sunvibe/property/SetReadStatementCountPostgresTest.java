package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.JsonNode;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.application.usecase.role.OwnerAccountUseCase;
import vn.sunvibe.auth.core.application.usecase.role.OwnerStanding;
import vn.sunvibe.auth.core.application.usecase.role.OwnerStandingUseCase;
import vn.sunvibe.auth.core.application.usecase.staff.StaffPhoneUseCase;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeViewer;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.IntakeBlockView;
import vn.sunvibe.property.core.application.usecase.intake.IntakeReadUseCase;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnershipUseCase;
import vn.sunvibe.property.core.application.usecase.intake.PropertyOwnershipView;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeView;
import vn.sunvibe.survey.PassedRevisionFixture.Passed;
import vn.sunvibe.survey.SurveyApiTestSupport;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceStandingUseCase;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceStandingView;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsUseCase;
import vn.sunvibe.survey.core.application.usecase.checklist.SourceVisitorsView;
import vn.sunvibe.survey.core.application.usecase.checklist.SurveyVisitDateUseCase;

/**
 * The set reads of E05-S6b cost a fixed number of statements per call, whatever the size of the set (spec SR-4, S6b-D7;
 * plan E05S6b-P4, P5): counted at the JDBC level on the calling thread, for one id and for 40, on a fixture where every
 * kind of row that makes a statement conditional is present. A context of its own ({@link StatementCounter.Config}).
 * Needs Docker.
 */
@Import(StatementCounter.Config.class)
class SetReadStatementCountPostgresTest extends IntakeApiTestBase {

	/**
	 * Read 1: units 1, mappings 1, rows by ids 1, rows by leads 1, COMPLETED rows on the properties 1, the leads' system
	 * facts 2, read 2 5, suspensions 1, proofs 1, properties 1, read 4 2, OWNER holders 1, cases naming the properties 1,
	 * cases of the COMPLETED results 1, waiting and ruled intakes 1, proofs of the waiting leads 1.
	 */
	private static final long READ_1 = 22;
	/**
	 * Read 1 where no decided case names a property of the set and no source is marked: the waiting intakes, the proofs of
	 * their leads and the requalifications have no row to read, so their three statements are not issued.
	 */
	private static final long READ_1_UNDISPUTED = 19;
	/**
	 * A chunk with a home of a landlord record (property-create paper-owner spec 7.5): the records 1, their staff phones 1, and
	 * the evidence of the leads on those homes 1, which shares its statement with the proofs of the waiting leads.
	 */
	private static final long RECORDS = 3;
	/** A decided case: its waiting intakes 1, the proofs of their leads 1. */
	private static final long DECIDED_CASE = 2;
	/** What managers said about the owners of a decided case with a landlord record on a side (paper-owner spec 4.10) 1. */
	private static final long ANSWERS = 1;
	/** Read 1b: properties 1, holdings 1. */
	private static final long READ_1B = 2;
	/** Read 2: checklists 1, evidence 1, media 1, media variants 1, requalifications 1. */
	private static final long READ_2 = 5;
	/** Read 4: standings 1, role names 1. */
	private static final long READ_4 = 2;
	/** Read 3 (listing-detail E07-S3 spec E07S3-D6): the arrivals of the PASSED unmarked revisions 1. */
	private static final long READ_3 = 1;
	/** The visitors of the submitted revisions (property-create paper-owner spec 7.5) 1. */
	private static final long VISITORS = 1;
	/** The phones of staff accounts, by key and by legacy username (property-create paper-owner spec 7.5) 1. */
	private static final long STAFF_PHONES = 1;

	/** What the two blocks below take less since the rows behind their case are read together; both were counted row by row. */
	private static final long CASE_READ_TOGETHER = 7;
	/** The block of an account's intake with a decided case that names an account's home. */
	private static final long BLOCK_WITH_DECIDED_CASE = 43;
	/** The same once the account's proof is over; counted before anybody could answer. */
	private static final long BLOCK_WITHOUT_PROOF = 38;
	/** The block of an account's intake whose confirmation waits for its check, without any case. */
	private static final long BLOCK_THAT_WAITS = 24;
	/** The block of an account's result; 42 while the rows behind the cases of its home were read one by one. */
	private static final long BLOCK_OF_A_RESULT = 40;

	private static final String[] CODES = {"P101", "P102", "P103", "P104", "P105"};

	@Autowired
	private StatementCounter counter;

	@Autowired
	private UnitIntakeUseCase unitIntakes;

	@Autowired
	private IntakeReadUseCase blocks;

	@Autowired
	private PropertyOwnershipUseCase ownership;

	@Autowired
	private SourceStandingUseCase sourceStandings;

	@Autowired
	private SurveyVisitDateUseCase visitDates;

	@Autowired
	private SourceVisitorsUseCase sourceVisitors;

	@Autowired
	private OwnerStandingUseCase ownerStandings;

	@Autowired
	private StaffPhoneUseCase staffPhones;

	@Autowired
	private OwnerAccountUseCase owners;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private Built built;

	@Override
	String phonePrefix() {
		return "0951";
	}

	// ==================== fixture ====================

	/** A building property: a first lead created and completed, a second linked onto the same five units and completed. */
	private record Building(String propertyId, List<String> unitIds, Passed first, Issued firstIssued, Passed second,
			TestUser owner) {
	}

	private record Built(List<Building> buildings, List<String> leadIds, List<String> userIds) {

		Building one() {
			return buildings.getFirst();
		}
	}

	/** Built once, on first use: 8 properties, 16 completed leads over 40 units, and the rival of property 1. */
	private Built built() throws Exception {
		if (built == null) {
			built = build();
		}
		return built;
	}

	private Built build() throws Exception {
		List<Building> buildings = new ArrayList<>();
		for (int number = 1; number <= 8; number++) {
			buildings.add(building(unique("Counted Building " + number)));
		}
		Building one = buildings.getFirst();
		String street = jdbc.queryForObject("select street from properties where id = ?", String.class, one.propertyId());
		// property 1: a mark on its first lead's source, then a re-survey of that lead (a current PASSED and a mark)
		fixture.requalify(leader, one.first().checklistId(), "OTHER");
		fixture.revisit(leader, sale, one.first().leadId(), "PARTS", "WHOLE_BUILDING", street, "P101");
		// property 1: a rival lead whose intake waits on a decided SAME_ASSET case naming property 1
		Passed rival = fixture.parts(leader, sale, "WHOLE_BUILDING", street, "P101");
		TestUser rivalOwner = owner();
		checked(rival, rivalOwner);
		SurveyApiTestSupport.ok(createTarget(rival.leadId(), rival.spaceIds().getFirst()));
		assertEquals("CASE_OPEN", blockOk(sale, rival.leadId()).path("status").asString());
		decide(jdbc.queryForObject("select id from inventory_duplicate_cases where candidate_property_id = ? and status = 'OPEN'",
				String.class, one.propertyId()), "SAME_ASSET");
		// property 2: the owner withdrew the proof of its first lead
		Building two = buildings.get(1);
		Result withdrawal = withdraw(two.owner(), two.firstIssued().requestId(), passwordOf(two.owner()));
		assertEquals(204, withdrawal.status(), withdrawal.rawBody());
		// property 3: a whole-lead suspension; property 4: a unit suspension on P101
		suspendLead(buildings.get(2).first().leadId(), null, "Data request");
		suspendLead(buildings.get(3).first().leadId(), buildings.get(3).unitIds().getFirst(), "Room only");
		List<String> leadIds = new ArrayList<>();
		List<String> userIds = new ArrayList<>();
		for (Building building : buildings) {
			leadIds.add(building.first().leadId());
			leadIds.add(building.second().leadId());
			userIds.add(building.owner().userId());
		}
		leadIds.add(rival.leadId());
		userIds.add(rivalOwner.userId());
		return new Built(List.copyOf(buildings), List.copyOf(leadIds), List.copyOf(userIds));
	}

	private Building building(String street) throws Exception {
		Passed first = fixture.parts(leader, sale, "WHOLE_BUILDING", street, CODES);
		TestUser owner = owner();
		Issued firstIssued = checked(first, owner);
		SurveyApiTestSupport.ok(createTarget(first.leadId(), first.spaceIds().getFirst()));
		available(first.leadId(), first.spaceIds(), "VACANT");
		String propertyId = completed(first.leadId()).path("propertyId").asString();
		Map<String, String> unitBySpaceCode = new LinkedHashMap<>();
		jdbc.query("select space_code, unit_id from inventory_unit_mappings where intake_id = ?",
				row -> {
					unitBySpaceCode.put(row.getString("space_code"), row.getString("unit_id"));
				}, intakeRow(first.leadId()).get("id"));
		List<String> unitIds = Arrays.stream(CODES).map(unitBySpaceCode::get).toList();
		Passed second = fixture.parts(leader, sale, "WHOLE_BUILDING", street, CODES);
		checked(second, owner);
		SurveyApiTestSupport.ok(linkTarget(second.leadId(), propertyId, second.spaceIds(), unitIds));
		available(second.leadId(), second.spaceIds(), "VACANT");
		completed(second.leadId());
		return new Building(propertyId, unitIds, first, firstIssued, second, owner);
	}

	private void suspendLead(String leadId, String unitIdOrNull, String reason) throws Exception {
		Result answer = suspend(manager, leadId, unitIdOrNull, reason, versionOf(manager, leadId));
		assertEquals(200, answer.status(), answer.rawBody());
	}

	/** The manager's decision, as InventoryCaseApiPostgresTest.decide makes it; the answer must be 200. */
	private void decide(String caseId, String outcome) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("outcome", outcome);
		body.put("proceedingIntakeId", null);
		body.put("basis", "Checked both files");
		body.put("expectedVersion", jdbc.queryForObject("select version from inventory_duplicate_cases where id = ?", Long.class,
				caseId));
		SurveyApiTestSupport.ok(api.post(manager, CASES + "/" + caseId + "/decision", body));
	}

	private static List<String> unknown(String kind, int count) {
		List<String> ids = new ArrayList<>();
		for (int number = 0; number < count; number++) {
			ids.add(String.format("01J%s%0" + (23 - kind.length()) + "d", kind, number));
		}
		return ids;
	}

	private static List<String> filledTo40(List<String> real, String kind) {
		List<String> ids = new ArrayList<>(real);
		ids.addAll(unknown(kind, 40 - real.size()));
		return ids;
	}

	private int cycleOf(String leadId) {
		return jdbc.queryForObject("select intent_cycle from owner_leads where id = ?", Integer.class, leadId);
	}

	private <T> T inTransaction(Supplier<T> read) {
		return new TransactionTemplate(transactionManager).execute(status -> read.get());
	}

	/** The statements the read issues, its answer kept in {@code answer}. */
	private <T> long counted(Supplier<T> read, AtomicReference<T> answer) {
		return counter.count(() -> answer.set(read.get()));
	}

	// ==================== the counts ====================

	@Test
	void forUnits_oneUnitOrForty_sameStatements() throws Exception {
		Built rows = built();
		List<String> forty = rows.buildings().stream().flatMap(building -> building.unitIds().stream()).toList();
		AtomicReference<List<UnitIntakeView>> answer = new AtomicReference<>();

		long one = counted(() -> unitIntakes.forUnits(List.of(rows.one().unitIds().getFirst())), answer);
		assertEquals(1, answer.get().size());
		long all = counted(() -> unitIntakes.forUnits(forty), answer);

		assertEquals(40, forty.size());
		assertEquals(40, answer.get().size());
		assertEquals(READ_1, one);
		assertEquals(READ_1, all);
	}

	/** Pin (property-create paper-owner): homes of accounts that no decided case names cost the same for one unit and for all. */
	@Test
	void forUnits_accountOwnedChunkWithoutDispute_sameStatementsForOneAndAll() throws Exception {
		Built rows = built();
		List<String> undisputed = rows.buildings().stream().skip(1).flatMap(building -> building.unitIds().stream()).toList();
		AtomicReference<List<UnitIntakeView>> answer = new AtomicReference<>();

		long one = counted(() -> unitIntakes.forUnits(List.of(undisputed.getFirst())), answer);
		assertEquals(1, answer.get().size());
		long all = counted(() -> unitIntakes.forUnits(undisputed), answer);

		assertEquals(35, answer.get().size());
		assertEquals(READ_1_UNDISPUTED, one);
		assertEquals(READ_1_UNDISPUTED, all);
	}

	// ==================== homes of landlord records ====================

	/** The unit of each home, one lead a home: eight of records, one more whose decided case waits, and four of accounts. */
	private record Homes(List<String> ofRecords, String ofRecordWithCase, List<String> ofAccounts) {
	}

	private Homes homes;

	private Homes homes() throws Exception {
		if (homes == null) {
			List<String> ofRecords = new ArrayList<>();
			for (int number = 1; number <= 8; number++) {
				ofRecords.add(recordHome("Counted Record " + number, false));
			}
			String withCase = recordHome("Counted Record With Case", true);
			List<String> ofAccounts = new ArrayList<>();
			for (int number = 1; number <= 4; number++) {
				Passed lead = house(unique("Counted Account " + number));
				ofAccounts.add(createdHouse(lead, owner()).path("units").path(0).path("unitId").asString());
			}
			homes = new Homes(List.copyOf(ofRecords), withCase, List.copyOf(ofAccounts));
		}
		return homes;
	}

	private String recordHome(String street, boolean withCase) throws Exception {
		PaperOwnerFixture paper = paperOwners();
		Instant called = Instant.now().minusSeconds(3600);
		Passed lead = house(unique(street));
		JsonNode result = createdHouse(lead, owner());
		String record = paper.record(recordPhone());
		paper.paperResult(lead.leadId(), record, called);
		if (withCase) {
			Passed rival = house(unique(street + " Rival"));
			selected(rival.leadId(), rival.spaceIds());
			String rivalRow = (String) intakeRow(rival.leadId()).get("id");
			paper.accepted(rivalRow, record, called);
			Timestamp decided = Timestamp.from(called);
			jdbc.update("insert into inventory_duplicate_cases (id, intake_id, candidate_property_id, pair_key, scope_hash, signal,"
							+ " status, outcome, decided_at, created_at) values (?, ?, ?, ?, 'scope', 'ADDRESS', 'DECIDED',"
							+ " 'SAME_ASSET', ?, ?)", ids.generateId(), rivalRow, result.path("propertyId").asString(),
					"P:" + ids.generateId(), decided, decided);
		}
		return result.path("units").path(0).path("unitId").asString();
	}

	private static List<String> together(List<String> some, String one, List<String> others) {
		return Stream.of(some, List.of(one), others).flatMap(List::stream).toList();
	}

	/** Every unit answers one usable result, so a chunk that the read closed does not pass for a cheap one. */
	private void assertStatements(long expected, List<String> units) {
		AtomicReference<List<UnitIntakeView>> answer = new AtomicReference<>();

		long statements = counted(() -> unitIntakes.forUnits(units), answer);

		assertEquals(units.size(), answer.get().size());
		answer.get().forEach(unit -> {
			assertEquals(1, unit.intakes().size(), unit.toString());
			assertEquals("USABLE", unit.intakes().getFirst().state(), unit.toString());
			assertEquals(List.of(), unit.intakes().getFirst().unitReasons(), unit.toString());
		});
		assertEquals(expected, statements);
	}

	/** Nothing in such a chunk names an account, so read 4 is not issued. */
	@Test
	void forUnits_recordOwnedChunk_noAccountAsked() throws Exception {
		Homes built = homes();

		assertStatements(READ_1_UNDISPUTED - READ_4 + RECORDS, built.ofRecords().subList(0, 1));
		assertStatements(READ_1_UNDISPUTED - READ_4 + RECORDS, built.ofRecords());
	}

	@Test
	void forUnits_recordOwnedChunkWithADecidedCase_evidenceSharesItsStatement() throws Exception {
		Homes built = homes();
		long expected = READ_1_UNDISPUTED + DECIDED_CASE - READ_4 + RECORDS - 1 + ANSWERS;

		assertStatements(expected, List.of(built.ofRecordWithCase()));
		assertStatements(expected, together(built.ofRecords().subList(0, 7), built.ofRecordWithCase(), List.of()));
	}

	/** Accounts and records together: read 4 and the three statements of the records. */
	@Test
	void forUnits_mixedChunk_threeMore() throws Exception {
		Homes built = homes();

		assertStatements(READ_1_UNDISPUTED + RECORDS, together(List.of(), built.ofRecords().getFirst(),
				built.ofAccounts().subList(0, 1)));
		assertStatements(READ_1_UNDISPUTED + RECORDS, Stream.of(built.ofRecords().subList(0, 4), built.ofAccounts())
				.flatMap(List::stream).toList());
	}

	@Test
	void forUnits_mixedChunkWithADecidedCase_twoMore() throws Exception {
		Homes built = homes();
		long expected = READ_1_UNDISPUTED + DECIDED_CASE + RECORDS - 1 + ANSWERS;

		assertStatements(expected, together(List.of(), built.ofRecordWithCase(), built.ofAccounts().subList(0, 1)));
		assertStatements(expected, together(built.ofRecords().subList(0, 3), built.ofRecordWithCase(), built.ofAccounts()));
	}

	/** The unit of an account's home, and the lead of another intake of that account that waits there by a ruling. */
	private record AccountHomeWithCase(String unitId, String rivalLeadId) {
	}

	private AccountHomeWithCase accountHomeWithCase() throws Exception {
		TestUser owner = owner();
		JsonNode result = createdHouse(house(unique("Counted Account With Case")), owner);
		Passed rival = house(unique("Counted Account Rival"));
		checked(rival, owner);
		paperOwners().caseDecided((String) intakeRow(rival.leadId()).get("id"), result.path("propertyId").asString());
		return new AccountHomeWithCase(result.path("units").path(0).path("unitId").asString(), rival.leadId());
	}

	/** Nobody is asked about two accounts, so their pairs cost no statement for an answer. */
	@Test
	void forUnits_accountChunkWithADecidedCase_sameStatements() throws Exception {
		Homes built = homes();
		AccountHomeWithCase home = accountHomeWithCase();

		assertStatements(READ_1_UNDISPUTED + DECIDED_CASE, List.of(home.unitId()));
		assertStatements(READ_1_UNDISPUTED + DECIDED_CASE, together(built.ofAccounts(), home.unitId(), List.of()));
	}

	@Test
	void block_accountRowWithADecidedCase_sameStatements() throws Exception {
		AccountHomeWithCase home = accountHomeWithCase();
		IntakeActor actor = new IntakeActor(new IntakeViewer(sale.userId(), false), true, false, false);
		AtomicReference<IntakeBlockView> answer = new AtomicReference<>();

		long statements = counted(() -> blocks.block(home.rivalLeadId(), actor), answer);

		assertEquals("OWNER_CONFIRMED", answer.get().status());
		assertEquals("DECIDED", answer.get().caseState());
		assertEquals(BLOCK_WITH_DECIDED_CASE - CASE_READ_TOGETHER, statements);
	}

	/** What an account confirmed is over: nobody looks for an answer that could have ended it. */
	@Test
	void block_accountRow_sameStatements() throws Exception {
		AccountHomeWithCase home = accountHomeWithCase();
		jdbc.update("update inventory_owner_proofs set voided_at = ? where lead_id = ? and voided_at is null",
				Timestamp.from(Instant.now()), home.rivalLeadId());
		IntakeActor actor = new IntakeActor(new IntakeViewer(sale.userId(), false), true, false, false);
		AtomicReference<IntakeBlockView> answer = new AtomicReference<>();

		long statements = counted(() -> blocks.block(home.rivalLeadId(), actor), answer);

		assertNull(answer.get().paperOwner());
		assertEquals(BLOCK_WITHOUT_PROOF - CASE_READ_TOGETHER, statements);
	}

	/** Pin (property-create paper-owner): the block of an account's intake, while the confirmation waits for its check and as a result. */
	@Test
	void block_accountRow_statementCount() throws Exception {
		IntakeActor actor = new IntakeActor(new IntakeViewer(sale.userId(), false), true, false, false);
		AtomicReference<IntakeBlockView> answer = new AtomicReference<>();
		Passed waits = house(unique("Counted Account Waits"));
		proved(waits, owner());

		long waiting = counted(() -> blocks.block(waits.leadId(), actor), answer);
		assertEquals("OWNER_CONFIRMED", answer.get().status());
		assertEquals("REQUIRED", answer.get().ownerCheck());

		Passed done = house(unique("Counted Account Result"));
		createdHouse(done, owner());
		long completed = counted(() -> blocks.block(done.leadId(), actor), answer);
		assertEquals("COMPLETED", answer.get().status());
		assertEquals("USABLE", answer.get().readiness().state());

		assertEquals(List.of(BLOCK_THAT_WAITS, BLOCK_OF_A_RESULT), List.of(waiting, completed));
	}

	@Test
	void ownershipOf_onePropertyOrForty_sameStatements() throws Exception {
		Built rows = built();
		List<String> forty = filledTo40(rows.buildings().stream().map(Building::propertyId).toList(), "PROP");
		AtomicReference<List<PropertyOwnershipView>> answer = new AtomicReference<>();

		long one = counted(() -> ownership.ownershipOf(List.of(rows.one().propertyId())), answer);
		assertEquals(1, answer.get().size());
		long all = counted(() -> ownership.ownershipOf(forty), answer);

		assertEquals(8, answer.get().size());
		assertEquals(READ_1B, one);
		assertEquals(READ_1B, all);
	}

	@Test
	void standings_oneLeadOrForty_sameStatements() throws Exception {
		Built rows = built();
		String resurveyed = rows.one().first().leadId();
		Map<String, Integer> forty = new LinkedHashMap<>();
		rows.leadIds().forEach(leadId -> forty.put(leadId, cycleOf(leadId)));
		unknown("LEAD", 40 - forty.size()).forEach(leadId -> forty.put(leadId, 1));
		int cycle = cycleOf(resurveyed);
		AtomicReference<Map<String, SourceStandingView>> answer = new AtomicReference<>();

		long one = counted(() -> inTransaction(() -> sourceStandings.standings(Map.of(resurveyed, cycle))), answer);
		assertEquals(1, answer.get().size());
		long all = counted(() -> inTransaction(() -> sourceStandings.standings(forty)), answer);

		assertEquals(17, rows.leadIds().size());
		assertEquals(40, answer.get().size());
		assertEquals(READ_2, one);
		assertEquals(READ_2, all);
	}

	@Test
	void visitDates_oneRevisionOrForty_sameStatements() throws Exception {
		Built rows = built();
		List<String> forty = filledTo40(rows.buildings().stream()
				.flatMap(building -> Stream.of(building.first().checklistId(), building.second().checklistId()))
				.toList(), "REV");
		AtomicReference<Map<String, LocalDate>> answer = new AtomicReference<>();

		long one = counted(() -> inTransaction(() -> visitDates.visitDates(List.of(rows.one().second().checklistId()))),
				answer);
		assertEquals(1, answer.get().size());
		long all = counted(() -> inTransaction(() -> visitDates.visitDates(forty)), answer);

		assertEquals(40, forty.size());
		// every revision of the buildings but the marked first one of property 1
		assertEquals(15, answer.get().size());
		assertEquals(READ_3, one);
		assertEquals(READ_3, all);
	}

	@Test
	void visitDates_empty_noStatement() {
		AtomicReference<Map<String, LocalDate>> answer = new AtomicReference<>();

		long statements = counted(() -> inTransaction(() -> visitDates.visitDates(List.of())), answer);

		assertEquals(Map.of(), answer.get());
		assertEquals(0, statements);
	}

	@Test
	void visitors_oneRevisionOrForty_sameStatements() throws Exception {
		Built rows = built();
		List<String> forty = filledTo40(rows.buildings().stream()
				.flatMap(building -> Stream.of(building.first().checklistId(), building.second().checklistId()))
				.toList(), "REV");
		AtomicReference<Map<String, SourceVisitorsView>> answer = new AtomicReference<>();

		long one = counted(() -> inTransaction(() -> sourceVisitors.visitors(List.of(rows.one().first().checklistId()))),
				answer);
		assertEquals(1, answer.get().size());
		long all = counted(() -> inTransaction(() -> sourceVisitors.visitors(forty)), answer);

		assertEquals(40, forty.size());
		// every revision of the buildings, the marked first one of property 1 included
		assertEquals(16, answer.get().size());
		assertEquals(VISITORS, one);
		assertEquals(VISITORS, all);
	}

	@Test
	void ownerStandings_oneUserOrForty_sameStatements() throws Exception {
		Built rows = built();
		List<String> forty = filledTo40(rows.userIds(), "USER");
		AtomicReference<Map<String, OwnerStanding>> answer = new AtomicReference<>();

		long one = counted(() -> ownerStandings.ownerStandings(List.of(rows.one().owner().userId())), answer);
		assertEquals(1, answer.get().size());
		long all = counted(() -> ownerStandings.ownerStandings(forty), answer);

		assertEquals(40, answer.get().size());
		assertEquals(READ_4, one);
		assertEquals(READ_4, all);
	}

	/**
	 * Brokerage-agreement BR-4 (AU-4): whether an account is a staff account is read for every account found, so a set in
	 * which nobody may sign in reads the role names too; one in which nobody has a row reads none.
	 */
	@Test
	void ownerStandings_nobodyMaySignIn_roleNamesStillRead() throws Exception {
		List<String> locked = List.of(owner().userId(), owner().userId());
		locked.forEach(user -> assertEquals(1, jdbc.update("UPDATE users SET user_status = 'LOCK' WHERE id = ?", user)));
		List<String> forty = filledTo40(locked, "USER");
		AtomicReference<Map<String, OwnerStanding>> answer = new AtomicReference<>();

		long one = counted(() -> ownerStandings.ownerStandings(locked.subList(0, 1)), answer);
		assertEquals(1, answer.get().size());
		long all = counted(() -> ownerStandings.ownerStandings(forty), answer);
		assertEquals(40, answer.get().size());
		long withoutARow = counted(() -> ownerStandings.ownerStandings(unknown("USER", 40)), answer);

		assertEquals(READ_4, one);
		assertEquals(READ_4, all);
		assertEquals(READ_4 - 1, withoutARow);
	}

	@Test
	void staffPhones_onePhoneOrForty_sameStatements() {
		Set<String> forty = IntStream.range(0, 40).mapToObj(number -> String.format("+84700%06d", number))
				.collect(Collectors.toSet());
		AtomicReference<Map<String, Boolean>> answer = new AtomicReference<>();

		long one = counted(() -> staffPhones.staffPhones(Set.of("+84700000000")), answer);
		assertEquals(1, answer.get().size());
		long all = counted(() -> staffPhones.staffPhones(forty), answer);

		assertEquals(40, answer.get().size());
		assertEquals(STAFF_PHONES, one);
		assertEquals(STAFF_PHONES, all);
	}

	// ==================== the bounds (S6b-D7, E05S6b-P5) ====================

	@Test
	void forUnitsAndOwnershipOf_251Ids_refusedWithoutAStatement() throws Exception {
		Built rows = built();
		List<String> units = new ArrayList<>(List.of(rows.one().unitIds().getFirst()));
		units.addAll(unknown("UNIT", 250));
		List<String> properties = new ArrayList<>(List.of(rows.one().propertyId()));
		properties.addAll(unknown("PROP", 250));

		long forUnits = counter.count(() -> assertThrows(IllegalArgumentException.class, () -> unitIntakes.forUnits(units)));
		long ownershipOf = counter.count(() -> assertThrows(IllegalArgumentException.class,
				() -> ownership.ownershipOf(properties)));

		assertEquals(0, forUnits);
		assertEquals(0, ownershipOf);
	}

	@Test
	void standingsAndOwnerStandings_251Ids_everyIdAnsweredInTwoChunks() throws Exception {
		Built rows = built();
		String resurveyed = rows.one().first().leadId();
		int cycle = cycleOf(resurveyed);
		Map<String, Integer> leads = new LinkedHashMap<>();
		leads.put(resurveyed, cycle);
		unknown("LEAD", 250).forEach(leadId -> leads.put(leadId, 1));
		String owner = rows.one().owner().userId();
		List<String> users = new ArrayList<>(List.of(owner));
		users.addAll(unknown("USER", 250));
		AtomicReference<Map<String, SourceStandingView>> standings = new AtomicReference<>();
		AtomicReference<Map<String, OwnerStanding>> ownerAnswer = new AtomicReference<>();

		long standingStatements = counted(() -> inTransaction(() -> sourceStandings.standings(leads)), standings);
		long ownerStatements = counted(() -> ownerStandings.ownerStandings(users), ownerAnswer);

		assertEquals(251, standings.get().size());
		assertEquals(inTransaction(() -> sourceStandings.standings(Map.of(resurveyed, cycle))).get(resurveyed),
				standings.get().get(resurveyed));
		assertEquals(READ_2 + 1, standingStatements);
		assertEquals(251, ownerAnswer.get().size());
		assertEquals(owners.ownerStanding(owner), ownerAnswer.get().get(owner));
		users.subList(1, users.size()).forEach(user -> assertEquals(new OwnerStanding(false, false, -1),
				ownerAnswer.get().get(user)));
		assertEquals(READ_4 + 1, ownerStatements);
	}

	@Test
	void visitDates_251Ids_refusedWithoutAStatement() throws Exception {
		Built rows = built();
		List<String> revisions = new ArrayList<>(List.of(rows.one().second().checklistId()));
		revisions.addAll(unknown("REV", 250));

		long statements = counter.count(() -> assertThrows(IllegalArgumentException.class,
				() -> inTransaction(() -> visitDates.visitDates(revisions))));

		assertEquals(0, statements);
	}
}
