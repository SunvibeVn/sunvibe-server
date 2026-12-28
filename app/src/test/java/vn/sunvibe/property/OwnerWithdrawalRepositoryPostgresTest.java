package vn.sunvibe.property;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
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
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerWithdrawal;
import vn.sunvibe.property.core.domain.model.intake.SelectedSpace;
import vn.sunvibe.property.core.domain.model.party.WithdrawalChannel;
import vn.sunvibe.property.core.domain.model.party.WithdrawalInformant;
import vn.sunvibe.property.core.domain.model.party.WithdrawalReport;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;

/**
 * Withdrawals of one home, as staff recorded them, through their repository on a real PostgreSQL (property-create paper-owner
 * spec 4.7). The annotations are the persistence tests' set, so they share one context. Needs Docker.
 */
@SpringBootTest(properties = {
		"spring.flyway.enabled=true",
		"spring.jpa.hibernate.ddl-auto=validate" })
@ActiveProfiles("test")
@Import(PostgresContainerConfig.class)
class OwnerWithdrawalRepositoryPostgresTest {

	private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
	private static final AtomicInteger SEQUENCE = new AtomicInteger();

	@Autowired
	private OwnerWithdrawalDomainRepository withdrawals;

	@Autowired
	private InventoryIntakeDomainRepository intakes;

	@Autowired
	private PlatformTransactionManager transactionManager;

	/** By time, then by id, the latest first; the count is that of the lead, not of the page. */
	@Test
	void insert_thenNewest_inOrder() {
		InventoryIntake row = stored();
		InventoryIntake elsewhere = stored();
		OwnerWithdrawal first = withdrawal(11, row, NOW, WithdrawalChannel.PHONE_CALL, WithdrawalInformant.LANDLORD);
		OwnerWithdrawal sameTimeHigher = withdrawal(13, row, NOW, WithdrawalChannel.OTHER, WithdrawalInformant.OTHER_PERSON);
		OwnerWithdrawal last = withdrawal(12, row, NOW.plusSeconds(5), WithdrawalChannel.EMAIL, WithdrawalInformant.LANDLORD);
		OwnerWithdrawal ofAnother = withdrawal(14, elsewhere, NOW.plusSeconds(9), WithdrawalChannel.MESSAGE,
				WithdrawalInformant.LANDLORD);

		tx(() -> {
			List.of(sameTimeHigher, last, first, ofAnother).forEach(withdrawals::insert);
			return null;
		});

		assertEquals(List.of(last, sameTimeHigher, first), tx(() -> withdrawals.findNewestByLead(row.getLeadId(), 50)));
		assertEquals(List.of(last, sameTimeHigher), tx(() -> withdrawals.findNewestByLead(row.getLeadId(), 2)));
		assertEquals(3, tx(() -> withdrawals.countByLead(row.getLeadId())));
	}

	@Test
	void latestRecordedAt_ofTheLeadOnly() {
		InventoryIntake row = stored();
		InventoryIntake elsewhere = stored();
		assertEquals(Optional.empty(), tx(() -> withdrawals.latestRecordedAt(row.getLeadId())));

		tx(() -> {
			withdrawals.insert(withdrawal(21, row, NOW.plusSeconds(3), WithdrawalChannel.IN_PERSON, WithdrawalInformant.LANDLORD));
			withdrawals.insert(withdrawal(22, row, NOW, WithdrawalChannel.IN_PERSON, WithdrawalInformant.LANDLORD));
			withdrawals.insert(withdrawal(23, elsewhere, NOW.plusSeconds(9), WithdrawalChannel.IN_PERSON,
					WithdrawalInformant.LANDLORD));
			return null;
		});

		assertEquals(Optional.of(NOW.plusSeconds(3)), tx(() -> withdrawals.latestRecordedAt(row.getLeadId())));
		assertEquals(0, tx(() -> withdrawals.countByLead(id())));
	}

	private static OwnerWithdrawal withdrawal(long id, InventoryIntake row, Instant at, WithdrawalChannel channel,
			WithdrawalInformant informant) {
		return new OwnerWithdrawal(id, row.getId(), row.getLeadId(), new WithdrawalReport(LocalDate.of(2026, 12, 20), channel,
				informant), "01OWDRSALE0000000000000001", at);
	}

	private InventoryIntake stored() {
		InventoryIntake intake = InventoryIntake.create(id(), 1, id(), 1, new IntakeSourceRef(id(), "a".repeat(64),
						RentalLayout.PARTS, AssetType.WHOLE_BUILDING, "20242", "1 bach dang", 16.07, 108.22),
				List.of(new SelectedSpace(id(), "P101", "Floor 1")), NOW);
		tx(() -> {
			intakes.insert(intake);
			return null;
		});
		return intake;
	}

	private <T> T tx(Supplier<T> body) {
		return new TransactionTemplate(transactionManager).execute(status -> body.get());
	}

	/** A fresh 26-character id. */
	private static String id() {
		return String.format("01OWDR%020d", SEQUENCE.incrementAndGet());
	}
}
