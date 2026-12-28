package vn.sunvibe.acquisition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.acquisition.core.application.shared.lock.TerritoryLockPort;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivity;
import vn.sunvibe.acquisition.core.domain.model.activity.OwnerLeadActivityType;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentChannel;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentPurpose;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentRecord;
import vn.sunvibe.acquisition.core.domain.model.consent.ConsentRecordId;
import vn.sunvibe.acquisition.core.domain.model.lead.AskingPrice;
import vn.sunvibe.acquisition.core.domain.model.lead.ConfirmationBasis;
import vn.sunvibe.acquisition.core.domain.model.lead.IntentChange;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLead;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadId;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntent;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadIntentChange;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadSource;
import vn.sunvibe.acquisition.core.domain.model.lead.OwnerLeadStatus;
import vn.sunvibe.acquisition.core.domain.model.lead.PhoneNumber;
import vn.sunvibe.acquisition.core.domain.model.lead.PriceUnit;
import vn.sunvibe.acquisition.core.domain.model.lead.RequestCode;
import vn.sunvibe.acquisition.core.domain.model.log.OwnerLeadAccessLog;
import vn.sunvibe.acquisition.core.domain.model.territory.SaleTerritory;
import vn.sunvibe.acquisition.core.domain.model.territory.SaleTerritoryChange;
import vn.sunvibe.acquisition.core.domain.repository.ConsentRecordDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.DuplicateCandidateDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.LeadIntentChangeSlice;
import vn.sunvibe.acquisition.core.domain.repository.LeadSearchCriteria;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadAccessLogDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadActivityDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.OwnerLeadIntentChangeDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.PageResult;
import vn.sunvibe.acquisition.core.domain.repository.SaleTerritoryChangeDomainRepository;
import vn.sunvibe.acquisition.core.domain.repository.SaleTerritoryDomainRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadAccessLogEntity;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadActivityEntity;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.OwnerLeadIntentChangeEntity;
import vn.sunvibe.acquisition.core.infrastructure.persistence.entity.SaleTerritoryChangeEntity;
import vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual.OwnerLeadAccessLogEntityMapper;
import vn.sunvibe.acquisition.core.infrastructure.persistence.mapper.manual.SaleTerritoryChangeEntityMapper;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.OwnerLeadAccessLogJpaRepository;
import vn.sunvibe.acquisition.core.infrastructure.persistence.repository.SaleTerritoryChangeJpaRepository;

/**
 * The lead queue additions of the acquisition adapters on a real PostgreSQL 17 (acquisition-owner-lead-queue spec 4
 * and 5.1): the access log and the territory change history, the lead search with its paging and order, the
 * duplicate candidate lookups with the viewer's visibility, the ward upsert that never fails on the primary key, and
 * the guarantee that an immutable history row is not changed by Hibernate. The annotations are the persistence tests'
 * set (Flyway on, {@code ddl-auto=validate}, {@link vn.sunvibe.PostgresContainerConfig}), so they share one context;
 * {@link vn.sunvibe.FlywayPostgresMigrationTest} has its own, on an empty database (SV-322). Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class AcquisitionQueuePersistencePostgresTest {

	/** Whole microseconds: PostgreSQL keeps no more, so a stored instant can be compared with the one saved. */
	private static final Instant T0 = Instant.parse("2026-10-16T08:00:00.123456Z");
	private static final Instant T1 = Instant.parse("2026-10-17T09:30:00.654321Z");
	/** A moment at which no lead of these tests is overdue. */
	private static final Instant BEFORE_EVERY_CALL_BACK = T0.minusSeconds(86_400);
	private static final String SALE_A = "01SALEA0000000000000000000";
	private static final String SALE_B = "01SALEB0000000000000000000";
	private static final String LEADER = "01LEADER000000000000000000";
	private static final String WARD_1 = "20194";
	private static final String WARD_2 = "20195";
	private static final String HASH = "a".repeat(64);
	private static final SecureRandom RANDOM = new SecureRandom();

	@Autowired
	private OwnerLeadDomainRepository leads;

	@Autowired
	private ConsentRecordDomainRepository consents;

	@Autowired
	private OwnerLeadActivityDomainRepository activities;

	@Autowired
	private OwnerLeadIntentChangeDomainRepository intentChanges;

	@Autowired
	private OwnerLeadAccessLogDomainRepository accessLogs;

	@Autowired
	private OwnerLeadAccessLogJpaRepository accessLogRows;

	@Autowired
	private DuplicateCandidateDomainRepository candidates;

	@Autowired
	private SaleTerritoryDomainRepository territories;

	@Autowired
	private SaleTerritoryChangeDomainRepository territoryChanges;

	@Autowired
	private SaleTerritoryChangeJpaRepository territoryChangeRows;

	@Autowired
	private TerritoryLockPort territoryLock;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@PersistenceContext
	private EntityManager entityManager;

	@BeforeEach
	@AfterEach
	void cleanAcquisitionTables() {
		jdbc.update("DELETE FROM owner_intake_idempotency_keys");
		jdbc.update("DELETE FROM owner_lead_duplicate_candidates");
		jdbc.update("DELETE FROM owner_lead_intent_changes");
		jdbc.update("DELETE FROM owner_lead_activities");
		jdbc.update("DELETE FROM owner_lead_access_logs");
		jdbc.update("DELETE FROM owner_leads");
		jdbc.update("DELETE FROM consent_records");
		jdbc.update("DELETE FROM sale_territories");
		jdbc.update("DELETE FROM sale_territory_changes");
	}

	// ==================== access log ====================

	@Test
	void save_accessLogs_storesEachWithItsOwnValues() {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0));
		OwnerLead other = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0));
		accessLogs.save(OwnerLeadAccessLog.create(7002L, lead.getId(), LEADER, T1));
		accessLogs.save(OwnerLeadAccessLog.create(7001L, lead.getId(), SALE_A, T0));
		accessLogs.save(OwnerLeadAccessLog.create(7003L, other.getId(), SALE_A, T0));

		List<OwnerLeadAccessLog> found = accessLogRows.findAllById(List.of(7001L, 7002L)).stream()
				.map(new OwnerLeadAccessLogEntityMapper()::toDomain).sorted(Comparator.comparing(OwnerLeadAccessLog::getId))
				.toList();

		assertEquals(List.of(7001L, 7002L), found.stream().map(OwnerLeadAccessLog::getId).toList());
		assertEquals(lead.getId(), found.get(0).getLeadId());
		assertEquals(SALE_A, found.get(0).getUserId());
		assertEquals(T0, found.get(0).getAccessedAt());
		assertEquals(lead.getId(), found.get(1).getLeadId());
		assertEquals(LEADER, found.get(1).getUserId());
		assertEquals(T1, found.get(1).getAccessedAt());
		assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM owner_lead_access_logs", Integer.class));
	}

	// ==================== territory change history ====================

	@Test
	void save_territoryChanges_storesEachWithItsOwnValuesAndNullSides() {
		territoryChanges.save(SaleTerritoryChange.create(8002L, WARD_1, SALE_A, null, LEADER, T1));
		territoryChanges.save(SaleTerritoryChange.create(8001L, WARD_1, null, SALE_A, LEADER, T0));
		territoryChanges.save(SaleTerritoryChange.create(8003L, WARD_2, SALE_B, SALE_A, LEADER, T0));

		List<SaleTerritoryChange> found = territoryChangeRows.findAllById(List.of(8001L, 8002L)).stream()
				.map(new SaleTerritoryChangeEntityMapper()::toDomain).sorted(Comparator.comparing(SaleTerritoryChange::getId))
				.toList();

		assertEquals(List.of(8001L, 8002L), found.stream().map(SaleTerritoryChange::getId).toList());
		assertEquals(List.of(WARD_1, WARD_1), found.stream().map(SaleTerritoryChange::getWardCode).toList());
		assertNull(found.get(0).getOldUserId());
		assertEquals(SALE_A, found.get(0).getNewUserId());
		assertEquals(LEADER, found.get(0).getActorUserId());
		assertEquals(T0, found.get(0).getOccurredAt());
		assertEquals(SALE_A, found.get(1).getOldUserId());
		assertNull(found.get(1).getNewUserId());
		assertEquals(T1, found.get(1).getOccurredAt());
		assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM sale_territory_changes", Integer.class));
	}

	// ==================== search ====================

	@Test
	void search_noFilter_returnsEveryLeadNewestFirstWithTheTotal() {
		Dataset data = searchDataset();

		PageResult<OwnerLead> page = leads.search(criteria(null, Set.of(), null), 0, 10);

		assertEquals(5, page.totalElements());
		assertEquals(0, page.page());
		assertEquals(10, page.size());
		assertEquals(ids(data.newest(), data.tieHigh(), data.tieLow(), data.middle(), data.oldest()), ids(page));
	}

	@Test
	void search_byAssignee_returnsOnlyThatPersonsLeads() {
		Dataset data = searchDataset();

		PageResult<OwnerLead> page = leads.search(criteria(SALE_A, Set.of(), null), 0, 10);

		assertEquals(3, page.totalElements());
		assertEquals(ids(data.tieHigh(), data.tieLow(), data.middle()), ids(page));
	}

	@Test
	void search_byStatusSet_returnsLeadsInAnyOfTheStatuses() {
		Dataset data = searchDataset();

		PageResult<OwnerLead> page = leads.search(
				criteria(null, Set.of(OwnerLeadStatus.CONTACTED, OwnerLeadStatus.NEW), null), 0, 10);

		assertEquals(3, page.totalElements());
		assertEquals(ids(data.tieHigh(), data.tieLow(), data.oldest()), ids(page));
	}

	@Test
	void search_byWard_returnsOnlyLeadsOfThatWard() {
		Dataset data = searchDataset();

		PageResult<OwnerLead> page = leads.search(criteria(null, Set.of(), WARD_2), 0, 10);

		assertEquals(ids(data.newest(), data.middle()), ids(page));
		assertEquals(2, page.totalElements());
	}

	@Test
	void search_assigneeStatusAndWardTogether_combineWithAnd() {
		Dataset data = searchDataset();

		PageResult<OwnerLead> page = leads.search(
				criteria(SALE_A, Set.of(OwnerLeadStatus.CONTACTED), WARD_1), 0, 10);

		assertEquals(ids(data.tieHigh(), data.tieLow()), ids(page));
		assertEquals(2, page.totalElements());
		PageResult<OwnerLead> none = leads.search(criteria(SALE_B, Set.of(OwnerLeadStatus.NEW), WARD_2), 0, 10);
		assertTrue(none.items().isEmpty());
		assertEquals(0, none.totalElements());
	}

	/** acquisition-owner-lead-queue-ui C-21: the code is an exact match and combines with the other filters by AND. */
	@Test
	void search_byRequestCode_returnsOnlyThatLeadAndCombinesWithAnd() {
		Dataset data = searchDataset();
		String code = data.middle().getRequestCode().getValue();

		PageResult<OwnerLead> found = leads.search(criteria(null, Set.of(), null, code), 0, 10);
		PageResult<OwnerLead> ofItsHolder = leads.search(criteria(SALE_A, Set.of(), WARD_2, code), 0, 10);
		PageResult<OwnerLead> ofSomeoneElse = leads.search(criteria(SALE_B, Set.of(), null, code), 0, 10);
		PageResult<OwnerLead> unknown = leads.search(criteria(null, Set.of(), null, "SV-ZZZZ-ZZZZ"), 0, 10);

		assertEquals(ids(data.middle()), ids(found));
		assertEquals(1, found.totalElements());
		assertEquals(ids(data.middle()), ids(ofItsHolder));
		assertEquals(0, ofSomeoneElse.totalElements());
		assertEquals(0, unknown.totalElements());
	}

	/**
	 * acquisition-owner-lead-queue-ui DS-1: the leads whose call-back time is now or earlier come first, the longest
	 * overdue first and two of one time by id, whatever their age; then the others, newest first, among them the one
	 * whose time comes a microsecond later.
	 */
	@Test
	void search_overdueLeads_longestOverdueFirstThenNewest() {
		OwnerLead plainOld = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0));
		OwnerLead dueNow = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(50), T1));
		OwnerLead tieOne = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(40),
				T1.minusSeconds(60)));
		OwnerLead tieTwo = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(10),
				T1.minusSeconds(60)));
		OwnerLead longest = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_2, T0.plusSeconds(20),
				T1.minusSeconds(3600)));
		OwnerLead notYet = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(30),
				T1.plusNanos(1000)));
		OwnerLead plainNew = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(60)));
		boolean oneHigher = tieOne.getId().getValue().compareTo(tieTwo.getId().getValue()) > 0;

		PageResult<OwnerLead> page = leads.search(asOf(T1), 0, 10);

		assertEquals(ids(longest, oneHigher ? tieOne : tieTwo, oneHigher ? tieTwo : tieOne, dueNow, plainNew, notYet,
				plainOld), ids(page));
		assertEquals(7, page.totalElements());
	}

	/** acquisition-owner-lead-queue-ui DS-1: page 1 begins with the third overdue lead, then the newest other one. */
	@Test
	void search_threeOverduePageSizeTwo_noLeadOnTwoPages() {
		OwnerLead oldest = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0));
		OwnerLead first = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(1),
				T1.minusSeconds(30)));
		OwnerLead second = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(3),
				T1.minusSeconds(20)));
		OwnerLead third = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(2),
				T1.minusSeconds(10)));
		OwnerLead newest = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(4)));

		List<PageResult<OwnerLead>> pages = List.of(leads.search(asOf(T1), 0, 2), leads.search(asOf(T1), 1, 2),
				leads.search(asOf(T1), 2, 2));

		assertEquals(ids(first, second), ids(pages.get(0)));
		assertEquals(ids(third, newest), ids(pages.get(1)));
		assertEquals(ids(oldest), ids(pages.get(2)));
		pages.forEach(page -> assertEquals(5, page.totalElements()));
	}

	/** acquisition-owner-lead-queue-ui DS-2: an overdue lead changes the order under a filter, not what it finds. */
	@Test
	void search_overdueWithEachFilter_sameLeadsAndTotalAsBefore() {
		OwnerLead overdue = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0, T1.minusSeconds(60)));
		saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(10)));
		saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_B, WARD_2, T0.plusSeconds(20), T1.minusSeconds(600)));
		saveLead(lead(OwnerLeadStatus.NEW, null, WARD_2, T0.plusSeconds(30)));
		saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0.plusSeconds(40)));

		assertOverdueFirst(criteria(SALE_A, Set.of(), null), overdue, 3);
		assertOverdueFirst(criteria(SALE_A, Set.of(OwnerLeadStatus.CONTACTED), null), overdue, 2);
		assertOverdueFirst(criteria(null, Set.of(), WARD_1), overdue, 3);
		assertOverdueFirst(criteria(null, Set.of(), null, overdue.getRequestCode().getValue()), overdue, 1);
	}

	private void assertOverdueFirst(LeadSearchCriteria filters, OwnerLead overdue, int found) {
		PageResult<OwnerLead> before = leads.search(filters, 0, 10);
		PageResult<OwnerLead> now = leads.search(asOf(filters, T1), 0, 10);

		assertEquals(found, now.totalElements());
		// A full page of one runs the count query, which has the filters and no order
		assertEquals(found, leads.search(asOf(filters, T1), 0, 1).totalElements());
		assertEquals(before.totalElements(), now.totalElements());
		assertEquals(Set.copyOf(ids(before)), Set.copyOf(ids(now)));
		assertEquals(overdue.getId().getValue(), ids(now).get(0));
		assertEquals(overdue.getId().getValue(), ids(before).get(found - 1), "the oldest of them");
	}

	/** acquisition-owner-lead-queue-ui DS-3: a promise that is not due yet leaves the lead at its place. */
	@Test
	void list_futureCallBack_doesNotMoveTheLead() {
		OwnerLead promised = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0, T1));
		OwnerLead newer = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(10)));

		assertEquals(ids(newer, promised), ids(leads.search(asOf(T1.minusSeconds(60)), 0, 10)));
	}

	/** acquisition-owner-lead-queue-ui DS-3: one minute after its time a new read has it on top. */
	@Test
	void list_minuteAfterTheTime_isOnTop() {
		OwnerLead promised = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0, T1));
		OwnerLead newer = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(10)));

		assertEquals(ids(promised, newer), ids(leads.search(asOf(T1.plusSeconds(60)), 0, 10)));
	}

	@Test
	void search_paging_returnsTheFirstMiddleAndLastPagesAndAnEmptyPageBeyond() {
		Dataset data = searchDataset();
		List<String> all = ids(data.newest(), data.tieHigh(), data.tieLow(), data.middle(), data.oldest());

		PageResult<OwnerLead> first = leads.search(criteria(null, Set.of(), null), 0, 2);
		PageResult<OwnerLead> second = leads.search(criteria(null, Set.of(), null), 1, 2);
		PageResult<OwnerLead> last = leads.search(criteria(null, Set.of(), null), 2, 2);
		PageResult<OwnerLead> beyond = leads.search(criteria(null, Set.of(), null), 3, 2);

		assertEquals(all.subList(0, 2), ids(first));
		assertEquals(all.subList(2, 4), ids(second));
		assertEquals(all.subList(4, 5), ids(last));
		assertTrue(beyond.items().isEmpty());
		for (PageResult<OwnerLead> page : List.of(first, second, last, beyond)) {
			assertEquals(5, page.totalElements());
			assertEquals(2, page.size());
		}
		assertEquals(0, first.page());
		assertEquals(2, last.page());
		assertEquals(3, beyond.page());
	}

	// ==================== duplicate candidates and visibility ====================

	@Test
	void leadIdsWithVisibleCandidate_viewerSeesAll_countsLinksInBothDirections() {
		OwnerLead a = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0));
		OwnerLead b = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_B, WARD_1, T0));
		OwnerLead c = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_1, T0));
		OwnerLead lonely = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_1, T0));
		candidates.saveAll(a.getId(), List.of(b.getId()), T0);
		candidates.saveAll(c.getId(), List.of(a.getId()), T0);

		Set<OwnerLeadId> found = candidates.leadIdsWithVisibleCandidate(leadIds(a, b, c, lonely), Optional.empty());

		assertEquals(Set.copyOf(leadIds(a, b, c)), found);
	}

	@Test
	void leadIdsWithVisibleCandidate_restrictedViewer_ignoresCandidatesAssignedToSomeoneElseOrNobody() {
		OwnerLead a = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_1, T0));
		OwnerLead b = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0));
		OwnerLead c = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_B, WARD_1, T0));
		candidates.saveAll(a.getId(), List.of(b.getId(), c.getId()), T0);

		Set<OwnerLeadId> forSaleA = candidates.leadIdsWithVisibleCandidate(leadIds(a, b, c), Optional.of(SALE_A));
		Set<OwnerLeadId> forSaleB = candidates.leadIdsWithVisibleCandidate(leadIds(a, b, c), Optional.of(SALE_B));
		Set<OwnerLeadId> forOutsider = candidates.leadIdsWithVisibleCandidate(leadIds(a, b, c), Optional.of(LEADER));

		// a repeats b (visible to SALE_A) and c (visible to SALE_B); b and c repeat only a, which nobody holds
		assertEquals(Set.copyOf(leadIds(a)), forSaleA);
		assertEquals(Set.copyOf(leadIds(a)), forSaleB);
		assertEquals(Set.of(), forOutsider);
		assertEquals(Set.of(), candidates.leadIdsWithVisibleCandidate(List.of(), Optional.empty()));
	}

	@Test
	void findVisibleCandidates_viewerSeesAll_returnsBothDirectionsOldestFirst() {
		OwnerLead a = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_1, T0.plusSeconds(50)));
		OwnerLead outgoing = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0.plusSeconds(20)));
		OwnerLead incoming = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_B, WARD_1, T0.plusSeconds(10)));
		OwnerLead unrelated = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_B, WARD_1, T0));
		candidates.saveAll(a.getId(), List.of(outgoing.getId()), T0);
		candidates.saveAll(incoming.getId(), List.of(a.getId()), T0);

		List<OwnerLead> found = candidates.findVisibleCandidates(a.getId(), Optional.empty());

		assertEquals(List.of(incoming.getId(), outgoing.getId()), found.stream().map(OwnerLead::getId).toList());
		assertTrue(candidates.findVisibleCandidates(unrelated.getId(), Optional.empty()).isEmpty());
	}

	@Test
	void findVisibleCandidates_restrictedViewer_dropsCandidatesAssignedToSomeoneElse() {
		OwnerLead a = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_1, T0));
		OwnerLead mine = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0.plusSeconds(1)));
		OwnerLead theirs = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_B, WARD_1, T0.plusSeconds(2)));
		OwnerLead nobodys = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_1, T0.plusSeconds(3)));
		candidates.saveAll(a.getId(), List.of(mine.getId(), theirs.getId()), T0);
		candidates.saveAll(nobodys.getId(), List.of(a.getId()), T0);

		List<OwnerLead> forSaleA = candidates.findVisibleCandidates(a.getId(), Optional.of(SALE_A));
		List<OwnerLead> forSaleB = candidates.findVisibleCandidates(a.getId(), Optional.of(SALE_B));

		assertEquals(List.of(mine.getId()), forSaleA.stream().map(OwnerLead::getId).toList());
		assertEquals(List.of(theirs.getId()), forSaleB.stream().map(OwnerLead::getId).toList());
		assertTrue(candidates.findVisibleCandidates(a.getId(), Optional.of(LEADER)).isEmpty());
	}

	// ==================== sale territory ====================

	@Test
	void upsert_twiceOnOneWard_leavesOneRowWithTheSecondPerson() {
		territories.upsert(SaleTerritory.load(WARD_1, SALE_A, LEADER, T0));
		territories.upsert(SaleTerritory.load(WARD_1, SALE_B, SALE_A, T1));

		assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM sale_territories WHERE ward_code = ?",
				Integer.class, WARD_1));
		SaleTerritory stored = territories.findByWard(WARD_1).orElseThrow();
		assertEquals(SALE_B, stored.getUserId());
		assertEquals(SALE_A, stored.getAssignedBy());
		assertEquals(T1, stored.getAssignedAt());
	}

	@Test
	void upsert_twoParallelCallsOnANewWard_bothSucceedAndLeaveOneRow() throws Exception {
		CyclicBarrier start = new CyclicBarrier(2);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> first = pool.submit(() -> {
				await(start);
				territories.upsert(SaleTerritory.load(WARD_2, SALE_A, LEADER, T0));
			});
			Future<?> second = pool.submit(() -> {
				await(start);
				territories.upsert(SaleTerritory.load(WARD_2, SALE_B, LEADER, T1));
			});
			first.get(30, TimeUnit.SECONDS);
			second.get(30, TimeUnit.SECONDS);
		} finally {
			pool.shutdownNow();
		}

		assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM sale_territories WHERE ward_code = ?",
				Integer.class, WARD_2));
		assertTrue(Set.of(SALE_A, SALE_B).contains(territories.findByWard(WARD_2).orElseThrow().getUserId()));
	}

	/** SV-104 ACQ-08: without a transaction the database would release the lock at once. */
	@Test
	void lockWard_outsideATransaction_throws() {
		assertThrows(IllegalStateException.class, () -> territoryLock.lockWard(WARD_1));
	}

	@Test
	void lockWard_insideATransaction_holdsOneLockPerWardUntilTheEnd() {
		Integer held = new TransactionTemplate(transactionManager).execute(status -> {
			territoryLock.lockWard(WARD_1);
			territoryLock.lockWard(WARD_1);
			territoryLock.lockWard(WARD_2);
			return ownAdvisoryLocks();
		});

		assertEquals(2, held);
		Integer afterwards = new TransactionTemplate(transactionManager).execute(status -> ownAdvisoryLocks());
		assertEquals(0, afterwards);
	}

	private Integer ownAdvisoryLocks() {
		return jdbc.queryForObject("select count(*) from pg_locks where locktype = 'advisory' and pid = pg_backend_pid()",
				Integer.class);
	}

	@Test
	void findByWardCodes_returnsOnlyTheKnownWardsAmongTheGivenCodes() {
		territories.upsert(SaleTerritory.load(WARD_1, SALE_A, LEADER, T0));
		territories.upsert(SaleTerritory.load(WARD_2, SALE_B, LEADER, T0));
		territories.upsert(SaleTerritory.load("20196", SALE_B, LEADER, T0));

		List<SaleTerritory> found = territories.findByWardCodes(List.of(WARD_1, WARD_2, "99999"));

		assertEquals(Set.of(WARD_1, WARD_2), Set.copyOf(found.stream().map(SaleTerritory::getWardCode).toList()));
		assertTrue(territories.findByWardCodes(List.of()).isEmpty());
	}

	@Test
	void deleteByWard_existingWardIsRemovedAndAMissingWardIsANoOp() {
		territories.upsert(SaleTerritory.load(WARD_1, SALE_A, LEADER, T0));

		territories.deleteByWard("99999");
		assertTrue(territories.findByWard(WARD_1).isPresent());
		territories.deleteByWard(WARD_1);

		assertTrue(territories.findByWard(WARD_1).isEmpty());
		territories.deleteByWard(WARD_1);
	}

	// ==================== latest activity time ====================

	@Test
	void findLatestOccurredAt_returnsMaxPerLead_andSkipsUnknownIds() {
		OwnerLead a = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0));
		OwnerLead b = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_1, T0));
		Instant t2 = T0.plusSeconds(60);
		Instant t3 = T1;
		activities.save(note(6101L, a.getId(), T0));
		activities.save(note(6102L, a.getId(), t3));
		activities.save(note(6103L, b.getId(), t2));

		Map<OwnerLeadId, Instant> latest = activities.findLatestOccurredAt(
				List.of(a.getId(), b.getId(), OwnerLeadId.of("01UNKNOWN00000000000000000")));

		assertEquals(Map.of(a.getId(), t3, b.getId(), t2), latest);
		assertEquals(Map.of(), activities.findLatestOccurredAt(List.of()));
	}

	// ==================== immutable history rows ====================

	@Test
	void flush_modifiedAccessLogEntity_leavesTheRowUnchanged() throws Exception {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0));
		accessLogs.save(OwnerLeadAccessLog.create(7001L, lead.getId(), SALE_A, T0));

		modifyInsideTransaction(OwnerLeadAccessLogEntity.class, 7001L, "userId", LEADER);

		assertEquals(SALE_A, jdbc.queryForObject("SELECT user_id FROM owner_lead_access_logs WHERE id = 7001",
				String.class));
	}

	@Test
	void flush_modifiedTerritoryChangeEntity_leavesTheRowUnchanged() throws Exception {
		territoryChanges.save(SaleTerritoryChange.create(8001L, WARD_1, null, SALE_A, LEADER, T0));

		modifyInsideTransaction(SaleTerritoryChangeEntity.class, 8001L, "newUserId", SALE_B);

		assertEquals(SALE_A, jdbc.queryForObject("SELECT new_user_id FROM sale_territory_changes WHERE id = 8001",
				String.class));
	}

	@Test
	void flush_modifiedActivityEntity_leavesTheRowUnchanged() throws Exception {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_1, T0));
		activities.save(OwnerLeadActivity.submitted(6001L, lead.getId()));

		modifyInsideTransaction(OwnerLeadActivityEntity.class, 6001L, "note", "changed");

		assertNull(jdbc.queryForObject("SELECT note FROM owner_lead_activities WHERE id = 6001", String.class));
	}

	// ==================== requirement change and survey references ====================

	/**
	 * survey-schedule spec 5.3: the lead keeps its new intent, price and cycle; an activity keeps its appointment
	 * reference; the requirement change row keeps both requirements, reason and basis; the hold date is the time of
	 * the latest move to ON_HOLD.
	 */
	@Test
	void intentChange_andActivityReference_roundTrip() {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0));
		AskingPrice night = AskingPrice.of(900_000L, "VND", PriceUnit.NIGHT, OwnerLeadIntent.SHORT_TERM_RENT);
		ConfirmationBasis basis = new ConfirmationBasis(LocalDate.parse("2026-10-17"), "Owner said so");
		IntentChange change = lead.changeIntent(OwnerLeadIntent.SHORT_TERM_RENT, Optional.of(night), basis);
		leads.save(lead);
		intentChanges.save(OwnerLeadIntentChange.create(9101L, lead.getId(), change, "Holiday guests pay more",
				basis, SALE_A, T1));
		activities.save(OwnerLeadActivity.from(9102L, lead.getId(), SALE_A,
				change.change().withReference("01APPOINTMENT0000000000000", 2), T1));

		OwnerLead stored = leads.findById(lead.getId()).orElseThrow();
		assertEquals(OwnerLeadIntent.SHORT_TERM_RENT, stored.getIntent());
		assertEquals(Optional.of(night), stored.getAskingPrice());
		assertEquals(2, stored.getIntentCycle());
		assertEquals("{}", stored.getSubmissionSnapshot());

		OwnerLeadActivity activity = activities.findNewestFirst(lead.getId(), null, 10).items().getLast();
		assertEquals(OwnerLeadActivityType.INTENT_CHANGED, activity.getType());
		assertEquals("01APPOINTMENT0000000000000", activity.getReferenceId());
		assertEquals(2, activity.getReferenceNo());

		List<OwnerLeadIntentChange> history = intentChanges.findNewest(lead.getId(), 20).items();
		assertEquals(1, history.size());
		OwnerLeadIntentChange row = history.get(0);
		assertEquals(9101L, row.getId());
		assertEquals(OwnerLeadIntent.LONG_TERM_RENT, row.getFromIntent());
		assertEquals(Optional.empty(), row.getFromPrice());
		assertEquals(OwnerLeadIntent.SHORT_TERM_RENT, row.getToIntent());
		assertEquals(Optional.of(night), row.getToPrice());
		assertEquals("Holiday guests pay more", row.getReason());
		assertEquals(basis, row.getBasis());
		assertEquals(SALE_A, row.getActorUserId());
		assertEquals(2, row.getNewIntentCycle());
		assertEquals(T1, row.getOccurredAt());
	}

	/** survey-checklist spec A-13: a checklist History entry keeps its type, checklist reference and group. */
	@Test
	void checklistActivity_roundTrip() {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.SURVEY_SCHEDULED, SALE_A, WARD_1, T0));
		activities.save(OwnerLeadActivity.checklistEvent(9201L, lead.getId(), OwnerLeadActivityType.CHECKLIST_SAVED,
				SALE_A, "01CHECKLIST000000000000000", 3, "DIMENSIONS", T1));
		activities.save(statusMove(9202L, lead.getId(), OwnerLeadStatus.CONTACTED, OwnerLeadStatus.SURVEY_SCHEDULED,
				T0));

		List<OwnerLeadActivity> history = activities.findNewestFirst(lead.getId(), null, 10).items().reversed();
		assertEquals(2, history.size());
		assertNull(history.get(0).getReferenceDetail());
		OwnerLeadActivity saved = history.get(1);
		assertEquals(OwnerLeadActivityType.CHECKLIST_SAVED, saved.getType());
		assertEquals(SALE_A, saved.getActorUserId());
		assertEquals("01CHECKLIST000000000000000", saved.getReferenceId());
		assertEquals(3, saved.getReferenceNo());
		assertEquals("DIMENSIONS", saved.getReferenceDetail());
		assertEquals(T1, saved.getOccurredAt());
	}

	@Test
	void intentChange_withPricesOnBothSides_roundTrips() {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_1, T0));
		AskingPrice night = AskingPrice.of(900_000L, "VND", PriceUnit.NIGHT, OwnerLeadIntent.SHORT_TERM_RENT);
		AskingPrice month = AskingPrice.of(12_000_000L, "VND", PriceUnit.MONTH, OwnerLeadIntent.LONG_TERM_RENT);
		ConfirmationBasis basis = new ConfirmationBasis(LocalDate.parse("2026-10-17"), "Owner said so");
		lead.changeIntent(OwnerLeadIntent.SHORT_TERM_RENT, Optional.of(night), basis);
		IntentChange back = lead.changeIntent(OwnerLeadIntent.LONG_TERM_RENT, Optional.of(month), basis);
		leads.save(lead);
		intentChanges.save(OwnerLeadIntentChange.create(9201L, lead.getId(), back, "Back to monthly", basis, SALE_A,
				T1));

		OwnerLeadIntentChange row = intentChanges.findNewest(lead.getId(), 20).items().get(0);
		assertEquals(Optional.of(night), row.getFromPrice());
		assertEquals(Optional.of(month), row.getToPrice());
		assertEquals(3, row.getNewIntentCycle());
		assertEquals(3, leads.findById(lead.getId()).orElseThrow().getIntentCycle());
		assertEquals(OwnerLeadStatus.CONTACTED, leads.findById(lead.getId()).orElseThrow().getStatus());
	}

	/**
	 * intent-changes-limit spec IC-D6: the cycle orders the changes, then the id, whatever the clock said; the number counts
	 * the changes of this lead alone.
	 */
	@Test
	void intentChanges_newest_followTheCycleNotTheTime() {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0));
		OwnerLead other = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0));
		OwnerLead without = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0));
		changesAgainstTheClock(lead);
		change(9510L, other, 9, T1);

		LeadIntentChangeSlice newest = intentChanges.findNewest(lead.getId(), 3);

		assertEquals(List.of(9501L, 9504L, 9503L), newest.items().stream().map(OwnerLeadIntentChange::getId).toList());
		assertEquals(4, newest.totalElements());
		assertEquals(new LeadIntentChangeSlice(List.of(), 0), intentChanges.findNewest(without.getId(), 3));
	}

	@Test
	void intentChanges_before_followTheCycleNotTheTime() {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0));
		OwnerLead other = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0));
		changesAgainstTheClock(lead);
		change(9510L, other, 2, T1);

		assertEquals(List.of(9504L, 9503L, 9502L), idsBefore(lead, 4, 5));
		assertEquals(List.of(9504L, 9503L), idsBefore(lead, 4, 2));
		assertEquals(List.of(9502L), idsBefore(lead, 3, 5));
		assertEquals(List.of(), idsBefore(lead, 2, 5));
	}

	private List<Long> idsBefore(OwnerLead lead, int beforeCycle, int limit) {
		return intentChanges.findBefore(lead.getId(), beforeCycle, limit).stream().map(OwnerLeadIntentChange::getId)
				.toList();
	}

	/** Cycle 4 has the earliest time and the lowest id; two rows share cycle 3. */
	private void changesAgainstTheClock(OwnerLead lead) {
		change(9501L, lead, 4, T0);
		change(9502L, lead, 2, T1.plusSeconds(60));
		change(9503L, lead, 3, T1);
		change(9504L, lead, 3, T1);
	}

	private void change(long id, OwnerLead lead, int cycle, Instant occurredAt) {
		intentChanges.save(OwnerLeadIntentChange.load(id, lead.getId(), OwnerLeadIntent.LONG_TERM_RENT, Optional.empty(),
				OwnerLeadIntent.SHORT_TERM_RENT, Optional.empty(), "reason",
				new ConfirmationBasis(LocalDate.parse("2026-10-17"), "Owner said so"), SALE_A, cycle, occurredAt));
	}

	@Test
	void findLatestOccurredAtOfStatus_returnsTheLastMoveToThatStatus() {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.ON_HOLD, SALE_A, WARD_1, T0));
		activities.save(statusMove(9301L, lead.getId(), OwnerLeadStatus.CONTACTED, OwnerLeadStatus.ON_HOLD, T0));
		activities.save(statusMove(9302L, lead.getId(), OwnerLeadStatus.ON_HOLD, OwnerLeadStatus.CONTACTED,
				T0.plusSeconds(60)));
		activities.save(statusMove(9303L, lead.getId(), OwnerLeadStatus.CONTACTED, OwnerLeadStatus.ON_HOLD, T1));
		activities.save(note(9304L, lead.getId(), T1.plusSeconds(60)));

		assertEquals(Optional.of(T1),
				activities.findLatestOccurredAtOfStatus(lead.getId(), OwnerLeadStatus.ON_HOLD));
		assertEquals(Optional.empty(),
				activities.findLatestOccurredAtOfStatus(lead.getId(), OwnerLeadStatus.SURVEY_SCHEDULED));
	}

	@Test
	void flush_modifiedIntentChangeEntity_leavesTheRowUnchanged() throws Exception {
		OwnerLead lead = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0));
		ConfirmationBasis basis = new ConfirmationBasis(LocalDate.parse("2026-10-17"), "Owner said so");
		IntentChange change = lead.changeIntent(OwnerLeadIntent.SHORT_TERM_RENT, Optional.empty(), basis);
		leads.save(lead);
		intentChanges.save(OwnerLeadIntentChange.create(9401L, lead.getId(), change, "reason", basis, SALE_A, T1));

		modifyInsideTransaction(OwnerLeadIntentChangeEntity.class, 9401L, "reason", "changed");

		assertEquals("reason", jdbc.queryForObject(
				"SELECT reason FROM owner_lead_intent_changes WHERE id = 9401", String.class));
	}

	private static OwnerLeadActivity statusMove(long id, OwnerLeadId leadId, OwnerLeadStatus from,
			OwnerLeadStatus to, Instant occurredAt) {
		return OwnerLeadActivity.load(id, leadId, OwnerLeadActivityType.STATUS_CHANGED, SALE_A, from, to, null, null,
				null, null, null, occurredAt, null, null, null);
	}

	// ==================== helpers ====================

	/**
	 * Five leads: the oldest is new and unassigned in ward 1; the middle one and the newest are in ward 2; the two
	 * tied ones are created at the same instant in ward 1 and ordered by id.
	 */
	private Dataset searchDataset() {
		OwnerLead oldest = saveLead(lead(OwnerLeadStatus.NEW, null, WARD_1, T0));
		OwnerLead middle = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_A, WARD_2, T0.plusSeconds(10)));
		OwnerLead tieOne = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(20)));
		OwnerLead tieTwo = saveLead(lead(OwnerLeadStatus.CONTACTED, SALE_A, WARD_1, T0.plusSeconds(20)));
		OwnerLead newest = saveLead(lead(OwnerLeadStatus.ASSIGNED, SALE_B, WARD_2, T0.plusSeconds(30)));
		boolean oneHigher = tieOne.getId().getValue().compareTo(tieTwo.getId().getValue()) > 0;
		return new Dataset(oldest, middle, oneHigher ? tieOne : tieTwo, oneHigher ? tieTwo : tieOne, newest);
	}

	/** The five leads of {@link #searchDataset()}; tieHigh has the greater id of the two created at one instant. */
	private record Dataset(OwnerLead oldest, OwnerLead middle, OwnerLead tieHigh, OwnerLead tieLow, OwnerLead newest) {
	}

	private static LeadSearchCriteria criteria(String assignedUserId, Set<OwnerLeadStatus> statuses, String wardCode) {
		return criteria(assignedUserId, statuses, wardCode, null);
	}

	private static LeadSearchCriteria criteria(String assignedUserId, Set<OwnerLeadStatus> statuses, String wardCode,
			String requestCode) {
		return new LeadSearchCriteria(Optional.ofNullable(assignedUserId), statuses, Optional.ofNullable(wardCode),
				Optional.ofNullable(requestCode), BEFORE_EVERY_CALL_BACK);
	}

	/** Every lead, compared with this moment. */
	private static LeadSearchCriteria asOf(Instant overdueAsOf) {
		return asOf(criteria(null, Set.of(), null), overdueAsOf);
	}

	private static LeadSearchCriteria asOf(LeadSearchCriteria filters, Instant overdueAsOf) {
		return new LeadSearchCriteria(filters.assignedUserId(), filters.statuses(), filters.wardCode(),
				filters.requestCode(), overdueAsOf);
	}

	private static List<String> ids(OwnerLead... leads) {
		return Arrays.stream(leads).map(lead -> lead.getId().getValue()).toList();
	}

	private static List<String> ids(PageResult<OwnerLead> page) {
		return page.items().stream().map(lead -> lead.getId().getValue()).toList();
	}

	private static List<OwnerLeadId> leadIds(OwnerLead... leads) {
		return Arrays.stream(leads).map(OwnerLead::getId).toList();
	}

	private static void await(CyclicBarrier barrier) {
		try {
			barrier.await(30, TimeUnit.SECONDS);
		} catch (Exception e) {
			throw new IllegalStateException("The parallel calls did not start together.", e);
		}
	}

	/** Loads the entity, writes one field by reflection (test only) and flushes, as a buggy update would. */
	private void modifyInsideTransaction(Class<?> entityClass, Long id, String fieldName, String value)
			throws Exception {
		Field field = entityClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			Object entity = entityManager.find(entityClass, id);
			try {
				field.set(entity, value);
			} catch (IllegalAccessException e) {
				throw new IllegalStateException(e);
			}
			entityManager.flush();
		});
	}

	private ConsentRecordId saveConsent() {
		ConsentRecord consent = ConsentRecord.create(ConsentRecord.CURRENT_NOTICE_VERSION,
				ConsentPurpose.OWNER_INTAKE_CONTACT, ConsentChannel.WEB, HASH, null, T0);
		consents.save(consent);
		return consent.getId();
	}

	private static OwnerLeadActivity note(long id, OwnerLeadId leadId, Instant occurredAt) {
		return OwnerLeadActivity.load(id, leadId, OwnerLeadActivityType.NOTE_ADDED, SALE_A, null, null, null, null, "note",
				null, null, occurredAt, null, null, null);
	}

	private OwnerLead saveLead(OwnerLead lead) {
		leads.save(lead);
		return lead;
	}

	private OwnerLead lead(OwnerLeadStatus status, String assignedUserId, String wardCode, Instant createdAt) {
		return lead(status, assignedUserId, wardCode, createdAt, null);
	}

	/** A long-term-rent lead with only the mandatory fields; the null version makes it a new row. */
	private OwnerLead lead(OwnerLeadStatus status, String assignedUserId, String wardCode, Instant createdAt,
			Instant nextActionAt) {
		return OwnerLead.load(OwnerLeadId.generate(), RequestCode.generate(RANDOM), status,
				OwnerLeadIntent.LONG_TERM_RENT, OwnerLeadSource.WEB, "Tran Thi B", PhoneNumber.parse("0901234567"),
				null, "48", "Đà Nẵng", wardCode, "Hải Châu", "12 a", "12 a", Optional.empty(), null,
				Optional.empty(), null, null, null, saveConsent(), "{}", assignedUserId, nextActionAt, null, null,
				createdAt, createdAt, null, 1);
	}
}
