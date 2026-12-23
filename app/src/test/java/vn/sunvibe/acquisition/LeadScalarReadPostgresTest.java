package vn.sunvibe.acquisition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.acquisition.AcquisitionApiTestSupport.TestUser;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadAssigneeView;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadIntakeFacts;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadIntakeUseCase;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadPhoneUseCase;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadPhoneView;
import vn.sunvibe.acquisition.core.application.usecase.inventory.LeadVisibilityUseCase;
import vn.sunvibe.acquisition.core.application.usecase.survey.SurveyLeadViewer;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.survey.ChecklistApiTestSupport;
import vn.sunvibe.survey.MediaApiTestBase;
import vn.sunvibe.survey.SurveyApiTestSupport;

/**
 * What acquisition answers about a lead without loading it (property-create paper-owner spec 6.2, 7.5), on real leads:
 * the visibility rule of {@code findVisible}, no transaction needed, no lock waited for, and nothing left behind for a
 * locked read later in the transaction. Needs Docker.
 */
class LeadScalarReadPostgresTest extends MediaApiTestBase {

	/** A ULID no lead has. */
	private static final String UNKNOWN_LEAD = "01KEAD0000000000000000000A";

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
	private LeadVisibilityUseCase visibility;

	@Autowired
	private LeadIntakeUseCase leads;

	@Autowired
	private LeadPhoneUseCase leadPhones;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private SurveyApiTestSupport survey;
	private ChecklistApiTestSupport checklists;
	private TestUser sale;
	private TestUser otherSale;
	private TestUser leader;
	private TestUser manager;

	@BeforeAll
	void setUp() throws Exception {
		AcquisitionApiTestSupport api = new AcquisitionApiTestSupport(port, userRepository, passwordEncoder,
				ulidGenerator);
		survey = new SurveyApiTestSupport(api, jdbc, "0976");
		checklists = new ChecklistApiTestSupport(survey, jdbc, ulidGenerator::generateId);
		sale = survey.user("Scalar Sale", "SALE");
		otherSale = survey.user("Scalar Other Sale", "SALE");
		leader = survey.user("Scalar Leader", "SALE_LEADER");
		manager = survey.user("Scalar Manager", "SALES_MANAGER");
	}

	@AfterAll
	void tearDown() {
		survey.cleanUp();
	}

	/** One rule for both reads: the lead the locked read would refuse is empty here too, whatever the reason. */
	@Test
	void facts_everyViewerAndLead_sameAsFindVisible() throws Exception {
		String assigned = survey.lead(leader, sale, "CONTACTED");
		String unassigned = survey.submitted(survey.phone(assigned));
		List<String> leadIds = new ArrayList<>(List.of(assigned, unassigned, UNKNOWN_LEAD, "not a lead id"));
		leadIds.add(null);
		Map<String, SurveyLeadViewer> viewers = new LinkedHashMap<>();
		viewers.put("assignee", viewer(sale, "ROLE_SALE"));
		viewers.put("other sale", viewer(otherSale, "ROLE_SALE"));
		viewers.put("leader", viewer(leader, "ROLE_SALE_LEADER"));
		viewers.put("manager", viewer(manager, "ROLE_SALES_MANAGER"));

		List<String> seen = new ArrayList<>();
		viewers.forEach((name, viewer) -> leadIds.forEach(leadId -> {
			Optional<LeadAssigneeView> expected = inTransaction(() -> leads.findVisible(leadId, viewer))
					.map(facts -> new LeadAssigneeView(facts.assignedUserIdOrNull()));

			assertEquals(expected, visibility.findVisibleAssignee(leadId, viewer), name + " " + leadId);
			expected.ifPresent(view -> seen.add(name + (view.assignedUserIdOrNull() == null ? " unassigned" : " assigned")));
		}));

		assertEquals(List.of("assignee assigned", "leader assigned", "leader unassigned", "manager assigned",
				"manager unassigned"), seen);
	}

	/** The first look comes before the command's transaction (spec 6.2). */
	@Test
	void facts_withoutATransaction_answers() throws Exception {
		String lead = survey.lead(leader, sale, "CONTACTED");

		assertEquals(Optional.of(new LeadAssigneeView(sale.userId())),
				visibility.findVisibleAssignee(lead, viewer(sale, "ROLE_SALE")));
	}

	/** Had the first look loaded the lead, the locked read would answer from that object and not from the row. */
	@Test
	void facts_thenLock_readsTheLatestAssignee() throws Exception {
		String lead = survey.lead(leader, sale, "CONTACTED");
		SurveyLeadViewer viewer = viewer(manager, "ROLE_SALES_MANAGER");

		LeadIntakeFacts locked = inTransaction(() -> {
			assertEquals(Optional.of(new LeadAssigneeView(sale.userId())), visibility.findVisibleAssignee(lead, viewer));
			reassign(lead, otherSale);
			return leads.findVisibleForUpdate(lead, viewer).orElseThrow();
		});

		assertEquals(otherSale.userId(), locked.assignedUserIdOrNull());
	}

	@Test
	void facts_whileTheLeadIsLocked_doesNotWait() throws Exception {
		String lead = survey.lead(leader, sale, "CONTACTED");
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> inTransaction(() -> {
			assertTrue(leads.findVisibleForUpdate(lead, viewer(sale, "ROLE_SALE")).isPresent());
			locked.countDown();
			await(release);
			return null;
		}));
		assertTrue(locked.await(30, TimeUnit.SECONDS));

		try {
			assertEquals(Optional.of(new LeadAssigneeView(sale.userId())), inTransaction(() -> {
				jdbc.execute("set local lock_timeout = '500ms'");
				return visibility.findVisibleAssignee(lead, viewer(sale, "ROLE_SALE"));
			}));
		} finally {
			release.countDown();
			holder.get(30, TimeUnit.SECONDS);
		}
	}

	@Test
	void phoneOf_realLead_isTheStoredPhone() throws Exception {
		String lead = survey.lead(leader, sale, "CONTACTED");

		assertEquals(Optional.of(new LeadPhoneView("+84" + survey.phone(lead).substring(1))), leadPhones.phoneOf(lead));
	}

	@Test
	void phoneOf_unknownOrMalformedId_isEmpty() {
		assertEquals(Optional.empty(), leadPhones.phoneOf(UNKNOWN_LEAD));
		assertEquals(Optional.empty(), leadPhones.phoneOf("not a lead id"));
		assertEquals(Optional.empty(), leadPhones.phoneOf(null));
	}

	/** The column has no CHECK of its form: an odd value has no answer instead of failing the caller's whole command. */
	@Test
	void phoneOf_storedValueOfAnotherForm_isEmpty() throws Exception {
		String lead = survey.lead(leader, sale, "CONTACTED");
		String stored = jdbc.queryForObject("select phone_normalized from owner_leads where id = ?", String.class, lead);

		for (String odd : List.of(survey.phone(lead), stored + "1", "none")) {
			jdbc.update("update owner_leads set phone_normalized = ? where id = ?", odd, lead);
			assertEquals(Optional.empty(), leadPhones.phoneOf(lead));
		}
		jdbc.update("update owner_leads set phone_normalized = ? where id = ?", stored, lead);
	}

	/** Over HTTP, so in another transaction, committed when it returns. */
	private void reassign(String leadId, TestUser to) {
		try {
			checklists.reassign(leader, leadId, to);
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private SurveyLeadViewer viewer(TestUser user, String authority) {
		return leads.viewerFor(user.userId(), Set.of(authority));
	}

	private <T> T inTransaction(java.util.function.Supplier<T> body) {
		return new TransactionTemplate(transactionManager).execute(status -> body.get());
	}

	private static void await(CountDownLatch latch) {
		try {
			assertTrue(latch.await(30, TimeUnit.SECONDS));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}
}
