package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.property.core.domain.exception.IntakeConflictException;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.model.intake.AvailabilityChoice;
import vn.sunvibe.property.core.domain.model.intake.AvailabilityItem;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.IntakeSuspension;
import vn.sunvibe.property.core.domain.model.intake.IntakeTarget;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerRequest;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.intake.SelectedSpace;
import vn.sunvibe.property.core.domain.model.intake.SpaceUnitMapping;
import vn.sunvibe.property.core.domain.model.intake.TargetMode;
import vn.sunvibe.property.core.domain.model.intake.UnitMapping;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeSuspensionDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeUnitMappingDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerRequestDomainRepository;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;

/**
 * The intake rows through their repositories on a real PostgreSQL (property-create intake spec 5.2, 5.3): every field reads
 * back, an open row cannot be doubled, a read after a lock sees the latest commit, and the guarded counters count in SQL.
 * The annotations are the persistence tests' set (Flyway on, {@code ddl-auto=validate},
 * {@link vn.sunvibe.PostgresContainerConfig}), so they share one context; {@link vn.sunvibe.FlywayPostgresMigrationTest}
 * has its own, on an empty database (SV-322). Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class InventoryIntakeRepositoryPostgresTest {

	private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private static final String SPACE = "01SPACEA00000000000000000A";
	private static final AtomicInteger SEQUENCE = new AtomicInteger();

	@Autowired
	private InventoryIntakeDomainRepository intakes;

	@Autowired
	private OwnerRequestDomainRepository requests;

	@Autowired
	private OwnerProofDomainRepository proofs;

	@Autowired
	private DuplicateCaseDomainRepository cases;

	@Autowired
	private IntakeSuspensionDomainRepository suspensions;

	@Autowired
	private IntakeUnitMappingDomainRepository mappings;

	@Autowired
	private IntakeTrailDomainRepository trail;

	@Autowired
	private InventoryReadRepository inventory;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Test
	void repository_roundTrip_eachEntity() {
		String lead = id();
		InventoryIntake intake = inserted(lead, 1);

		InventoryIntake read = tx(() -> intakes.findById(intake.getId())).orElseThrow();
		assertEquals(IntakeStatus.DRAFT, read.getStatus());
		assertEquals(lead, read.getLeadId());
		assertEquals(1, read.getIntakeNo());
		assertEquals("a".repeat(64), read.getSource().sha256());
		assertEquals(RentalLayout.PARTS, read.getRentalScope());
		assertEquals(AssetType.WHOLE_BUILDING, read.getAssetType());
		assertEquals("20242", read.getSource().wardCode());
		assertEquals("1 bach dang", read.getSource().addressNorm());
		assertEquals(16.07, read.getSource().latitude());
		assertEquals(List.of(new SelectedSpace(SPACE, "P101", "Floor 1")), read.getSelection());
		assertEquals(NOW, read.getCreatedAt());

		OwnerRequest request = OwnerRequest.create(id(), intake.getId(), id(), "h".repeat(64), "{\"leadCode\":\"SVQ-1\"}",
				NOW.plusSeconds(600), id(), NOW);
		run(() -> requests.save(request));
		OwnerRequest readRequest = tx(() -> requests.findById(request.getId())).orElseThrow();
		assertEquals(request.getTargetUserId(), readRequest.getTargetUserId());
		assertEquals("h".repeat(64), readRequest.getCodeHash());
		assertEquals(NOW.plusSeconds(600), readRequest.getExpiresAt());
		assertTrue(readRequest.getDisplaySnapshot().contains("SVQ-1"));

		OwnerProof proof = OwnerProof.create(id(), intake.getId(), request.getId(), new ProofBinding(lead, 1,
				intake.getSourceChecklistId(), intake.scopeHash()), id(), "owner-link-2026-11", 3, NOW);
		proof.startCheck("p".repeat(64), NOW.plusSeconds(600), id(), "Called first", NOW);
		run(() -> proofs.save(proof));
		OwnerProof readProof = tx(() -> proofs.findById(proof.getId())).orElseThrow();
		assertEquals(proof.getBinding(), readProof.getBinding());
		assertEquals(3, readProof.getSignInLosses());
		assertEquals(OwnerCheckState.REQUIRED, readProof.getOwnerCheck());
		assertEquals("p".repeat(64), readProof.getPhraseHash());
		assertEquals("Called first", readProof.getOwnerCheckBasis());
		assertEquals(Optional.of(proof.getId()), tx(() -> proofs.findInForce(intake.getId())).map(OwnerProof::getId));

		DuplicateCase row = DuplicateCase.open(id(), intake.getId(), id(), null, "P:" + id(), intake.scopeHash(), null,
				CaseSignal.ADDRESS, NOW);
		assertTrue(tx(() -> cases.insertIfAbsent(row)));
		DuplicateCase readCase = tx(() -> cases.findById(row.getId())).orElseThrow();
		assertEquals(CaseStatus.OPEN, readCase.getStatus());
		assertEquals(CaseSignal.ADDRESS, readCase.getSignal());
		readCase.decide(CaseOutcome.SAME_ASSET, null, "The same house", id(), NOW);
		run(() -> cases.update(readCase));
		DuplicateCase decided = tx(() -> cases.findById(row.getId())).orElseThrow();
		assertEquals(CaseOutcome.SAME_ASSET, decided.getOutcome());
		assertEquals("The same house", decided.getBasis());
		assertEquals(1L, decided.getVersion());

		IntakeSuspension suspension = IntakeSuspension.create(id(), lead, null, null, "Data request", id(), NOW);
		run(() -> suspensions.save(suspension));
		suspension.release("Answered", id(), NOW);
		run(() -> suspensions.save(suspension));
		IntakeSuspension readSuspension = tx(() -> suspensions.findByLeadId(lead)).getFirst();
		assertFalse(readSuspension.isActive());
		assertEquals("Answered", readSuspension.getReleaseReason());

		UnitMapping mapping = new UnitMapping(intake.getId(), SPACE, "P101", id(), true);
		run(() -> mappings.saveAll(List.of(mapping)));
		assertEquals(List.of(mapping), tx(() -> mappings.findByIntakeId(intake.getId())));

		String actor = id();
		run(() -> {
			trail.recordEvent(intake.getId(), actor, "SELECTION", NOW);
			trail.recordAccess(actor, lead, intake.getId(), null, "BLOCK_READ", NOW);
		});
		assertEquals(Set.of(actor, proof.getUserId()), tx(() -> trail.actorsOfLead(lead)));
		assertEquals(1, jdbc.queryForObject("select count(*) from inventory_access_logs where lead_id = ?", Integer.class,
				lead));
	}

	/** Every stored field of an intake survives, the JSON columns included. */
	@Test
	void repository_intakeWorkSurvives() {
		InventoryIntake intake = inserted(id(), 1);
		intake.awaitOwner(NOW);
		intake.confirmOwner(NOW);
		intake.target(new IntakeTarget(TargetMode.LINK, id(), null, List.of(new SpaceUnitMapping(SPACE, id()))), NOW);
		intake.availability(List.of(new AvailabilityItem(SPACE, AvailabilityChoice.UNDER_REPAIR, LocalDate.of(2026, 11, 6),
				"Painting", LocalDate.of(2026, 12, 1), id())), NOW);
		run(() -> intakes.update(intake));

		InventoryIntake read = tx(() -> intakes.findById(intake.getId())).orElseThrow();

		assertEquals(IntakeStatus.OWNER_CONFIRMED, read.getStatus());
		assertEquals(intake.getVersion(), read.getVersion());
		assertEquals(intake.getTarget(), read.getTarget());
		assertEquals(intake.getAvailability(), read.getAvailability());
		assertEquals(LocalDate.of(2026, 12, 1), read.getAvailability().getFirst().expectedDateOrNull());
	}

	/** I-1 answers as a conflict: the caller turns it into 409, never 500. */
	@Test
	void repository_secondOpenRow_conflict() {
		String lead = id();
		inserted(lead, 1);

		assertThrows(IntakeConflictException.class, () -> inserted(lead, 2));
	}

	@Test
	void repository_nextIntakeNo_countsOnFromTheHighest() {
		String lead = id();
		assertEquals(1, tx(() -> intakes.nextIntakeNo(lead)));
		InventoryIntake first = inserted(lead, 1);
		first.abandon(NOW);
		run(() -> intakes.update(first));

		assertEquals(2, tx(() -> intakes.nextIntakeNo(lead)));
	}

	/** spec 5.3: a persistence context keeps entities; a read after a lock must see what changed meanwhile. */
	@Test
	void repository_lockInATransaction_readsTheLatestRow() {
		InventoryIntake intake = inserted(id(), 1);

		InventoryIntake locked = tx(() -> {
			intakes.findById(intake.getId()).orElseThrow();
			jdbc.update("update inventory_intakes set version = 7 where id = ?", intake.getId());
			return intakes.lockById(intake.getId()).orElseThrow();
		});

		assertEquals(7L, locked.getVersion());
	}

	@Test
	void repository_wrongCodeCounter_countsAndVoidsAtTheLimit() {
		InventoryIntake intake = inserted(id(), 1);
		OwnerRequest request = OwnerRequest.create(id(), intake.getId(), null, "h".repeat(64), "{}", NOW.plusSeconds(600),
				id(), NOW);
		run(() -> requests.save(request));

		for (int expected = 1; expected <= 4; expected++) {
			assertEquals(expected, tx(() -> requests.countWrongCode(request.getId(), OwnerRequest.MAX_WRONG_CODES, NOW)));
		}
		assertNull(tx(() -> requests.findById(request.getId())).orElseThrow().getVoidedAt());

		assertEquals(5, tx(() -> requests.countWrongCode(request.getId(), OwnerRequest.MAX_WRONG_CODES, NOW)));

		OwnerRequest voided = tx(() -> requests.findById(request.getId())).orElseThrow();
		assertEquals(NOW, voided.getVoidedAt());
		assertNull(voided.getDisplaySnapshot());
		assertEquals(0, tx(() -> requests.countWrongCode(request.getId(), OwnerRequest.MAX_WRONG_CODES, NOW)), "a closed row");
	}

	@Test
	void repository_pairKey_secondInsertDoesNothing() {
		InventoryIntake intake = inserted(id(), 1);
		String key = "P:" + id();
		DuplicateCase first = DuplicateCase.open(id(), intake.getId(), id(), null, key, intake.scopeHash(), null,
				CaseSignal.ADDRESS, NOW);
		DuplicateCase second = DuplicateCase.open(id(), intake.getId(), id(), null, key, intake.scopeHash(), null,
				CaseSignal.ADDRESS, NOW);

		assertTrue(tx(() -> cases.insertIfAbsent(first)));
		assertFalse(tx(() -> cases.insertIfAbsent(second)));

		assertEquals(first.getId(), tx(() -> cases.findLiveByPairKey(key)).orElseThrow().getId());
	}

	// ==================== the homes of an owner (property-create paper-owner spec 4.3) ====================

	private static final String WARD = "20242";

	private static LocalDate today() {
		return LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
	}

	/** A landlord record with the given id. */
	private OwnerRef record(String recordId) {
		Timestamp now = Timestamp.from(NOW);
		jdbc.update("insert into landlord_parties (id, full_name, phone, state, checked_at, created_by_user_id, name_by_user_id,"
				+ " phone_by_user_id, created_at, updated_at) values (?, 'Record Holder', ?, 'ACTIVE', ?, ?, ?, ?, ?, ?)", recordId,
				String.format("+8498%07d", SEQUENCE.incrementAndGet()), now, id(), id(), id(), now, now);
		return OwnerRef.party(recordId);
	}

	/** A home an intake created: of this user, or of nobody that the property itself names. */
	private String home(String userOwnerIdOrNull, String wardCode, String street) {
		String propertyId = id();
		LocalDateTime now = LocalDateTime.of(2026, 12, 24, 9, 0);
		jdbc.update("insert into properties (id, property_code, title, street, ward, city, owner_id, created_at, updated_at,"
						+ " created_by, updated_by, asset_type, rental_layout, ward_code, address_norm, intake_id) values (?, ?, 'Whole house',"
						+ " ?, 'Hải Châu', 'Đà Nẵng', ?, ?, ?, 'seed', 'seed', 'HOUSE', 'WHOLE', ?, ?, ?)", propertyId,
				"SV-HOU-" + String.format("%06d", 700_000 + SEQUENCE.incrementAndGet()), street, userOwnerIdOrNull, now, now, wardCode,
				street, id());
		return propertyId;
	}

	private void holds(String propertyId, OwnerRef holder, String relation, LocalDate from, LocalDate toOrNull) {
		jdbc.update("insert into property_ownerships (id, property_id, user_id, party_id, relation_type, verification_state,"
						+ " valid_from, valid_to, created_at) values (?, ?, ?, ?, ?, 'VERIFIED', ?, ?, ?)", id(), propertyId,
				holder.isParty() ? null : holder.id(), holder.isParty() ? holder.id() : null, relation, from, toOrNull,
				Timestamp.from(NOW));
	}

	/** A home of this owner as its creation leaves it. */
	private String homeOf(OwnerRef owner, String wardCode, String street) {
		String propertyId = home(owner.isParty() ? null : owner.id(), wardCode, street);
		holds(propertyId, owner, "OWNER", today(), null);
		return propertyId;
	}

	private List<String> page(OwnerRef owner, String wardCodeOrNull, String qOrNull, int offset, int limit) {
		return inventory.ownedPage(owner, wardCodeOrNull, qOrNull, offset, limit).stream().map(PropertyFacts::id).toList();
	}

	private String codeOf(String propertyId) {
		return jdbc.queryForObject("select property_code from properties where id = ?", String.class, propertyId);
	}

	/** Only a home whose single owner of today is the record: anything else is not known to be the record's. */
	@Test
	void owned_byRecord_onlyItsHomes() {
		OwnerRef party = record(id());
		OwnerRef other = record(id());
		String mine = homeOf(party, WARD, "1 bach dang");
		String formerOwner = homeOf(party, WARD, "1 bach dang");
		holds(formerOwner, other, "OWNER", today().minusDays(9), today().minusDays(1));
		holds(formerOwner, other, "AUTHORIZED_REPRESENTATIVE", today(), null);
		String withUserOwner = home(id(), WARD, "1 bach dang");
		holds(withUserOwner, party, "OWNER", today(), null);
		String twoOwners = homeOf(party, WARD, "1 bach dang");
		holds(twoOwners, other, "OWNER", today(), null);
		String twiceTheRecord = homeOf(party, WARD, "1 bach dang");
		holds(twiceTheRecord, party, "OWNER", today(), null);
		String besideAUser = homeOf(party, WARD, "1 bach dang");
		holds(besideAUser, OwnerRef.user(id()), "OWNER", today(), null);
		String ended = home(null, WARD, "1 bach dang");
		holds(ended, party, "OWNER", today().minusDays(9), today().minusDays(1));
		String startsLater = home(null, WARD, "1 bach dang");
		holds(startsLater, party, "OWNER", today().plusDays(1), null);
		String representative = home(null, WARD, "1 bach dang");
		holds(representative, party, "AUTHORIZED_REPRESENTATIVE", today(), null);
		String ofTheOther = homeOf(other, WARD, "1 bach dang");

		assertEquals(List.of(mine, formerOwner), page(party, null, null, 0, 20));
		assertEquals(2, inventory.ownedCount(party, null, null));
		for (String own : List.of(mine, formerOwner)) {
			assertTrue(inventory.ownsNow(own, party));
			assertEquals(own, inventory.ownedByCode(party, codeOf(own)).orElseThrow().id());
		}
		for (String foreign : List.of(withUserOwner, twoOwners, twiceTheRecord, besideAUser, ended, startsLater, representative,
				ofTheOther)) {
			assertFalse(inventory.ownsNow(foreign, party), foreign);
			assertEquals(Optional.empty(), inventory.ownedByCode(party, codeOf(foreign)), foreign);
		}
		assertEquals(List.of(ofTheOther), page(other, null, null, 0, 20));
	}

	@Test
	void owned_byRecord_filtersAndPages() {
		OwnerRef party = record(id());
		List<String> inWard = List.of(homeOf(party, WARD, "2 le loi"), homeOf(party, WARD, "4 le loi"), homeOf(party, WARD, "6 pasteur"));
		String elsewhere = homeOf(party, "20243", "8 le loi");

		assertEquals(inWard.subList(0, 2), page(party, WARD, null, 0, 2));
		assertEquals(inWard.subList(2, 3), page(party, WARD, null, 2, 2));
		assertEquals(3, inventory.ownedCount(party, WARD, null));
		assertEquals(inWard.subList(0, 2), page(party, WARD, "Lê Lợi", 0, 20));
		assertEquals(2, inventory.ownedCount(party, WARD, "Lê Lợi"));
		assertEquals(List.of(inWard.get(0), inWard.get(1), elsewhere), page(party, null, "le loi", 0, 20));
		assertEquals(List.of(), page(party, null, "%", 0, 20));
	}

	/** Ids of accounts and of records come from one generator, but nothing keeps them apart: the type does. */
	@Test
	void ownsNow_recordAndUserNeverMatch() {
		String text = id();
		OwnerRef party = record(text);
		OwnerRef user = OwnerRef.user(text);
		String ofParty = homeOf(party, WARD, "3 tran phu");
		String ofUser = homeOf(user, WARD, "3 tran phu");

		assertEquals(List.of(true, false), List.of(inventory.ownsNow(ofParty, party), inventory.ownsNow(ofParty, user)));
		assertEquals(List.of(true, false), List.of(inventory.ownsNow(ofUser, user), inventory.ownsNow(ofUser, party)));
		assertEquals(List.of(ofParty), page(party, null, null, 0, 20));
		assertEquals(List.of(ofUser), page(user, null, null, 0, 20));
		assertEquals(Optional.empty(), inventory.ownedByCode(user, codeOf(ofParty)));
		assertEquals(Optional.empty(), inventory.ownedByCode(party, codeOf(ofUser)));
	}

	// ==================== the links of a home (property-create intake spec 4.10, SP-2) ====================

	/** An intake of this ward with its owner confirmed, one stored step before its target. */
	private InventoryIntake confirmed(String wardCode, String addressNorm, Double latitude, Double longitude) {
		InventoryIntake intake = InventoryIntake.create(id(), 1, id(), 1, new IntakeSourceRef(id(), "a".repeat(64),
				RentalLayout.WHOLE, AssetType.HOUSE, wardCode, addressNorm, latitude, longitude),
				List.of(new SelectedSpace(SPACE, "A1", "Floor 1")), NOW);
		run(() -> intakes.insert(intake));
		intake.awaitOwner(NOW);
		intake.confirmOwner(NOW);
		return intake;
	}

	private InventoryIntake linking(String wardCode, String addressNorm, String propertyId) {
		InventoryIntake intake = confirmed(wardCode, addressNorm, 16.07, 108.22);
		intake.target(new IntakeTarget(TargetMode.LINK, propertyId, null, List.of(new SpaceUnitMapping(SPACE, id()))), NOW);
		run(() -> intakes.update(intake));
		return intake;
	}

	private InventoryIntake completed(InventoryIntake intake, String propertyId) {
		OwnerRequest request = OwnerRequest.create(id(), intake.getId(), id(), "h".repeat(64), "{}", NOW.plusSeconds(600), id(), NOW);
		run(() -> requests.save(request));
		OwnerProof proof = OwnerProof.create(id(), intake.getId(), request.getId(), new ProofBinding(intake.getLeadId(), 1,
				intake.getSourceChecklistId(), intake.scopeHash()), id(), "owner-link-2026-11", 0, NOW);
		run(() -> proofs.save(proof));
		intake.complete(propertyId, proof.getId(), Map.of(), "h".repeat(64), id(), NOW);
		run(() -> intakes.update(intake));
		return intake;
	}

	private static LinkedPlaceRow placeOf(InventoryIntake link) {
		return new LinkedPlaceRow(link.getId(), link.getLeadId(), link.getSourceChecklistId(), link.getResultPropertyId(),
				link.getSource().wardCode(), link.getAssetType(), link.getSource().addressNorm(), link.getSource().latitude(),
				link.getSource().longitude());
	}

	@Test
	void linkedPlacesOfWard_completedLinksOnly() {
		String ward = "20951";
		String home = id();
		InventoryIntake first = linking(ward, "5 tran phu", home);
		InventoryIntake created = confirmed(ward, "5 tran phu", null, null);
		created.target(new IntakeTarget(TargetMode.CREATE, null, null, List.of()), NOW);
		completed(created, id());
		linking(ward, "5 tran phu", home);
		completed(linking("20952", "5 tran phu", home), home);
		InventoryIntake withoutPin = confirmed(ward, "7 tran phu", null, null);
		withoutPin.target(new IntakeTarget(TargetMode.LINK, home, null, List.of(new SpaceUnitMapping(SPACE, id()))), NOW);
		completed(withoutPin, home);
		completed(first, home);

		assertEquals(List.of(placeOf(first), placeOf(withoutPin)), tx(() -> intakes.findLinkedPlacesOfWard(ward)));
	}

	@Test
	void linkedPlacesOfHomes_eachHome() {
		String home = id();
		String other = id();
		InventoryIntake first = linking("20953", "9 tran phu", home);
		InventoryIntake second = completed(linking("20953", "11 tran phu", other), other);
		InventoryIntake third = completed(linking("20954", "13 tran phu", home), home);
		completed(first, home);
		String notNamed = id();
		completed(linking("20953", "15 tran phu", notNamed), notNamed);

		assertEquals(List.of(placeOf(first), placeOf(second), placeOf(third)),
				tx(() -> intakes.findLinkedPlacesOfHomes(List.of(other, home))));
		assertEquals(List.of(), tx(() -> intakes.findLinkedPlacesOfHomes(List.of())));
	}

	private InventoryIntake inserted(String lead, int no) {
		InventoryIntake intake = InventoryIntake.create(id(), no, lead, 1, new IntakeSourceRef(id(), "a".repeat(64),
						RentalLayout.PARTS, AssetType.WHOLE_BUILDING, "20242", "1 bach dang", 16.07, 108.22),
				List.of(new SelectedSpace(SPACE, "P101", "Floor 1")), NOW);
		run(() -> intakes.insert(intake));
		return intake;
	}

	private void run(Runnable body) {
		new TransactionTemplate(transactionManager).executeWithoutResult(status -> body.run());
	}

	private <T> T tx(java.util.function.Supplier<T> body) {
		return new TransactionTemplate(transactionManager).execute(status -> body.get());
	}

	/** A fresh 26-character id. */
	private static String id() {
		return String.format("01REPO%020d", SEQUENCE.incrementAndGet());
	}
}
