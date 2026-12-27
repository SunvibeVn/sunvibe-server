package vn.sunvibe.brokerage.core.testsupport;

import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;
import vn.sunvibe.brokerage.core.domain.repository.AgreementPhotoConsentWithdrawalDomainRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Photo permission withdrawals in a list, append-only as the table is (E05-S9b spec S9b-D7). Two records of the same
 * moment read back the later appended first, as the adapter's greater id does.
 */
public final class InMemoryPhotoConsentWithdrawalRepository implements AgreementPhotoConsentWithdrawalDomainRepository {

    private record Stored(String agreementId, PhotoConsentWithdrawal withdrawal) {
    }

    private final List<Stored> records = new ArrayList<>();

    @Override
    public void record(String agreementId, PhotoConsentWithdrawal withdrawal) {
        records.add(new Stored(agreementId, withdrawal));
    }

    @Override
    public List<PhotoConsentWithdrawal> newestOf(String agreementId, int limit) {
        return records.reversed().stream()
                .filter(stored -> stored.agreementId().equals(agreementId))
                .map(Stored::withdrawal)
                .sorted(Comparator.comparing(PhotoConsentWithdrawal::recordedAt).reversed())
                .limit(limit)
                .toList();
    }

    /** Every record of every agreement, in the order recorded. */
    public List<PhotoConsentWithdrawal> all() {
        return records.stream().map(Stored::withdrawal).toList();
    }
}
