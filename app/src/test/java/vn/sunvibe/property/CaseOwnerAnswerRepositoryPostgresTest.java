package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerRequest;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.intake.SelectedSpace;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerRequestDomainRepository;

/**
 * What managers say about the two owners of one home, through its repository on a real PostgreSQL (property-create paper-owner
 * spec 4.10): each kind of owner reads back, several cases are one statement, and a record that any answer names is found. The
 * annotations are the persistence tests' set, so they share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class CaseOwnerAnswerRepositoryPostgresTest {

	private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private static final AtomicInteger SEQUENCE = new AtomicInteger();

	@Autowired
	private CaseOwnerAnswerDomainRepository answers;

	@Autowired
	private DuplicateCaseDomainRepository cases;

	@Autowired
	private InventoryIntakeDomainRepository intakes;

	@Autowired
	private OwnerRequestDomainRepository requests;

	@Autowired
	private OwnerProofDomainRepository proofs;

	@Autowired
	private LandlordPartyDomainRepository parties;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	/** A case with a proof of its waiting intake: the two rows an answer has to name. */
	private record Case(String id, String proofId) {
	}

	@Test
	void roundTrip_eachKindOfOwner() {
		Case row = stored();
		OwnerRef first = record();
		OwnerRef second = record();
		OwnerRef account = OwnerRef.user(id());
		List<CaseOwnerAnswer> written = List.of(
				answer(1L, row, first, second, OwnerAnswer.SAME_PERSON, NOW),
				answer(2L, row, first, second, OwnerAnswer.OTHER_PERSON, NOW.plusSeconds(1)),
				answer(3L, row, first, account, OwnerAnswer.SAME_PERSON, NOW.plusSeconds(2)),
				answer(4L, row, account, second, OwnerAnswer.OTHER_PERSON, NOW.plusSeconds(3)));

		run(() -> written.forEach(answers::insert));

		assertEquals(written, tx(() -> answers.findByCaseIds(List.of(row.id()))));
	}

	/** By the time of the answer, then by its id: both cases at once, and nothing at all without a case. */
	@Test
	void findByCaseIds_oneStatementInOrder() {
		Case one = stored();
		Case two = stored();
		Case other = stored();
		OwnerRef first = record();
		OwnerRef second = record();
		CaseOwnerAnswer late = answer(5L, one, first, second, OwnerAnswer.SAME_PERSON, NOW.plusSeconds(9));
		CaseOwnerAnswer sameTimeHigher = answer(7L, one, first, second, OwnerAnswer.OTHER_PERSON, NOW);
		CaseOwnerAnswer sameTimeLower = answer(6L, two, first, second, OwnerAnswer.SAME_PERSON, NOW);
		CaseOwnerAnswer elsewhere = answer(8L, other, first, second, OwnerAnswer.SAME_PERSON, NOW);
		run(() -> List.of(late, sameTimeHigher, sameTimeLower, elsewhere).forEach(answers::insert));

		assertEquals(List.of(sameTimeLower, sameTimeHigher, late),
				counted(1, () -> tx(() -> answers.findByCaseIds(List.of(one.id(), two.id())))));
		assertEquals(List.of(), counted(0, () -> tx(() -> answers.findByCaseIds(List.of()))));
	}

	@Test
	void namesRecord_eachColumn() {
		Case row = stored();
		OwnerRef waiting = record();
		OwnerRef other = record();
		OwnerRef target = record();
		OwnerRef second = record();
		OwnerRef nobody = record();
		OwnerRef account = OwnerRef.user(id());
		run(() -> {
			answers.insert(answer(9L, row, waiting, account, OwnerAnswer.OTHER_PERSON, NOW));
			answers.insert(answer(10L, row, account, other, OwnerAnswer.OTHER_PERSON, NOW));
			answers.insert(answer(11L, row, waiting, second, OwnerAnswer.SAME_PERSON, NOW));
		});
		jdbc.update("update inventory_case_owner_answers set target_party_id = ? where id = 11", target.id());

		assertTrue(tx(() -> answers.namesRecord(waiting.id())));
		assertTrue(tx(() -> answers.namesRecord(other.id())));
		assertTrue(tx(() -> answers.namesRecord(target.id())));
		assertFalse(tx(() -> answers.namesRecord(nobody.id())));
		assertFalse(tx(() -> answers.namesRecord(account.id())), "an account is no record");
	}

	private static CaseOwnerAnswer answer(long id, Case row, OwnerRef waiting, OwnerRef other, OwnerAnswer answer, Instant at) {
		return CaseOwnerAnswer.of(id, row.id(), row.proofId(), waiting, other, answer,
				"Asked both of them", "01MANAGER0000000000000000A", at);
	}

	private Case stored() {
		InventoryIntake intake = InventoryIntake.create(id(), 1, id(), 1, new IntakeSourceRef(id(), "a".repeat(64),
						RentalLayout.PARTS, AssetType.WHOLE_BUILDING, "20242", "1 bach dang", 16.07, 108.22),
				List.of(new SelectedSpace(id(), "P101", "Floor 1")), NOW);
		OwnerRequest request = OwnerRequest.create(id(), intake.getId(), id(), "h".repeat(64), "{}", NOW.plusSeconds(600), id(), NOW);
		OwnerProof proof = OwnerProof.create(id(), intake.getId(), request.getId(), new ProofBinding(intake.getLeadId(), 1,
				intake.getSourceChecklistId(), intake.scopeHash()), id(), "owner-link-2026-11", 0, NOW);
		DuplicateCase row = DuplicateCase.open(id(), intake.getId(), id(), null, "P:" + id(), intake.scopeHash(), null,
				CaseSignal.ADDRESS, NOW);
		run(() -> {
			intakes.insert(intake);
			requests.save(request);
			proofs.save(proof);
			assertTrue(cases.insertIfAbsent(row));
		});
		return new Case(row.getId(), proof.getId());
	}

	private OwnerRef record() {
		LandlordParty party = LandlordParty.create(LandlordPartyId.of(id()), "Landlord One",
				String.format("+8490%07d", SEQUENCE.incrementAndGet()), "01SALE00000000000000000000", NOW);
		assertTrue(tx(() -> parties.insertIfAbsent(party)));
		return OwnerRef.party(party.getId().getValue());
	}

	/** The answer of the body, which has to send this number of statements. */
	private <T> T counted(long statements, Supplier<T> body) {
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		boolean before = statistics.isStatisticsEnabled();
		statistics.setStatisticsEnabled(true);
		statistics.clear();
		try {
			T answer = body.get();
			assertEquals(statements, statistics.getPrepareStatementCount());
			return answer;
		} finally {
			statistics.setStatisticsEnabled(before);
		}
	}

	private void run(Runnable body) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> body.run());
	}

	private <T> T tx(Supplier<T> body) {
		return new TransactionTemplate(transactionManager).execute(status -> body.get());
	}

	/** A fresh 26-character id. */
	private static String id() {
		return String.format("01ANSW%020d", SEQUENCE.incrementAndGet());
	}
}
