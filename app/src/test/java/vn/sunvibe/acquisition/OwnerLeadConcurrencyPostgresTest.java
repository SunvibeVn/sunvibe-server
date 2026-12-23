package vn.sunvibe.acquisition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.auth.core.domain.model.user.enums.UserStatus;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;

/**
 * Concurrent staff changes on PostgreSQL (acquisition-owner-lead-queue Q9-10, BR-9, E-5): two changes of one lead made
 * on the same version both pass the version check, then race on the row version of the update; the loser is a 409
 * {@code CONCURRENT_MODIFICATION}, never a 500, and leaves neither the lead nor a history entry behind. Two
 * assignments of a new ward race on the primary key, which the native upsert absorbs. Each case starts both HTTP calls
 * at one gate, 5 rounds with fresh leads (or a ward emptied again). The DUPLICATE closes (SV-003) force their order
 * instead: the test holds a row lock and sees each command wait on it in pg_stat_activity before it starts the next,
 * and the lock queue then runs them in that order. Real logins; the ward Bà Nà has nobody, Hòa Vang is used by no other
 * test class. Every lead, territory and user made here is removed afterwards. Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OwnerLeadConcurrencyPostgresTest {

	private static final String LEADS = "/api/v1/staff/owner-leads";
	private static final String TERRITORIES = "/api/v1/staff/sale-territories";
	private static final String BA_NA = "20308";
	private static final String HOA_VANG = "20320";
	private static final int ROUNDS = 5;
	/** The call-back time of {@link #submitWithCallBack()}. */
	private static final String CALL_BACK = "2027-01-20T03:00:00Z";

	/** Phones 0982xxxxxx, apart from the other acquisition test classes. */
	private static final AtomicInteger PHONE_SEQUENCE = new AtomicInteger(1);

	@Value("${local.server.port}")
	private int port;

	@Autowired
	private UserDomainRepository userRepository;

	@Autowired
	private BCryptPasswordEncoder passwordEncoder;

	@Autowired
	private IdGenerator<String> ulidGenerator;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private AcquisitionApiTestSupport api;
	private ExecutorService executor;
	private final List<String> userIds = new ArrayList<>();
	private final List<String> leadIds = new ArrayList<>();

	private TestUser sale1;
	private TestUser sale2;
	private TestUser saleLeader;
	private TestUser admin;

	@BeforeAll
	void setUp() throws Exception {
		api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator);
		executor = Executors.newFixedThreadPool(2);
		sale1 = loggedIn("SALE");
		sale2 = loggedIn("SALE");
		saleLeader = loggedIn("SALE_LEADER");
		admin = loggedIn("ADMIN");
	}

	@AfterEach
	void removeTerritoriesAndLeads() {
		jdbc.update("delete from sale_territories where ward_code = ?", HOA_VANG);
		jdbc.update("delete from sale_territory_changes where ward_code = ?", HOA_VANG);
		AcquisitionApiTestSupport.deleteLeads(jdbc, leadIds);
		leadIds.clear();
	}

	@AfterAll
	void tearDown() {
		executor.shutdownNow();
		AcquisitionApiTestSupport.deleteUsers(jdbc, userIds);
		api.http().close();
	}

	/**
	 * Q9-10, acquisition-owner-lead-queue E-5: a leader gives one NEW lead to sale1 and to sale2 at the same moment,
	 * both on the version they read: one 200, one 409, one assignment entry, and the lead belongs to the winner.
	 */
	@Test
	void assign_twoConcurrentOnTheSameVersion_oneOkOneConflict() throws Exception {
		List<TestUser> assignees = List.of(sale1, sale2);
		for (int round = 1; round <= ROUNDS; round++) {
			String lead = submit();
			assertEquals("NEW", status(lead));
			long version = version(lead);

			List<Result> results = race(i -> api.post(saleLeader, LEADS + "/" + lead + "/assign",
					Map.of("assigneeUserId", assignees.get(i).userId(), "expectedVersion", version)));

			String context = "round " + round + ": " + statuses(results);
			int winner = assertOneOkOneConflict(results, context);
			assertEquals(assignees.get(winner).userId(), results.get(winner).body().path("assignedUserId").asString());
			assertEquals(version + 1, results.get(winner).body().path("version").asLong(), context);
			assertEquals(1, count("select count(*) from owner_lead_activities where lead_id = ? "
					+ "and type in ('ASSIGNED', 'REASSIGNED')", lead), context);
			assertEquals(assignees.get(winner).userId(), jdbc.queryForObject(
					"select to_assignee_id from owner_lead_activities where lead_id = ? and type = 'ASSIGNED'",
					String.class, lead), context);
			assertEquals(assignees.get(winner).userId(), assignee(lead), context);
			assertEquals("ASSIGNED", status(lead), context);
			assertEquals(version + 1, version(lead), context);
		}
	}

	/**
	 * Q9-10, acquisition-owner-lead-queue BR-9: two status changes of one ASSIGNED lead on the same version: one 200,
	 * one 409, one STATUS_CHANGED entry, and the lead has the winner's status.
	 */
	@Test
	void statusChange_twoConcurrentOnTheSameVersion_oneOkOneConflict() throws Exception {
		List<String> targets = List.of("CONTACTED", "ON_HOLD");
		for (int round = 1; round <= ROUNDS; round++) {
			String lead = submit();
			Result assigned = api.post(saleLeader, LEADS + "/" + lead + "/assign",
					Map.of("assigneeUserId", sale1.userId(), "expectedVersion", version(lead)));
			assertEquals(200, assigned.status(), assigned.rawBody());
			long version = assigned.body().path("version").asLong();

			List<Result> results = race(i -> api.post(sale1, LEADS + "/" + lead + "/status-changes",
					Map.of("toStatus", targets.get(i), "expectedVersion", version)));

			String context = "round " + round + ": " + statuses(results);
			int winner = assertOneOkOneConflict(results, context);
			assertEquals(targets.get(winner), results.get(winner).body().path("status").asString(), context);
			assertEquals(1, count("select count(*) from owner_lead_activities where lead_id = ? "
					+ "and type = 'STATUS_CHANGED'", lead), context);
			assertEquals(targets.get(winner), jdbc.queryForObject("select to_status from owner_lead_activities "
					+ "where lead_id = ? and type = 'STATUS_CHANGED'", String.class, lead), context);
			assertEquals(targets.get(winner), status(lead), context);
			assertEquals(version + 1, version(lead), context);
		}
	}

	/**
	 * Q9-12, acquisition-owner-lead-queue BR-5: an ADMIN gives a ward nobody holds to sale1 and to sale2 at the same
	 * moment: the second waits for the lock of the ward and then changes the person the first one gave it to, so both
	 * answer 200, one row remains (the person of the change committed last) and each change of person wrote its row.
	 */
	@Test
	void put_territory_twoConcurrentOnNewWard_bothSucceedOneRowRemains() throws Exception {
		List<TestUser> holders = List.of(sale1, sale2);
		for (int round = 1; round <= ROUNDS; round++) {
			jdbc.update("delete from sale_territories where ward_code = ?", HOA_VANG);
			jdbc.update("delete from sale_territory_changes where ward_code = ?", HOA_VANG);

			List<Result> results = race(i -> api.put(admin, TERRITORIES + "/" + HOA_VANG,
					Map.of("userId", holders.get(i).userId())));

			String context = "round " + round + ": " + statuses(results);
			for (int i = 0; i < results.size(); i++) {
				assertEquals(200, results.get(i).status(), context + ", " + results.get(i).rawBody());
				assertEquals(holders.get(i).userId(), results.get(i).body().path("userId").asString(), context);
			}
			List<String> rows = jdbc.queryForList("select user_id from sale_territories where ward_code = ?",
					String.class, HOA_VANG);
			assertEquals(1, rows.size(), context);
			assertTrue(Set.of(sale1.userId(), sale2.userId()).contains(rows.get(0)), context);
			assertEquals(Set.of(sale1.userId(), sale2.userId()), Set.copyOf(jdbc.queryForList(
					"select new_user_id from sale_territory_changes where ward_code = ?", String.class, HOA_VANG)),
					context);
			assertEquals(2, count("select count(*) from sale_territory_changes where ward_code = ?", HOA_VANG),
					context);
		}
	}

	/**
	 * acquisition-owner-lead-queue BR-10: every change of person names the person before it, so the changes of a ward
	 * form a chain. Here two people are given a free ward: the second change starts while the first is not committed,
	 * waits for it, and records the first person as the one it replaces.
	 */
	@Test
	void put_territory_behindAnotherPut_recordsThePersonItReplaces() throws Exception {
		List<Result> results = territoryChanges(() -> putTerritory(sale1), () -> putTerritory(sale2));

		assertEquals(List.of(200, 200), statuses(results));
		assertEquals(List.of("nobody > sale1", "sale1 > sale2"), territoryChain());
		assertEquals(List.of(sale2.userId()), territoryHolders());
	}

	/** The same for a removal behind a change of person: it records the person it really removes. */
	@Test
	void delete_territory_behindAPut_recordsThePersonItRemoves() throws Exception {
		assertEquals(200, putTerritory(sale1).status());

		List<Result> results = territoryChanges(() -> putTerritory(sale2), this::deleteTerritory);

		assertEquals(List.of(200, 204), statuses(results));
		assertEquals(List.of("nobody > sale1", "sale1 > sale2", "sale2 > nobody"), territoryChain());
		assertEquals(List.of(), territoryHolders());
	}

	/** An assignment behind the removal of the same person is not "nothing changes": the ward is theirs afterwards. */
	@Test
	void put_territory_behindTheRemovalOfTheSamePerson_givesTheWardBack() throws Exception {
		assertEquals(200, putTerritory(sale1).status());

		List<Result> results = territoryChanges(this::deleteTerritory, () -> putTerritory(sale1));

		assertEquals(List.of(204, 200), statuses(results));
		assertEquals(List.of("nobody > sale1", "sale1 > nobody", "nobody > sale1"), territoryChain());
		assertEquals(List.of(sale1.userId()), territoryHolders());
	}

	/** Two removals at once: both answer 204 as one after the other does, and the change is recorded once. */
	@Test
	void delete_territory_behindAnotherDelete_recordsOneRemoval() throws Exception {
		assertEquals(200, putTerritory(sale1).status());

		List<Result> results = territoryChanges(this::deleteTerritory, this::deleteTerritory);

		assertEquals(List.of(204, 204), statuses(results));
		assertEquals(List.of("nobody > sale1", "sale1 > nobody"), territoryChain());
		assertEquals(List.of(), territoryHolders());
	}

	/**
	 * acquisition-owner-lead-bulk-assign AC-10 (b): a bulk assignment to sale1 and a single assignment to sale2 of one NEW
	 * lead, both on the version read before, started at one gate. Both orders are valid ends, so the order is not forced:
	 * per round exactly one wins (bulk ASSIGNED or single 200); the loser is the bulk with 200 and STALE or the single
	 * with 409 CONCURRENT_MODIFICATION on expectedVersion; never a 500; one assignment entry, the lead held by the winner.
	 */
	@Test
	void assignLeads_vsSingleAssignOnTheSameVersion_oneWinnerPerRound() throws Exception {
		for (int round = 1; round <= ROUNDS; round++) {
			String lead = submit();
			assertEquals("NEW", status(lead));
			long version = version(lead);

			List<Result> results = race(i -> i == 0
					? api.post(saleLeader, LEADS + "/assignments", Map.of("assigneeUserId", sale1.userId(), "leads",
							List.of(Map.of("leadId", lead, "expectedVersion", version))))
					: api.post(saleLeader, LEADS + "/" + lead + "/assign",
							Map.of("assigneeUserId", sale2.userId(), "expectedVersion", version)));

			String context = "round " + round + ": " + statuses(results);
			Result bulk = results.get(0);
			Result single = results.get(1);
			assertEquals(200, bulk.status(), context + ", " + bulk.rawBody());
			assertEquals(lead, bulk.body().path("results").path(0).path("leadId").asString(), context);
			String outcome = bulk.body().path("results").path(0).path("outcome").asString();
			TestUser winner;
			if (outcome.equals("ASSIGNED")) {
				assertEquals(409, single.status(), context + ", " + single.rawBody());
				assertEquals("CONCURRENT_MODIFICATION", single.body().path("code").asString(), single.rawBody());
				assertEquals(1, single.body().path("errors").size(), single.rawBody());
				assertEquals("expectedVersion", single.body().path("errors").get(0).path("field").asString(),
						single.rawBody());
				winner = sale1;
			} else {
				assertEquals("STALE", outcome, context + ", " + bulk.rawBody());
				assertEquals(200, single.status(), context + ", " + single.rawBody());
				winner = sale2;
			}
			assertEquals(1, count("select count(*) from owner_lead_activities where lead_id = ? "
					+ "and type in ('ASSIGNED', 'REASSIGNED')", lead), context);
			assertEquals(winner.userId(), jdbc.queryForObject(
					"select to_assignee_id from owner_lead_activities where lead_id = ? and type = 'ASSIGNED'",
					String.class, lead), context);
			assertEquals(winner.userId(), assignee(lead), context);
			assertEquals("ASSIGNED", status(lead), context);
			assertEquals(version + 1, version(lead), context);
		}
	}

	/**
	 * acquisition-owner-lead-queue BR-9, SV-003 DC-8: two DUPLICATE closes of one lead on the same version, forced to
	 * wait in this order on a row lock the test holds: the first waiter closes the lead, the second is a 409
	 * CONCURRENT_MODIFICATION on expectedVersion (never a 500), and the lead names the first original.
	 */
	@Test
	void statusChange_twoDuplicateClosesWaitingOnOneLead_oneOkOneConflict() throws Exception {
		String lead = submit();
		String first = submit();
		String second = submit();
		long version = version(lead);

		List<Result> results = new ArrayList<>();
		try (ExecutorService pool = Executors.newCachedThreadPool()) {
			Future<Result> toFirst;
			Future<Result> toSecond;
			try (Hold hold = new Hold(pool, "select id from owner_leads where id = ? for no key update", lead)) {
				toFirst = pool.submit(() -> closeAsDuplicate(lead, first, version));
				awaitWaiters(1);
				toSecond = pool.submit(() -> closeAsDuplicate(lead, second, version));
				awaitWaiters(2);
			}
			results.add(toFirst.get(60, TimeUnit.SECONDS));
			results.add(toSecond.get(60, TimeUnit.SECONDS));
		}

		String context = statuses(results).toString();
		assertEquals(0, assertOneOkOneConflict(results, context), context);
		assertEquals("DUPLICATE", status(lead));
		assertEquals(first, duplicateOf(lead));
		assertEquals(version + 1, version(lead));
		assertEquals(1, count("select count(*) from owner_lead_activities where lead_id = ? "
				+ "and type = 'STATUS_CHANGED'", lead));
	}

	/**
	 * [DEL-8] SV003-D4, DC-5: the link A→B is in flight (it waits on B, which the test holds) when B→C starts and waits
	 * behind it; B→C then sees the link and gets the 409 of a lead another lead names as its original. No chain.
	 */
	@Test
	void duplicate_linkBeforeItsOriginalCloses_refusesTheOriginalWithoutAChain() throws Exception {
		String a = submit();
		String b = submit();
		String c = submit();
		long versionA = version(a);
		long versionB = version(b);

		Result aToB;
		Result bToC;
		try (ExecutorService pool = Executors.newCachedThreadPool()) {
			Future<Result> first;
			Future<Result> second;
			try (Hold hold = new Hold(pool, "select id from owner_leads where id = ? for no key update", b)) {
				first = pool.submit(() -> closeAsDuplicate(a, b, versionA));
				awaitWaiters(1);
				second = pool.submit(() -> closeAsDuplicate(b, c, versionB));
				awaitWaiters(2);
			}
			aToB = first.get(60, TimeUnit.SECONDS);
			bToC = second.get(60, TimeUnit.SECONDS);
		}

		assertEquals(200, aToB.status(), aToB.rawBody());
		assertEquals(409, bToC.status(), bToC.rawBody());
		assertEquals("INVALID_STATE_TRANSITION", bToC.body().path("code").asString(), bToC.rawBody());
		assertEquals(1, bToC.body().path("errors").size(), bToC.rawBody());
		var error = bToC.body().path("errors").get(0);
		assertEquals("toStatus", error.path("field").asString(), bToC.rawBody());
		List<String> allowed = new ArrayList<>();
		error.path("allowedValues").forEach(value -> allowed.add(value.asString()));
		assertEquals(List.of("REJECTED", "WITHDRAWN"), allowed, bToC.rawBody());
		assertEquals(b, duplicateOf(a));
		assertEquals("NEW", status(b));
		assertEquals(versionB, version(b));
		assertEquals(0, storedChains(a, b, c));
	}

	/**
	 * [DEL-8] SV003-D4, DC-6: the close B→C is in flight (it waits on B, which the test holds) when the link A→B
	 * starts and waits behind it; A→B then reads B as DUPLICATE and gets the C-17 400 on duplicateOfLeadId. No chain.
	 */
	@Test
	void duplicate_originalClosesBeforeTheLinkToIt_refusesTheLinkWithoutAChain() throws Exception {
		String a = submit();
		String b = submit();
		String c = submit();
		long versionA = version(a);
		long versionB = version(b);

		Result bToC;
		Result aToB;
		try (ExecutorService pool = Executors.newCachedThreadPool()) {
			Future<Result> first;
			Future<Result> second;
			try (Hold hold = new Hold(pool, "select id from owner_leads where id = ? for no key update", b)) {
				first = pool.submit(() -> closeAsDuplicate(b, c, versionB));
				awaitWaiters(1);
				second = pool.submit(() -> closeAsDuplicate(a, b, versionA));
				awaitWaiters(2);
			}
			bToC = first.get(60, TimeUnit.SECONDS);
			aToB = second.get(60, TimeUnit.SECONDS);
		}

		assertEquals(200, bToC.status(), bToC.rawBody());
		assertEquals(c, duplicateOf(b));
		assertEquals(400, aToB.status(), aToB.rawBody());
		assertEquals("VALIDATION_FAILED", aToB.body().path("code").asString(), aToB.rawBody());
		assertEquals(1, aToB.body().path("errors").size(), aToB.rawBody());
		assertEquals("duplicateOfLeadId", aToB.body().path("errors").get(0).path("field").asString(),
				aToB.rawBody());
		assertEquals("NEW", status(a));
		assertEquals(null, duplicateOf(a));
		assertEquals(versionA, version(a));
		assertEquals(0, storedChains(a, b, c));
	}

	/**
	 * [DEL-8] SV003-D4, DC-7: A→B and B→A at once, both waiting on the two rows the test holds: the first waiter
	 * closes A, the other then reads A as DUPLICATE and gets the C-17 400 on duplicateOfLeadId. No cycle.
	 */
	@Test
	void duplicate_oppositeLinksAtOnce_keepOnlyTheFirst() throws Exception {
		String a = submit();
		String b = submit();
		long versionA = version(a);
		long versionB = version(b);

		Result aToB;
		Result bToA;
		try (ExecutorService pool = Executors.newCachedThreadPool()) {
			Future<Result> first;
			Future<Result> second;
			try (Hold hold = new Hold(pool, "select id from owner_leads where id in (?, ?) for no key update", a,
					b)) {
				first = pool.submit(() -> closeAsDuplicate(a, b, versionA));
				awaitWaiters(1);
				second = pool.submit(() -> closeAsDuplicate(b, a, versionB));
				awaitWaiters(2);
			}
			aToB = first.get(60, TimeUnit.SECONDS);
			bToA = second.get(60, TimeUnit.SECONDS);
		}

		assertEquals(200, aToB.status(), aToB.rawBody());
		assertEquals(400, bToA.status(), bToA.rawBody());
		assertEquals("VALIDATION_FAILED", bToA.body().path("code").asString(), bToA.rawBody());
		assertEquals(1, bToA.body().path("errors").size(), bToA.rawBody());
		assertEquals("duplicateOfLeadId", bToA.body().path("errors").get(0).path("field").asString(),
				bToA.rawBody());
		assertEquals(b, duplicateOf(a));
		assertEquals("NEW", status(b));
		assertEquals(null, duplicateOf(b));
		assertEquals(versionB, version(b));
		assertEquals(0, storedChains(a, b));
	}

	/**
	 * SV-397: a DUPLICATE close locks two leads in ascending id order. Whichever of the two comes first, a lead of someone
	 * else is neither locked nor waited for: the 404 comes while another transaction holds the row, nothing is written.
	 */
	@Test
	void statusChange_duplicateOnALeadOfSomeoneElseThatIsBeingChanged_isNotFoundWithoutWaiting() throws Exception {
		String before = submitAssignedTo(sale2);
		String original = submitAssignedTo(sale1);
		String after = submitAssignedTo(sale2);
		assertTrue(before.compareTo(original) < 0 && original.compareTo(after) < 0, "one lead on each side");

		for (String lead : List.of(before, after)) {
			long version = version(lead);
			try (ExecutorService pool = Executors.newCachedThreadPool();
					Hold hold = new Hold(pool, "select id from owner_leads where id = ? for no key update", lead)) {
				Result close = pool.submit(() -> closeAsDuplicate(sale1, lead, original, version))
						.get(60, TimeUnit.SECONDS);

				assertEquals(404, close.status(), close.rawBody());
				assertEquals("NOT_FOUND", close.body().path("code").asString(), close.rawBody());
			}
			assertEquals("ASSIGNED", status(lead));
			assertEquals(version, version(lead));
		}
	}

	/**
	 * SV-397, acquisition-owner-lead-queue BR-1, BR-2: a lead that a running command takes away from the caller is still
	 * waited for, and is then the 404 of a lead of someone else, not a 409 on its version.
	 */
	@Test
	void statusChange_duplicateWhileTheLeadIsReassigned_waitsAndIsNotFound() throws Exception {
		String lead = submitAssignedTo(sale1);
		String original = submitAssignedTo(sale1);
		long version = version(lead);

		List<Result> results = behind(lead,
				() -> api.post(saleLeader, LEADS + "/" + lead + "/assign",
						Map.of("assigneeUserId", sale2.userId(), "expectedVersion", version)),
				() -> closeAsDuplicate(sale1, lead, original, version));

		assertEquals(200, results.get(0).status(), results.get(0).rawBody());
		assertEquals(404, results.get(1).status(), results.get(1).rawBody());
		assertEquals("ASSIGNED", status(lead));
		assertEquals(sale2.userId(), assignee(lead));
	}

	/**
	 * SV-104 ACQ-07, acquisition-owner-lead-queue BR-8: a close is in flight (it waits on the row the test holds) when
	 * a plain note starts: the note waits behind it, then sees the closed lead and is refused; no note after the close.
	 */
	@Test
	void note_whileACloseIsInFlight_waitsAndIsRefused() throws Exception {
		String lead = submitAssignedTo(sale1);
		long version = version(lead);

		List<Result> results = behind(lead,
				() -> api.post(sale1, LEADS + "/" + lead + "/status-changes",
						Map.of("toStatus", "REJECTED", "expectedVersion", version, "reason", "Không phù hợp")),
				() -> api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "Đã gọi")));

		assertEquals(200, results.get(0).status(), results.get(0).rawBody());
		Result note = results.get(1);
		assertEquals(409, note.status(), note.rawBody());
		assertEquals("INVALID_STATE_TRANSITION", note.body().path("code").asString(), note.rawBody());
		assertEquals("status", note.body().path("errors").path(0).path("field").asString(), note.rawBody());
		assertEquals(0, notes(lead));
	}

	/**
	 * SV-104 ACQ-07, acquisition-owner-lead-queue BR-1, BR-2: the lead is being given to sale2 when sale1 writes a plain
	 * note: the note waits, and is then the 404 of a lead of someone else.
	 */
	@Test
	void note_whileTheLeadIsReassigned_waitsAndIsNotFound() throws Exception {
		String lead = submitAssignedTo(sale1);
		long version = version(lead);

		List<Result> results = behind(lead,
				() -> api.post(saleLeader, LEADS + "/" + lead + "/assign",
						Map.of("assigneeUserId", sale2.userId(), "expectedVersion", version)),
				() -> api.post(sale1, LEADS + "/" + lead + "/activities", Map.of("note", "Đã gọi")));

		assertEquals(200, results.get(0).status(), results.get(0).rawBody());
		assertEquals(404, results.get(1).status(), results.get(1).rawBody());
		assertEquals(0, notes(lead));
	}

	/**
	 * acquisition-owner-lead-queue BR-9: a note with a next action time writes the lead row, so the later of two changes
	 * is refused: 409 CONCURRENT_MODIFICATION, which names no field because a note sends no version.
	 */
	@Test
	void noteWithNextAction_whileACloseIsInFlight_isAConflictWithoutField() throws Exception {
		String lead = submitAssignedTo(sale1);
		long version = version(lead);

		List<Result> results = behind(lead,
				() -> api.post(sale1, LEADS + "/" + lead + "/status-changes",
						Map.of("toStatus", "REJECTED", "expectedVersion", version, "reason", "Không phù hợp")),
				() -> api.post(sale1, LEADS + "/" + lead + "/activities",
						Map.of("note", "Hẹn gọi lại", "nextActionAt", "2027-01-20T03:00:00Z")));

		assertEquals(200, results.get(0).status(), results.get(0).rawBody());
		Result note = results.get(1);
		assertEquals(409, note.status(), note.rawBody());
		assertEquals("CONCURRENT_MODIFICATION", note.body().path("code").asString(), note.rawBody());
		assertEquals(0, note.body().path("errors").size(), note.rawBody());
		assertEquals(0, notes(lead));
	}

	/**
	 * acquisition-owner-lead-queue-ui DS-9: a note that ends a call-back waits behind the close and is refused by its
	 * result, whether the time it names is the lead's or not; a 409 of the status, not of a lost write.
	 */
	@ParameterizedTest
	@ValueSource(strings = {CALL_BACK, "2027-01-20T02:00:00Z"})
	void noteWithEndedTime_whileACloseIsInFlight_waitsAndIsRefused(String ended) throws Exception {
		String lead = submitWithCallBack();
		long version = version(lead);

		List<Result> results = behind(lead,
				() -> api.post(sale1, LEADS + "/" + lead + "/status-changes",
						Map.of("toStatus", "REJECTED", "expectedVersion", version, "reason", "Không phù hợp")),
				() -> api.post(sale1, LEADS + "/" + lead + "/activities",
						Map.of("note", "Đã gọi", "completedNextActionAt", ended)));

		assertEquals(200, results.get(0).status(), results.get(0).rawBody());
		Result note = results.get(1);
		assertEquals(409, note.status(), note.rawBody());
		assertEquals("INVALID_STATE_TRANSITION", note.body().path("code").asString(), note.rawBody());
		assertEquals("status", note.body().path("errors").path(0).path("field").asString(), note.rawBody());
		assertEquals(1, notes(lead));
		assertEquals(version + 1, version(lead));
	}

	/** acquisition-owner-lead-queue-ui DS-9: behind a reassignment it is the 404 of a lead of someone else. */
	@ParameterizedTest
	@ValueSource(strings = {CALL_BACK, "2027-01-20T02:00:00Z"})
	void noteWithEndedTime_whileTheLeadIsReassigned_waitsAndIsNotFound(String ended) throws Exception {
		String lead = submitWithCallBack();
		long version = version(lead);

		List<Result> results = behind(lead,
				() -> api.post(saleLeader, LEADS + "/" + lead + "/assign",
						Map.of("assigneeUserId", sale2.userId(), "expectedVersion", version)),
				() -> api.post(sale1, LEADS + "/" + lead + "/activities",
						Map.of("note", "Đã gọi", "completedNextActionAt", ended)));

		assertEquals(200, results.get(0).status(), results.get(0).rawBody());
		assertEquals(404, results.get(1).status(), results.get(1).rawBody());
		assertEquals(1, notes(lead));
		assertEquals(version + 1, version(lead));
		assertEquals(1, count("select count(*) from owner_leads where id = ? and next_action_at = ?::timestamptz",
				lead, CALL_BACK));
	}

	/**
	 * acquisition-owner-lead-queue-ui DS-D4: a colleague sets another call-back while a note ends the one its writer
	 * saw. Both are saved, the lead keeps the new time, and the second note names no ended one.
	 */
	@Test
	void noteWithEndedTime_whileAnotherTimeIsSet_waitsAndKeepsTheNewTime() throws Exception {
		String lead = submitWithCallBack();
		long version = version(lead);
		String later = "2027-01-21T03:00:00Z";

		List<Result> results = behind(lead,
				() -> api.post(saleLeader, LEADS + "/" + lead + "/activities",
						Map.of("note", "Hẹn lại", "nextActionAt", later)),
				() -> api.post(sale1, LEADS + "/" + lead + "/activities",
						Map.of("note", "Đã gọi", "completedNextActionAt", CALL_BACK)));

		assertEquals(201, results.get(0).status(), results.get(0).rawBody());
		Result ending = results.get(1);
		assertEquals(201, ending.status(), ending.rawBody());
		assertTrue(ending.body().path("activity").path("completedNextActionAt").isNull(), ending.rawBody());
		assertEquals(later, ending.body().path("lead").path("nextActionAt").asString());
		assertEquals(version + 1, version(lead));
		assertEquals(3, notes(lead));
	}

	/** acquisition-owner-lead-queue-ui DS-9: two notes end one call-back at once; both are saved, one names it. */
	@Test
	void twoNotesWithTheSameEndedTime_atOnce_bothSavedAndOneNamesIt() throws Exception {
		String lead = submitWithCallBack();
		long version = version(lead);

		List<Result> results = behind(lead,
				() -> api.post(sale1, LEADS + "/" + lead + "/activities",
						Map.of("note", "Đã gọi", "completedNextActionAt", CALL_BACK)),
				() -> api.post(saleLeader, LEADS + "/" + lead + "/activities",
						Map.of("note", "Đã gọi hộ", "completedNextActionAt", CALL_BACK)));

		for (Result result : results) {
			assertEquals(201, result.status(), result.rawBody());
			assertTrue(result.body().path("lead").path("nextActionAt").isNull(), result.rawBody());
		}
		assertEquals(1, count("select count(*) from owner_lead_activities where lead_id = ?"
				+ " and completed_next_action_at = ?::timestamptz", lead, CALL_BACK));
		assertEquals(version + 1, version(lead));
		assertEquals(3, notes(lead));
	}

	/** SV-104 ACQ-07: notes do not wait on each other: one is written while another reader shares the row. */
	@Test
	void note_whileAnotherNoteSharesTheRow_doesNotWait() throws Exception {
		String lead = submitAssignedTo(sale1);

		try (ExecutorService pool = Executors.newCachedThreadPool();
				Hold hold = new Hold(pool, "select id from owner_leads where id = ? for share", lead)) {
			Result note = pool.submit(() -> api.post(sale1, LEADS + "/" + lead + "/activities",
					Map.of("note", "Đã gọi"))).get(60, TimeUnit.SECONDS);

			assertEquals(201, note.status(), note.rawBody());
		}
		assertEquals(1, notes(lead));
	}

	/**
	 * A lead the caller may not see is neither locked nor waited for: the 404 comes while another transaction still
	 * holds the row, as fast as for an unknown id, and a note cannot hold up the work of others on it.
	 */
	@Test
	void note_onALeadOfSomeoneElseThatIsBeingChanged_isNotFoundWithoutWaiting() throws Exception {
		String lead = submitAssignedTo(sale2);

		try (ExecutorService pool = Executors.newCachedThreadPool();
				Hold hold = new Hold(pool, "select id from owner_leads where id = ? for no key update", lead)) {
			Result note = pool.submit(() -> api.post(sale1, LEADS + "/" + lead + "/activities",
					Map.of("note", "Đã gọi"))).get(60, TimeUnit.SECONDS);

			assertEquals(404, note.status(), note.rawBody());
		}
		assertEquals(0, notes(lead));
	}

	/** acquisition-owner-lead-queue-ui DS-9, DS-14: nor is it for a note that ends a call-back, with its own lock. */
	@Test
	void noteWithEndedTime_onALeadOfSomeoneElseThatIsBeingChanged_isNotFoundWithoutWaiting() throws Exception {
		String lead = submitAssignedTo(sale2);

		try (ExecutorService pool = Executors.newCachedThreadPool();
				Hold hold = new Hold(pool, "select id from owner_leads where id = ? for no key update", lead)) {
			Result note = pool.submit(() -> api.post(sale1, LEADS + "/" + lead + "/activities",
					Map.of("note", "Đã gọi", "completedNextActionAt", CALL_BACK))).get(60, TimeUnit.SECONDS);

			assertEquals(404, note.status(), note.rawBody());
		}
		assertEquals(0, notes(lead));
	}

	// ==================== the key of a note (SV-245, history-pages spec HP-10) ====================

	/**
	 * HP-10: the first request holds the lock of the key and waits on the lead's row; the retry waits for the key, not
	 * for the row, and answers with the note the first one saved.
	 */
	@Test
	void note_sameKeyWhileTheFirstIsInFlight_waitsAndReplays() throws Exception {
		String lead = submitAssignedTo(sale1);
		Callable<Result> send = () -> note(lead, "race-plain-0001", Map.of("note", "Đã gọi"));

		List<Result> results = sentTwice(lead, send);

		assertSavedOnceAndReplayed(results);
		assertEquals(1, notes(lead));
	}

	/** HP-10, HP-14: a note that writes the lead reads it without a lock; only the key keeps the retry from it. */
	@Test
	void noteWithNextAction_sameKeyInFlight_writesTheLeadOnce() throws Exception {
		String lead = submitAssignedTo(sale1);
		long version = version(lead);
		Callable<Result> send = () -> note(lead, "race-next-0001",
				Map.of("note", "Hẹn gọi lại", "nextActionAt", "2027-01-20T03:00:00Z"));

		List<Result> results = sentTwice(lead, send);

		assertSavedOnceAndReplayed(results);
		assertEquals(1, notes(lead));
		assertEquals(version + 1, version(lead));
	}

	/**
	 * HP-10: the lead changes under the first request, which loses with 409 and rolls back, its key with it. The retry
	 * that waited finds no key, reads the lead as it is now and saves the note.
	 */
	@Test
	void note_sameKeyWhenTheFirstRollsBack_isSaved() throws Exception {
		String lead = submitAssignedTo(sale1);
		long version = version(lead);
		Callable<Result> send = () -> note(lead, "race-rollback-0001",
				Map.of("note", "Hẹn gọi lại", "nextActionAt", "2027-01-20T03:00:00Z"));

		Future<Result> first;
		Future<Result> second;
		try (ExecutorService pool = Executors.newCachedThreadPool()) {
			try (Hold hold = new Hold(pool,
					"update owner_leads set version = version + 1 where id = ? returning id", lead)) {
				first = pool.submit(send);
				awaitWaiters(1);
				second = pool.submit(send);
				awaitWaiters(2);
			}
			assertEquals(409, first.get(60, TimeUnit.SECONDS).status(), first.get().rawBody());
			assertEquals("CONCURRENT_MODIFICATION", first.get().body().path("code").asString());
			assertEquals(201, second.get(60, TimeUnit.SECONDS).status(), second.get().rawBody());
			assertNull(second.get().header("Idempotent-Replayed"));
		}
		assertEquals(1, notes(lead));
		assertEquals(version + 2, version(lead));
	}

	/**
	 * A sending that never ends must not collect the connections of its retries: after 3 seconds a retry is refused
	 * and saves nothing. Once the key is free the same request is saved.
	 */
	@Test
	void note_keyNotFreeInTime_returns409AndSavesNothing() throws Exception {
		String lead = submitAssignedTo(sale1);
		Callable<Result> send = () -> note(lead, "race-stuck-0001", Map.of("note", "Đã gọi"));

		Result refused;
		try (ExecutorService pool = Executors.newCachedThreadPool();
				Hold hold = new Hold(pool, "select pg_advisory_xact_lock(?, hashtext(?))", 0x4E4F5445,
						sale1.userId() + ":race-stuck-0001")) {
			refused = pool.submit(send).get(20, TimeUnit.SECONDS);
		}
		assertEquals(0, notes(lead));
		Result saved = send.call();

		assertEquals(409, refused.status(), refused.rawBody());
		assertEquals("CONCURRENT_MODIFICATION", refused.body().path("code").asString());
		assertEquals(0, refused.body().path("errors").size(), refused.rawBody());
		assertEquals(201, saved.status(), saved.rawBody());
		assertNull(saved.header("Idempotent-Replayed"));
		assertEquals(1, notes(lead));
	}

	// ==================== Helpers ====================

	/**
	 * The same keyed note twice: the first holds the key and waits for the lead's row. That the second waits for the
	 * key, and not for the row too, is checked: two requests on the row would wake in any order.
	 */
	private List<Result> sentTwice(String leadId, Callable<Result> send) throws Exception {
		try (ExecutorService pool = Executors.newCachedThreadPool()) {
			Future<Result> first;
			Future<Result> second;
			try (Hold hold = new Hold(pool, "select id from owner_leads where id = ? for no key update", leadId)) {
				first = pool.submit(send);
				awaitWaiters(1);
				second = pool.submit(send);
				awaitWaiters(2);
				assertEquals(1, count("select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
						+ "and wait_event = 'advisory' and datname = current_database()"), "waiting for the key");
			}
			return List.of(first.get(60, TimeUnit.SECONDS), second.get(60, TimeUnit.SECONDS));
		}
	}

	private Result note(String leadId, String key, Map<String, Object> body) throws Exception {
		return api.send(api.request(sale1, LEADS + "/" + leadId + "/activities")
				.header("Content-Type", "application/json").header("Idempotency-Key", key)
				.POST(HttpRequest.BodyPublishers.ofString(api.json().writeValueAsString(body), StandardCharsets.UTF_8))
				.build());
	}

	private static void assertSavedOnceAndReplayed(List<Result> results) {
		assertEquals(List.of(201, 201), statuses(results), results.get(1).rawBody());
		assertNull(results.get(0).header("Idempotent-Replayed"));
		assertEquals("true", results.get(1).header("Idempotent-Replayed"));
		assertEquals(results.get(0).body(), results.get(1).body());
	}

	/**
	 * A row lock a test transaction takes on the pool and holds until it is closed (the Hold of
	 * IntakeConcurrencyPostgresTest, on the executor the test passes in).
	 */
	private final class Hold implements AutoCloseable {

		private final CountDownLatch held = new CountDownLatch(1);
		private final CountDownLatch release = new CountDownLatch(1);
		private final Future<?> owner;

		Hold(ExecutorService pool, String sql, Object... arguments) throws Exception {
			this(pool, () -> jdbc.query(sql, (RowCallbackHandler) row -> { }, arguments));
		}

		Hold(ExecutorService pool, Runnable lock) throws Exception {
			owner = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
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
			owner.get(30, TimeUnit.SECONDS);
		}
	}

	/**
	 * Waits until at least this many sessions of this test's database wait on a lock (pg_stat_activity), polling every
	 * 20 ms for at most 30 s; the wait proves the order, no sleep decides it.
	 */
	private void awaitWaiters(int count) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
		while (System.nanoTime() < deadline) {
			if (count("select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
					+ "and datname = current_database()") >= count) {
				return;
			}
			Thread.sleep(20);
		}
		throw new AssertionError(count + " commands never waited on a lock");
	}

	/** Both calls waiting on the lead's row, the first one first; their answers in that order. */
	private List<Result> behind(String leadId, Callable<Result> first, Callable<Result> second) throws Exception {
		try (ExecutorService pool = Executors.newCachedThreadPool()) {
			Future<Result> earlier;
			Future<Result> later;
			try (Hold hold = new Hold(pool, "select id from owner_leads where id = ? for no key update", leadId)) {
				earlier = pool.submit(first);
				awaitWaiters(1);
				later = pool.submit(second);
				awaitWaiters(2);
			}
			return List.of(earlier.get(60, TimeUnit.SECONDS), later.get(60, TimeUnit.SECONDS));
		}
	}

	private String submitAssignedTo(TestUser assignee) throws Exception {
		String lead = submit();
		Result assigned = api.post(saleLeader, LEADS + "/" + lead + "/assign",
				Map.of("assigneeUserId", assignee.userId(), "expectedVersion", version(lead)));
		assertEquals(200, assigned.status(), assigned.rawBody());
		return lead;
	}

	/** A lead of sale1 with a call-back at {@link #CALL_BACK}, set by the one note it has. */
	private String submitWithCallBack() throws Exception {
		String lead = submitAssignedTo(sale1);
		Result planned = api.post(sale1, LEADS + "/" + lead + "/activities",
				Map.of("note", "Hẹn gọi lại", "nextActionAt", CALL_BACK));
		assertEquals(201, planned.status(), planned.rawBody());
		return lead;
	}

	private int notes(String leadId) {
		return count("select count(*) from owner_lead_activities where lead_id = ? and type = 'NOTE_ADDED'", leadId);
	}

	/** The leader closes the lead as a duplicate of the original on the version given. */
	private Result closeAsDuplicate(String leadId, String originalId, long expectedVersion) throws Exception {
		return closeAsDuplicate(saleLeader, leadId, originalId, expectedVersion);
	}

	private Result closeAsDuplicate(TestUser caller, String leadId, String originalId, long expectedVersion)
			throws Exception {
		return api.post(caller, LEADS + "/" + leadId + "/status-changes", Map.of("toStatus", "DUPLICATE",
				"expectedVersion", expectedVersion, "reason", "Trùng", "duplicateOfLeadId", originalId));
	}

	private String duplicateOf(String leadId) {
		return jdbc.queryForObject("select duplicate_of_lead_id from owner_leads where id = ?", String.class, leadId);
	}

	/** How many of these leads name, as their original, a lead that is itself DUPLICATE: the links of a chain. */
	private int storedChains(String... leadIds) {
		String placeholders = String.join(", ", Collections.nCopies(leadIds.length, "?"));
		return count("select count(*) from owner_leads d join owner_leads o on o.id = d.duplicate_of_lead_id "
				+ "where o.status = 'DUPLICATE' and d.id in (" + placeholders + ")", (Object[]) leadIds);
	}

	/**
	 * Two changes of Hòa Vang in this order: the test holds the table of the changes, so the first command waits at its
	 * last write with its own change of the ward not committed, and the second starts behind it.
	 */
	private List<Result> territoryChanges(Callable<Result> first, Callable<Result> second) throws Exception {
		try (ExecutorService pool = Executors.newCachedThreadPool()) {
			Future<Result> earlier;
			Future<Result> later;
			try (Hold hold = new Hold(pool, () -> jdbc.execute("lock table sale_territory_changes in share mode"))) {
				earlier = pool.submit(first);
				awaitWaiters(1);
				later = pool.submit(second);
				awaitWaiters(2);
			}
			return List.of(earlier.get(60, TimeUnit.SECONDS), later.get(60, TimeUnit.SECONDS));
		}
	}

	private Result putTerritory(TestUser person) throws Exception {
		return api.put(admin, TERRITORIES + "/" + HOA_VANG, Map.of("userId", person.userId()));
	}

	private Result deleteTerritory() throws Exception {
		return api.delete(admin, TERRITORIES + "/" + HOA_VANG);
	}

	private List<String> territoryHolders() {
		return jdbc.queryForList("select user_id from sale_territories where ward_code = ?", String.class, HOA_VANG);
	}

	/** The changes of Hòa Vang as "old > new", in the order they were written. */
	private List<String> territoryChain() {
		Map<String, String> names = Map.of(sale1.userId(), "sale1", sale2.userId(), "sale2");
		return jdbc.query("select old_user_id, new_user_id from sale_territory_changes where ward_code = ? order by id",
				(row, n) -> names.getOrDefault(Objects.toString(row.getString(1)), "nobody") + " > "
						+ names.getOrDefault(Objects.toString(row.getString(2)), "nobody"), HOA_VANG);
	}

	@FunctionalInterface
	private interface Call {
		Result send(int index) throws Exception;
	}

	/** Starts two calls at one gate and waits for both; no fixed sleeps. */
	private List<Result> race(Call call) throws Exception {
		int parallel = 2;
		CountDownLatch ready = new CountDownLatch(parallel);
		CountDownLatch gate = new CountDownLatch(1);
		List<CompletableFuture<Result>> futures = new ArrayList<>();
		for (int i = 0; i < parallel; i++) {
			int index = i;
			futures.add(CompletableFuture.supplyAsync(() -> {
				ready.countDown();
				try {
					gate.await();
					return call.send(index);
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
			}, executor));
		}
		assertTrue(ready.await(30, TimeUnit.SECONDS), "workers did not start");
		gate.countDown();
		List<Result> results = new ArrayList<>();
		for (CompletableFuture<Result> future : futures) {
			results.add(future.get(60, TimeUnit.SECONDS));
		}
		return results;
	}

	/**
	 * Exactly one 200 and one 409 CONCURRENT_MODIFICATION on expectedVersion (never a 500).
	 *
	 * @return the index of the call that won
	 */
	private static int assertOneOkOneConflict(List<Result> results, String context) {
		assertEquals(1, results.stream().filter(r -> r.status() == 200).count(), context);
		assertEquals(1, results.stream().filter(r -> r.status() == 409).count(), context);
		int winner = results.get(0).status() == 200 ? 0 : 1;
		Result loser = results.get(1 - winner);
		assertEquals("CONCURRENT_MODIFICATION", loser.body().path("code").asString(), loser.rawBody());
		assertEquals(1, loser.body().path("errors").size(), loser.rawBody());
		assertEquals("expectedVersion", loser.body().path("errors").get(0).path("field").asString(), loser.rawBody());
		return winner;
	}

	private static List<Integer> statuses(List<Result> results) {
		return results.stream().map(Result::status).toList();
	}

	private TestUser loggedIn(String role) throws Exception {
		TestUser user = api.createUser(UserStatus.ACTIVE, role);
		userIds.add(user.userId());
		return api.logIn(user);
	}

	/** A NEW lead: Bà Nà has nobody. */
	private String submit() throws Exception {
		int n = PHONE_SEQUENCE.getAndIncrement();
		String phone = "0982" + String.format("%06d", n);
		String leadId = AcquisitionApiTestSupport.leadId(jdbc, api.submitLead(BA_NA, phone, n + " Hùng Vương"));
		leadIds.add(leadId);
		return leadId;
	}

	private String status(String leadId) {
		return jdbc.queryForObject("select status from owner_leads where id = ?", String.class, leadId);
	}

	private String assignee(String leadId) {
		return jdbc.queryForObject("select assigned_user_id from owner_leads where id = ?", String.class, leadId);
	}

	private long version(String leadId) {
		Long version = jdbc.queryForObject("select version from owner_leads where id = ?", Long.class, leadId);
		return version == null ? -1 : version;
	}

	private int count(String sql, Object... args) {
		Integer count = jdbc.queryForObject(sql, Integer.class, args);
		return count == null ? 0 : count;
	}
}
