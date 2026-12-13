package vn.sunvibe.brokerage.core.testsupport;

import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;
import vn.sunvibe.brokerage.core.domain.repository.AgreementPhotoConsentWithdrawalDomainRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Photo permission withdrawal records in a list (E05-S9a spec S9a-D7). The adapter's ids are ULIDs, greater for a later
 * record, so the order of insertion stands for the id: for one instant the later record comes first.
 */
public final class InMemoryPhotoConsentWithdrawalRepository implements AgreementPhotoConsentWithdrawalDomainRepository {

    /** A stored record and the agreement it belongs to. */
    public record Stored(String agreementId, PhotoConsentWithdrawal withdrawal) {
    }

    private final List<Stored> records = new ArrayList<>();

    /** Stores a record as if an earlier transaction had written it. */
    public InMemoryPhotoConsentWithdrawalRepository store(String agreementId, PhotoConsentWithdrawal withdrawal) {
        records.add(new Stored(agreementId, withdrawal));
        return this;
    }

    @Override
    public void record(String agreementId, PhotoConsentWithdrawal withdrawal) {
        records.add(new Stored(agreementId, withdrawal));
    }

    @Override
    public List<PhotoConsentWithdrawal> newestOf(String agreementId, int limit) {
        List<Stored> newestInsertedFirst = new ArrayList<>(records.reversed());
        return newestInsertedFirst.stream().filter(stored -> stored.agreementId().equals(agreementId))
                .map(Stored::withdrawal)
                .sorted(Comparator.comparing(PhotoConsentWithdrawal::recordedAt).reversed())
                .limit(limit)
                .toList();
    }

    /** Every record, in insertion order. */
    public List<Stored> all() {
        return List.copyOf(records);
    }
}
