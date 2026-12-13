package vn.sunvibe.brokerage.core.domain.repository;

import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;

import java.util.List;

/**
 * The photo permission withdrawal records of the agreements (E05-S9a spec S9a-D7): kept beside the aggregate, which holds
 * only the latest date per item, and written and read in the agreement's transaction under its row lock.
 */
public interface AgreementPhotoConsentWithdrawalDomainRepository {

    /** Inserts one record of the agreement under a new id. */
    void record(String agreementId, PhotoConsentWithdrawal withdrawal);

    /** The agreement's records, the newest recorded first (then the greater id), at most {@code limit}. */
    List<PhotoConsentWithdrawal> newestOf(String agreementId, int limit);
}
