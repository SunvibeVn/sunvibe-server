package vn.sunvibe.property.core.domain.repository;

import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;

import java.util.Collection;
import java.util.List;

/** What managers said about the two owners of a case (property-create paper-owner spec 4.10). Rows are only ever added. */
public interface CaseOwnerAnswerDomainRepository {

    /** Writes the answer and flushes. */
    void insert(CaseOwnerAnswer answer);

    /** The answers of these cases by time, then id: one statement for all of them, and none without a case. */
    List<CaseOwnerAnswer> findByCaseIds(Collection<String> caseIds);

    /** Whether any answer names this landlord record, on either side or as its target. */
    boolean namesRecord(String partyId);
}
