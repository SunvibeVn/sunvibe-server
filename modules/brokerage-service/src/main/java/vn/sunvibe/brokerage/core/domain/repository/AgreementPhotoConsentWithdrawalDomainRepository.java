package vn.sunvibe.brokerage.core.domain.repository;

import vn.sunvibe.brokerage.core.domain.model.agreement.PhotoConsentWithdrawal;

import java.util.List;

/**
 * The records of the owner's photo permission withdrawals (brokerage-agreement US-7 AC-1, BR-9; E05-S9b spec S9b-D1,
 * S9b-D7): append-only, kept beside the aggregate, which holds only the latest date per item, and written in the
 * agreement's transaction under its row lock. No record is edited, deleted or undone.
 */
public interface AgreementPhotoConsentWithdrawalDomainRepository {

    /** Appends the record to the agreement and flushes. */
    void record(String agreementId, PhotoConsentWithdrawal withdrawal);

    /** The agreement's records, the newest recorded first (then the one with the greater id), at most {@code limit}. */
    List<PhotoConsentWithdrawal> newestOf(String agreementId, int limit);
}
