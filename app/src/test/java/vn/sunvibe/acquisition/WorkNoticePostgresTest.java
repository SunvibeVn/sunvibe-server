package vn.sunvibe.acquisition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.EmptyTablePlan;
import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.Result;
import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffNoticePort;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkNotice;
import vn.sunvibe.acquisition.core.application.usecase.WorkNoticeUseCase;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.lead.RequestCode;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeKind;
import vn.sunvibe.acquisition.core.domain.model.notice.WorkNoticeState;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadActivityDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.WorkNoticeStateDomainRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.OwnerLeadActivityJpaRepository;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.integration.AuthStaffNoticeAdapter;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistApiTestSupport;
import vn.sunvibe.survey.ChecklistApiTestSupport.Visit;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * The notices of new work from the History to the mail queue on PostgreSQL (acquisition-owner-lead-queue-ui DS-15 to
 * DS-18, DS-20, DS-21, DS-23, DS-25, DS-27). A context, so a database, of its own: the state is one row for the whole
 * system. No run starts by itself and no mail leaves; every test starts its runs. Needs Docker.
 */
@SpringBootTest(
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
			"spring.flyway.enabled=true",
			"spring.jpa.hibernate.ddl-auto=validate",
			"app.security.rate-limit.enabled=false",
			"app.acquisition.work-notice.enabled=true",
			"app.acquisition.work-notice.max-per-day=100000",
			"app.auth.mail.notice-delay=24h" })
@ActiveProfiles("test")
@Import({ PostgresContainerConfig.class, WorkNoticePostgresTest.FailingOnDemand.class })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkNoticePostgresTest {

	private static final String NEW_WORK_INDEX = "idx_owner_lead_activities_new_work";
	/** The send that fails, counted from 1; 0 for none. */
	private static final AtomicInteger FAILING_SEND = new AtomicInteger();

	@TestConfiguration(proxyBeanMethods = false)
	static class FailingOnDemand {

		@Bean
		@Primary
		StaffNoticePort failingNotices(AuthStaffNoticeAdapter real) {
			return new StaffNoticePort() {
				@Override
				public boolean send(StaffWorkNotice notice) {
					if (FAILING_SEND.get() > 0 && FAILING_SEND.decrementAndGet() == 0) {
						throw new IllegalStateException("the queue is away");
					}
					return real.send(notice);
				}

				@Override
				public List<String> managerIds() {
					return real.managerIds();
				}
			};
		}
	}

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
	private DataSource dataSource;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private WorkNoticeUseCase runs;

	@Autowired
	private WorkNoticeStateDomainRepository states;

	@Autowired
	private OwnerLeadActivityDomainRepository activities;

	private final AtomicInteger activityIds = new AtomicInteger();
	private TransactionTemplate transaction;
	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private TestUser leader;
	private TestUser manager;
	private TestUser sale;
	private TestUser otherSale;
	private TestUser admin;

	@BeforeAll
	void setUp() throws Exception {
		transaction = new TransactionTemplate(transactionManager);
		survey = new SurveyApiTestSupport(
				new AcquisitionApiTestSupport(port, userRepository, passwordEncoder, ulidGenerator), jdbc, "0957");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		leader = withAddress(survey.user("Notice Leader", "SALE_LEADER"));
		manager = withAddress(survey.user("Notice Manager", "SALES_MANAGER"));
		sale = withAddress(survey.user("Notice Sale", "SALE"));
		otherSale = withAddress(survey.user("Notice Other Sale", "SALE"));
		admin = withAddress(survey.user("Notice Admin", "ADMIN"));
	}

	/** The work of the tests before is over, and the History is read up to an hour ago. */
	@BeforeEach
	void startAnew() {
		FAILING_SEND.set(0);
		jdbc.update("delete from auth_email_notifications");
		jdbc.update("update owner_lead_activities set occurred_at = occurred_at - interval '30 days'");
		jdbc.update("update owner_lead_work_notice_state set covered_until = ?, notices = 0, unassigned_notices = 0",
				Timestamp.from(Instant.now().minus(Duration.ofHours(1))));
	}

	@AfterAll
	void tearDown() {
		survey.cleanUp();
	}

	// ==================== the state and the entries of a run ====================

	/** DS-20: who comes second gets nothing at once and does not wait. */
	@Test
	void state_secondRunner_getsNone() throws Exception {
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		Thread first = new Thread(() -> transaction.executeWithoutResult(status -> {
			assertTrue(states.lockForRun().isPresent());
			locked.countDown();
			await(release);
		}));
		first.start();
		await(locked);

		Optional<WorkNoticeState> second = transaction.execute(status -> states.lockForRun());
		release.countDown();
		first.join(10_000);

		assertTrue(second.isEmpty());
		assertTrue(transaction.execute(status -> states.lockForRun()).isPresent(), "free again");
	}

	@Test
	void state_saved_readsBack() {
		transaction.executeWithoutResult(status -> {
			WorkNoticeState state = states.lockForRun().orElseThrow();
			state.startDay(LocalDate.of(2026, 12, 24));
			state.wrote(WorkNoticeKind.LEAD_UNASSIGNED);
			state.wrote(WorkNoticeKind.LEAD_ASSIGNED);
			state.stop();
			states.save(state);
		});

		WorkNoticeState read = transaction.execute(status -> states.lockForRun()).orElseThrow();
		assertEquals(Optional.empty(), read.coveredUntil());
		assertEquals(LocalDate.of(2026, 12, 24), read.countedOn());
		assertEquals(2, read.notices());
		assertEquals(1, read.unassignedNotices());
		assertEquals(1, jdbc.queryForObject("select count(*) from owner_lead_work_notice_state", Integer.class));
	}

	/** DS-27: the limit never cuts through one moment, or the rest of it would be lost. */
	@Test
	void newWork_limitEndsInsideOneMoment_bringsTheRest() throws Exception {
		String lead = survey.lead(leader, null, "NEW");
		jdbc.update("delete from owner_lead_activities where lead_id = ?", lead);
		Instant at = Instant.now().minus(Duration.ofMinutes(30)).truncatedTo(ChronoUnit.MICROS);
		long before = entry(lead, "ASSIGNED", null, sale.userId(), at.minusSeconds(1));
		long one = entry(lead, "ASSIGNED", null, sale.userId(), at);
		long two = entry(lead, "ASSIGNED", null, sale.userId(), at);
		long three = entry(lead, "ASSIGNED", null, sale.userId(), at);
		long after = entry(lead, "ASSIGNED", null, sale.userId(), at.plusSeconds(1));

		Instant start = at.minusSeconds(10);
		assertEquals(List.of(before, one, two, three), ids(activities.findNewWork(start, at.plusSeconds(10), 2)));
		assertEquals(List.of(before), ids(activities.findNewWork(start, at.plusSeconds(10), 1)));
		assertEquals(List.of(after), ids(activities.findNewWork(at, at.plusSeconds(1), 500)),
				"the start is left out, the end is in");
	}

	@Test
	void newWork_otherTypes_areNotRead() throws Exception {
		String lead = survey.lead(leader, null, "NEW");
		jdbc.update("delete from owner_lead_activities where lead_id = ?", lead);
		Instant at = Instant.now().minus(Duration.ofMinutes(30)).truncatedTo(ChronoUnit.MICROS);
		List<String> newWork = List.of("SUBMITTED", "AUTO_ASSIGNED", "ASSIGNED", "REASSIGNED", "CHECKLIST_SUBMITTED");
		for (OwnerLeadActivityType type : OwnerLeadActivityType.values()) {
			entry(lead, type.name(), null, null, at);
		}

		assertEquals(newWork.stream().sorted().toList(), activities.findNewWork(at.minusSeconds(1), at, 500).stream()
				.map(activity -> activity.getType().name()).sorted().toList());
	}

	/** The query spells the five types, so PostgreSQL can use the partial index whatever the parameters are. */
	@Test
	void newWork_usesItsIndex() {
		String sql = OwnerLeadActivityJpaRepository.NEW_WORK.replace(":after", "$1").replace(":upTo", "$2")
				.replace(":limit", "$3");

		String plan = EmptyTablePlan.of(dataSource, List.of("owner_lead_activities"), sql,
				List.of("now() - interval '1 hour'", "now()", "500"));

		assertTrue(EmptyTablePlan.searches(plan, NEW_WORK_INDEX, "occurred_at"), plan);
	}

	// ==================== end to end into the queue ====================

	/** DS-15: twenty leads given at once are one mail. */
	@Test
	void bulkAssignment_oneNoticeWithTheCodes() throws Exception {
		List<String> leads = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			leads.add(survey.lead(leader, null, "NEW"));
		}
		Result assigned = survey.api().post(leader, SurveyApiTestSupport.LEADS + "/assignments",
				Map.of("assigneeUserId", sale.userId(), "leads", leads.stream()
						.map(lead -> Map.of("leadId", lead, "expectedVersion", survey.version(lead))).toList()));
		assertEquals(200, assigned.status(), assigned.rawBody());
		tenMinutesAgo(leads);

		runs.run();

		assertEquals(List.of("LEAD_ASSIGNED"), kindsFor(sale));
		List<String> detail = Arrays.asList(detailsFor(sale).getFirst().split(" "));
		assertEquals("3", detail.getFirst());
		assertEquals(leads.stream().map(this::code).sorted().toList(),
				detail.subList(1, detail.size()).stream().sorted().toList());
		assertEquals(List.of(), kindsFor(leader), "the one who gave them is not told");

		runs.run();
		assertEquals(1, kindsFor(sale).size(), "told once");
	}

	/** DS-16. */
	@Test
	void newLead_everyLeaderAndManager_noSaleNoAdmin() throws Exception {
		String lead = survey.lead(leader, null, "NEW");
		tenMinutesAgo(List.of(lead));

		runs.run();

		for (TestUser told : List.of(leader, manager)) {
			assertEquals(List.of("LEAD_UNASSIGNED"), kindsFor(told));
			assertEquals(List.of("1 " + code(lead)), detailsFor(told));
		}
		for (TestUser other : List.of(sale, otherSale, admin)) {
			assertEquals(List.of(), kindsFor(other), other.toString());
		}
	}

	/** DS-17. */
	@Test
	void surveySent_managersButTheSender() throws Exception {
		String lead = surveySentBy(leader);

		runs.run();

		assertEquals(List.of("SURVEY_REVIEW_WAITING"), kindsFor(manager));
		assertEquals(List.of("1 " + code(lead)), detailsFor(manager));
		assertEquals(List.of(), kindsFor(leader), "the sender");
		assertEquals(List.of(), kindsFor(admin));
		assertEquals(List.of("LEAD_ASSIGNED"), kindsFor(sale), "the lead itself was given to the sale");
	}

	/** DS-18. */
	@Test
	void surveySent_closedBeforeTheRun_nobody() throws Exception {
		String lead = surveySentBy(sale);
		Result closed = survey.api().post(leader, SurveyApiTestSupport.LEADS + "/" + lead + "/status-changes",
				Map.of("toStatus", "REJECTED", "expectedVersion", survey.version(lead), "reason", "Not a fit"));
		assertEquals(200, closed.status(), closed.rawBody());

		runs.run();

		assertEquals(0, rows());
	}

	/** DS-20: two servers run at the same moment. */
	@Test
	void twoRunsAtOnce_oneSet() throws Exception {
		tenMinutesAgo(List.of(survey.lead(leader, sale, "ASSIGNED"), survey.lead(leader, otherSale, "ASSIGNED")));
		CountDownLatch start = new CountDownLatch(1);
		List<Throwable> failures = Collections.synchronizedList(new ArrayList<>());
		List<Thread> servers = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			Thread server = new Thread(() -> {
				await(start);
				runs.run();
			});
			server.setUncaughtExceptionHandler((thread, failure) -> failures.add(failure));
			servers.add(server);
			server.start();
		}
		start.countDown();
		for (Thread server : servers) {
			server.join(30_000);
		}

		assertEquals(List.of(), failures);
		assertEquals(1, kindsFor(sale).size());
		assertEquals(1, kindsFor(otherSale).size());
	}

	/** DS-21: the notices and the time read commit together or not at all. */
	@Test
	void runFails_nothingWritten_nextRunCoversIt() throws Exception {
		tenMinutesAgo(List.of(survey.lead(leader, sale, "ASSIGNED"), survey.lead(leader, otherSale, "ASSIGNED")));
		Timestamp covered = coveredUntil();
		FAILING_SEND.set(2);

		assertThrows(IllegalStateException.class, () -> runs.run());

		assertEquals(0, rows(), "the first notice went back too");
		assertEquals(covered, coveredUntil());
		assertEquals(0, jdbc.queryForObject("select notices from owner_lead_work_notice_state", Integer.class));

		runs.run();
		assertEquals(1, kindsFor(sale).size());
		assertEquals(1, kindsFor(otherSale).size());
		assertEquals(2, jdbc.queryForObject("select notices from owner_lead_work_notice_state", Integer.class));
	}

	/** DS-23. */
	@Test
	void mixedRun_personWithoutAddress_othersGetTheirs() throws Exception {
		TestUser noAddress = survey.user("Notice No Address", "SALE");
		tenMinutesAgo(List.of(survey.lead(leader, noAddress, "ASSIGNED"), survey.lead(leader, sale, "ASSIGNED")));

		runs.run();

		assertEquals(List.of(), kindsFor(noAddress));
		assertEquals(List.of("LEAD_ASSIGNED"), kindsFor(sale));
	}

	/** DS-27: a page ends inside a moment of 503 entries. */
	@Test
	void moreThanFiveHundred_ofOneMoment_noneLostNoneTwice() throws Exception {
		String first = survey.lead(leader, sale, "ASSIGNED");
		jdbc.update("delete from owner_lead_activities where lead_id = ?", first);
		Instant moment = Instant.now().minus(Duration.ofMinutes(30)).truncatedTo(ChronoUnit.MICROS);
		List<String> copies = copiesOf(first, 518);
		for (int i = 0; i < copies.size(); i++) {
			Instant at = i < 10 ? moment.minusSeconds(1) : i < 513 ? moment : moment.plusSeconds(1);
			entry(copies.get(i), "ASSIGNED", leader.userId(), sale.userId(), at);
		}
		try {
			runs.run();
			assertEquals(List.of("513"), detailsFor(sale).stream().map(detail -> detail.split(" ")[0]).toList());
			assertEquals(moment, coveredUntil().toInstant());

			runs.run();
			runs.run();

			assertEquals(List.of("5", "513"),
					detailsFor(sale).stream().map(detail -> detail.split(" ")[0]).sorted().toList());
		}
		finally {
			jdbc.update("delete from owner_lead_activities where lead_id like 'WN%'");
			jdbc.update("delete from owner_leads where id like 'WN%'");
		}
	}

	/** DS-25: nothing of the owner or the property reaches the queue. */
	@Test
	void queueRow_holdsCountAndCodesOnly() throws Exception {
		String lead = survey.lead(leader, sale, "ASSIGNED");
		tenMinutesAgo(List.of(lead));

		runs.run();

		assertEquals(List.of("1 " + code(lead)), detailsFor(sale));
		String row = jdbc.queryForObject("select row_to_json(n)::text from auth_email_notifications n where user_id = ?",
				String.class, sale.userId());
		Map<String, Object> ofLead = jdbc.queryForMap("select contact_name, phone_normalized, email, address_detail,"
				+ " ward_name, id from owner_leads where id = ?", lead);
		ofLead.forEach((column, value) -> assertFalse(row.contains(String.valueOf(value)), column));
		assertTrue(row.contains(addressOf(sale)), "it goes to the address of the account");
	}

	// ==================== helpers ====================

	private TestUser withAddress(TestUser user) {
		jdbc.update("update users set email = ?, email_key = ?, email_verified_at = now() where id = ?", addressOf(user),
				addressOf(user), user.userId());
		return user;
	}

	private static String addressOf(TestUser user) {
		return "notice-" + user.username() + "@example.com";
	}

	/** A visited lead of the sale whose checklist was sent for review by this person, ten minutes ago. */
	private String surveySentBy(TestUser sender) throws Exception {
		Visit visit = checklists.visited(leader, sale);
		String checklist = checklists.started(sale, visit.appointmentId());
		jdbc.update("update survey_checklists set status = 'SUBMITTED', submitted_at = now(), submitted_by_user_id = ?"
				+ " where id = ?", sender.userId(), checklist);
		entry(visit.leadId(), "CHECKLIST_SUBMITTED", sender.userId(), null, Instant.now());
		tenMinutesAgo(List.of(visit.leadId()));
		return visit.leadId();
	}

	private void tenMinutesAgo(List<String> leads) {
		for (String lead : leads) {
			jdbc.update("update owner_lead_activities set occurred_at = occurred_at - interval '10 minutes'"
					+ " where lead_id = ?", lead);
		}
	}

	private long entry(String leadId, String type, String actor, String to, Instant at) {
		long id = activityIds.incrementAndGet();
		jdbc.update("insert into owner_lead_activities (id, lead_id, type, actor_user_id, to_assignee_id, occurred_at)"
				+ " values (?, ?, ?, ?, ?, ?)", id, leadId, type, actor, to, Timestamp.from(at));
		return id;
	}

	/** Leads that differ from this one in id and request code only. */
	private List<String> copiesOf(String leadId, int count) {
		String columns = String.join(", ", jdbc.queryForList("select column_name from information_schema.columns"
				+ " where table_schema = 'public' and table_name = 'owner_leads' and column_name not in ('id', 'request_code')",
				String.class));
		SecureRandom random = new SecureRandom();
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			String id = String.format("WN%024d", i);
			jdbc.update("insert into owner_leads (id, request_code, " + columns + ") select ?, ?, " + columns
					+ " from owner_leads where id = ?", id, RequestCode.generate(random).getValue(), leadId);
			ids.add(id);
		}
		return ids;
	}

	private String code(String leadId) {
		return jdbc.queryForObject("select request_code from owner_leads where id = ?", String.class, leadId);
	}

	private Timestamp coveredUntil() {
		return jdbc.queryForObject("select covered_until from owner_lead_work_notice_state", Timestamp.class);
	}

	private List<String> kindsFor(TestUser user) {
		return jdbc.queryForList("select kind from auth_email_notifications where user_id = ? order by id", String.class,
				user.userId());
	}

	private List<String> detailsFor(TestUser user) {
		return jdbc.queryForList("select detail from auth_email_notifications where user_id = ? order by id",
				String.class, user.userId());
	}

	private int rows() {
		return jdbc.queryForObject("select count(*) from auth_email_notifications", Integer.class);
	}

	private static List<Long> ids(List<OwnerLeadActivity> entries) {
		return entries.stream().map(OwnerLeadActivity::getId).toList();
	}

	private static void await(CountDownLatch latch) {
		try {
			assertTrue(latch.await(20, TimeUnit.SECONDS));
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
