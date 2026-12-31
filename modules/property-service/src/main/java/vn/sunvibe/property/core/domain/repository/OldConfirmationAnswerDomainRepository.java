package vn.sunvibe.property.core.domain.repository;

import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;

import java.util.List;

/** What landlords on paper answered about old confirmations (property-create paper-owner spec 4.7). Rows are only ever added. */
public interface OldConfirmationAnswerDomainRepository {

    /** Writes the answer and flushes. */
    void insert(OldConfirmationAnswer answer);

    /** Those of the lead in the order in which they were stored: by time, then by id. */
    List<OldConfirmationAnswer> findByLeadId(String leadId);
}
