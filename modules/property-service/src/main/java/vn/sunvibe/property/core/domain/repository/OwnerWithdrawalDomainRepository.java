package vn.sunvibe.property.core.domain.repository;

import vn.sunvibe.property.core.domain.model.intake.OwnerWithdrawal;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Withdrawals of one home that staff recorded (property-create paper-owner spec 4.7). Rows are only ever added. */
public interface OwnerWithdrawalDomainRepository {

    /** Writes the withdrawal and flushes. */
    void insert(OwnerWithdrawal withdrawal);

    /** Those of the lead, the latest first: by time, then by id. */
    List<OwnerWithdrawal> findNewestByLead(String leadId, int limit);

    long countByLead(String leadId);

    /** When the last one of the lead was recorded. */
    Optional<Instant> latestRecordedAt(String leadId);

    /** The same for each of these leads that has one, in one statement; an empty input reads nothing. */
    Map<String, Instant> latestRecordedAt(Collection<String> leadIds);
}
