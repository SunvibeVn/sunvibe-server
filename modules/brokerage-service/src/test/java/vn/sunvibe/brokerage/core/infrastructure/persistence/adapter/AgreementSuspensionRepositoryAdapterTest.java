package vn.sunvibe.brokerage.core.infrastructure.persistence.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static vn.sunvibe.shared.testsupport.StoredColumns.expected;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import vn.sunvibe.brokerage.core.domain.model.agreement.AgreementSuspension;
import vn.sunvibe.brokerage.core.domain.model.agreement.SuspensionReasonType;
import vn.sunvibe.brokerage.core.infrastructure.persistence.entity.AgreementSuspensionEntity;
import vn.sunvibe.brokerage.core.infrastructure.persistence.repository.AgreementSuspensionJpaRepository;
import vn.sunvibe.shared.testsupport.StoredColumns;

/**
 * The row of a suspension, column by column (SV-280): each value is one no other column of its type has, so two columns
 * swapped fail here, also when the way out and the way back swap the same two.
 */
class AgreementSuspensionRepositoryAdapterTest {

    private final CapturedRows<AgreementSuspensionEntity> rows = new CapturedRows<>();
    private final AgreementSuspensionRepositoryAdapter adapter = CapturedRows.withEntityManager(
            new AgreementSuspensionRepositoryAdapter(rows.repository(AgreementSuspensionJpaRepository.class)));

    @Test
    void suspension_keepsEachColumn() {
        AgreementSuspension stored = new AgreementSuspension("suspension-1", "agreement-1",
                SuspensionReasonType.DISPUTE, "note-1", "suspender-1", at(1), "releaser-1", at(2), "reason-1");

        adapter.open(stored);

        assertEquals(expected("id", "suspension-1", "agreement_id", "agreement-1",
                "reason_type", SuspensionReasonType.DISPUTE, "note", "note-1", "suspended_by", "suspender-1",
                "suspended_at", at(1), "released_by", "releaser-1", "released_at", at(2), "release_reason", "reason-1"),
                StoredColumns.of(rows.row()));
        assertEquals(List.of(stored), adapter.newestOf("agreement-1", 1));
    }

    private static Instant at(int minute) {
        return Instant.parse("2026-11-01T01:00:00Z").plusSeconds(60L * minute);
    }
}
