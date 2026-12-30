package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import vn.sunvibe.PostgresContainerConfig;
import vn.sunvibe.property.core.domain.model.intake.ConfirmationHolder;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.OwnerRequest;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.intake.SelectedSpace;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OldConfirmationAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerRequestDomainRepository;

/**
 * What landlords on paper answered about old confirmations, through its repository on a real PostgreSQL (property-create
 * paper-owner spec 4.7). The annotations are the persistence tests' set, so they share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class OldConfirmationAnswerRepositoryPostgresTest {

	private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private static final AtomicInteger SEQUENCE = new AtomicInteger();
	private static final String BASIS = "Asked who had confirmed the home before";

	@Autowired
	private OldConfirmationAnswerDomainRepository answers;

	@Autowired
	private InventoryIntakeDomainRepository intakes;

	@Autowired
	private OwnerRequestDomainRepository requests;

	@Autowired
	private OwnerProofDomainRepository proofs;

	@Autowired
	private PlatformTransactionManager transactionManager;

	/** Each answer, each way of asking and each holder once; the numbers come back in the order of the enum. */
	@Test
	void insert_readBack_everyValue() {
		OwnerProof proof = stored();
		String lead = proof.getBinding().leadId();
		OldConfirmationAnswer byCall = new OldConfirmationAnswer(31, lead, proof.getId(), OldConfirmationReply.AGREED,
				ConfirmationHolder.LANDLORD, NOW.minusSeconds(60), CheckMethod.CALL,
				List.of(CheckNumber.LANDLORD_PHONE, CheckNumber.LEAD_PHONE), "OTHER_NOT_STAFF", "old-confirmations-2026-12", BASIS,
				"01OLDAMNGR0000000000000001", NOW);
		OldConfirmationAnswer inPerson = new OldConfirmationAnswer(32, lead, proof.getId(), OldConfirmationReply.NOT_AGREED,
				ConfirmationHolder.SOMEBODY_ELSE, NOW, CheckMethod.IN_PERSON, List.of(), "NOT_ASKED", "old-confirmations-2026-12",
				BASIS, "01OLDAMNGR0000000000000002", NOW.plusSeconds(1));
		OldConfirmationAnswer doubt = new OldConfirmationAnswer(33, lead, proof.getId(), OldConfirmationReply.IN_DOUBT,
				ConfirmationHolder.NOT_KNOWN, null, null, List.of(), "STAFF", "old-confirmations-2026-12", BASIS,
				"01OLDAMNGR0000000000000003", NOW.plusSeconds(2));

		insert(byCall, inPerson, doubt);

		List<OldConfirmationAnswer> read = read(lead);
		assertEquals(List.of(byCall, inPerson, doubt), read);
		assertEquals(List.of(CheckNumber.LEAD_PHONE, CheckNumber.LANDLORD_PHONE), read.getFirst().numbersUsed());
		read.forEach(answer -> assertFalse(answer.toString().contains(BASIS), "the basis is printed nowhere"));
	}

	/** By time, then by id, and only those of the lead. */
	@Test
	void findByLeadId_ordered() {
		OwnerProof proof = stored();
		OwnerProof elsewhere = stored();
		OldConfirmationAnswer first = doubt(43, proof, NOW);
		OldConfirmationAnswer sameTimeHigher = doubt(45, proof, NOW);
		OldConfirmationAnswer last = doubt(42, proof, NOW.plusSeconds(5));
		OldConfirmationAnswer ofAnother = doubt(44, elsewhere, NOW);

		insert(last, sameTimeHigher, ofAnother, first);

		assertEquals(List.of(first, sameTimeHigher, last), read(proof.getBinding().leadId()));
		assertEquals(List.of(), read(id()));
	}

	private static OldConfirmationAnswer doubt(long id, OwnerProof proof, Instant at) {
		return new OldConfirmationAnswer(id, proof.getBinding().leadId(), proof.getId(), OldConfirmationReply.IN_DOUBT,
				ConfirmationHolder.NOT_KNOWN, null, null, List.of(), "NOT_ASKED", "old-confirmations-2026-12", BASIS,
				"01OLDAMNGR0000000000000001", at);
	}

	/** Any evidence will do here: which kind an answer may name is a rule of its command. */
	private OwnerProof stored() {
		InventoryIntake intake = InventoryIntake.create(id(), 1, id(), 1, new IntakeSourceRef(id(), "a".repeat(64),
						RentalLayout.PARTS, AssetType.WHOLE_BUILDING, "20242", "1 bach dang", 16.07, 108.22),
				List.of(new SelectedSpace(id(), "P101", "Floor 1")), NOW);
		OwnerRequest request = OwnerRequest.create(id(), intake.getId(), id(), "h".repeat(64), "{}", NOW.plusSeconds(600), id(), NOW);
		OwnerProof proof = OwnerProof.create(id(), intake.getId(), request.getId(), new ProofBinding(intake.getLeadId(), 1,
				intake.getSourceChecklistId(), intake.scopeHash()), id(), "owner-link-2026-11", 0, NOW);
		tx(() -> {
			intakes.insert(intake);
			requests.save(request);
			proofs.save(proof);
			return null;
		});
		return proof;
	}

	private void insert(OldConfirmationAnswer... rows) {
		tx(() -> {
			List.of(rows).forEach(answers::insert);
			return null;
		});
	}

	private List<OldConfirmationAnswer> read(String leadId) {
		return tx(() -> answers.findByLeadId(leadId));
	}

	private <T> T tx(Supplier<T> body) {
		return new TransactionTemplate(transactionManager).execute(status -> body.get());
	}

	/** A fresh 26-character id. */
	private static String id() {
		return String.format("01OLDA%020d", SEQUENCE.incrementAndGet());
	}
}
