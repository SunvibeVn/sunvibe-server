package vn.sunvibe.brokerage.core.infrastructure.persistence.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;
import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawalType;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;
import vn.sunvibe.brokerage.core.infrastructure.persistence.entity.AgreementPhotoConsentWithdrawalEntity;
import vn.sunvibe.brokerage.core.infrastructure.persistence.repository.AgreementPhotoConsentWithdrawalJpaRepository;
import vn.sunvibe.shared.testsupport.StoredColumns;

/**
 * The row of a photo permission withdrawal, column by column (SV-280): each value is one no other column of its type
 * has, so two columns swapped fail here, also when the way out and the way back swap the same two.
 */
class AgreementPhotoConsentWithdrawalRepositoryAdapterTest {

    private final CapturedRows<AgreementPhotoConsentWithdrawalEntity> rows = new CapturedRows<>();
    private final AgreementPhotoConsentWithdrawalRepositoryAdapter adapter = CapturedRows.withEntityManager(
            new AgreementPhotoConsentWithdrawalRepositoryAdapter(
                    rows.repository(AgreementPhotoConsentWithdrawalJpaRepository.class), () -> "withdrawal-1"));

    @Test
    void withdrawal_keepsEachColumn() {
        PhotoConsentWithdrawal stored = new PhotoConsentWithdrawal(PhotoConsentWithdrawalType.EXTERIOR,
                LocalDate.of(2026, 11, 2), WithdrawalChannel.EMAIL, "source-1", "recorder-1", at(1));

        adapter.record("agreement-1", stored);

        assertEquals(expected("id", "withdrawal-1", "agreement_id", "agreement-1",
                "withdrawal_type", PhotoConsentWithdrawalType.EXTERIOR, "reported_on", LocalDate.of(2026, 11, 2),
                "channel", WithdrawalChannel.EMAIL, "source", "source-1", "recorded_by", "recorder-1",
                "recorded_at", at(1)),
                StoredColumns.of(rows.row()));
        assertEquals(List.of(stored), adapter.newestOf("agreement-1", 1));
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
