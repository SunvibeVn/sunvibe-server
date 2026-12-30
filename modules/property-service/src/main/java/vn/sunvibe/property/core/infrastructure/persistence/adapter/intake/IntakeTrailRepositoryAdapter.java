package vn.sunvibe.property.core.infrastructure.persistence.adapter.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import java.util.Set;

/**
 * Repository Implementation - the insert-only trail. Plain SQL: these rows are never read back as objects, so an entity
 * would add nothing. Each write joins the caller's transaction through the shared connection.
 */
@Service
@RequiredArgsConstructor
public class IntakeTrailRepositoryAdapter implements IntakeTrailDomainRepository {

    /** The actions stand as literals: a parameter would hide them from the partial indexes behind these counts. */
    public static final String EVIDENCE_ATTEMPTS_ON_LEAD_SQL = "select count(*) from inventory_access_logs"
            + " where lead_id = ? and action = 'LANDLORD_EVIDENCE_TRIED' and accessed_at > ?";
    public static final String ATTEMPTS_OF_USER_SQL = "select count(*) from inventory_access_logs"
            + " where user_id = ? and action in ('LANDLORD_EVIDENCE_TRIED', 'LANDLORD_CONTACT_TRIED') and accessed_at > ?";
    public static final String DENIED_CHECKS_SQL = "select count(*) from inventory_access_logs"
            + " where user_id = ? and lead_id = ? and action = 'PAPER_CHECK_DENIED' and accessed_at > ?";
    /** A row of an acceptance names the record; one of a recording names nobody. */
    public static final String REFUSED_ACCEPTANCES_SQL = "select count(*) from inventory_access_logs"
            + " where user_id = ? and lead_id = ? and action = 'LANDLORD_PHONE_REFUSED' and party_id is not null"
            + " and accessed_at > ?";
    public static final String STAFF_PHONES_ON_LEAD_SQL = "select count(*) from inventory_access_logs"
            + " where lead_id = ? and action = 'LANDLORD_PHONE_REFUSED' and party_id is null";

    private final JdbcTemplate jdbc;

    @Override
    public void recordEvent(String intakeId, String actorUserIdOrNull, String action, Instant occurredAt) {
        jdbc.update("insert into inventory_intake_events (intake_id, actor_user_id, action, occurred_at)"
                + " values (?, ?, ?, ?)", intakeId, actorUserIdOrNull, action, Timestamp.from(occurredAt));
    }

    @Override
    public Optional<Instant> latestOnLead(String leadId, String action) {
        return Optional.ofNullable(jdbc.queryForObject("select max(e.occurred_at) from inventory_intake_events e"
                + " join inventory_intakes i on i.id = e.intake_id where i.lead_id = ? and e.action = ?", Timestamp.class, leadId,
                action)).map(Timestamp::toInstant);
    }

    @Override
    public void recordAccess(String userId, String leadId, String intakeIdOrNull, String caseIdOrNull, String action,
                             Instant accessedAt) {
        jdbc.update("insert into inventory_access_logs (user_id, lead_id, intake_id, case_id, action, accessed_at)"
                + " values (?, ?, ?, ?, ?, ?)", userId, leadId, intakeIdOrNull, caseIdOrNull, action,
                Timestamp.from(accessedAt));
    }

    @Override
    public void recordLandlordAccess(String userId, String leadId, String intakeIdOrNull, String partyIdOrNull, String action,
                                     Instant accessedAt) {
        jdbc.update("insert into inventory_access_logs (user_id, lead_id, intake_id, party_id, action, accessed_at)"
                + " values (?, ?, ?, ?, ?, ?)", userId, leadId, intakeIdOrNull, partyIdOrNull, action,
                Timestamp.from(accessedAt));
    }

    @Override
    public void recordCaseOwnerAccess(String userId, String leadId, String intakeId, String caseId, String partyId, String action,
                                      Instant accessedAt) {
        jdbc.update("insert into inventory_access_logs (user_id, lead_id, intake_id, case_id, party_id, action, accessed_at)"
                + " values (?, ?, ?, ?, ?, ?, ?)", userId, leadId, intakeId, caseId, partyId, action, Timestamp.from(accessedAt));
    }

    @Override
    public int evidenceAttemptsOnLead(String leadId, Instant since) {
        return count(EVIDENCE_ATTEMPTS_ON_LEAD_SQL, leadId, Timestamp.from(since));
    }

    @Override
    public int attemptsOfUser(String userId, Instant since) {
        return count(ATTEMPTS_OF_USER_SQL, userId, Timestamp.from(since));
    }

    @Override
    public boolean deniedSince(String userId, String leadId, Instant since) {
        return count(DENIED_CHECKS_SQL, userId, leadId, Timestamp.from(since)) > 0;
    }

    @Override
    public boolean acceptedPhoneRefusedSince(String userId, String leadId, Instant since) {
        return count(REFUSED_ACCEPTANCES_SQL, userId, leadId, Timestamp.from(since)) > 0;
    }

    @Override
    public int staffPhoneRefusalsOnLead(String leadId) {
        return count(STAFF_PHONES_ON_LEAD_SQL, leadId);
    }

    private int count(String sql, Object... parameters) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Integer.class, parameters));
    }

    @Override
    public Set<String> actorsOfLead(String leadId) {
        return Set.copyOf(jdbc.queryForList("select e.actor_user_id from inventory_intake_events e"
                + " join inventory_intakes i on i.id = e.intake_id where i.lead_id = ? and e.actor_user_id is not null"
                + " union select p.user_id from inventory_owner_proofs p where p.lead_id = ? and p.user_id is not null",
                String.class, leadId, leadId));
    }

    @Override
    public Map<String, Set<String>> actorsOfLeads(Collection<String> leadIds) {
        if (leadIds.size() > MAX_LEADS) {
            throw new IllegalArgumentException("At most " + MAX_LEADS + " leads are read at once.");
        }
        Map<String, Set<String>> actors = new HashMap<>();
        if (!leadIds.isEmpty()) {
            String[] ids = leadIds.toArray(String[]::new);
            jdbc.query("select i.lead_id, e.actor_user_id from inventory_intake_events e join inventory_intakes i"
                    + " on i.id = e.intake_id where i.lead_id = any(?) and e.actor_user_id is not null"
                    + " union select p.lead_id, p.user_id from inventory_owner_proofs p"
                    + " where p.lead_id = any(?) and p.user_id is not null",
                    row -> {
                        actors.computeIfAbsent(row.getString(1), lead -> new HashSet<>()).add(row.getString(2));
                    }, ids, ids);
        }
        return actors;
    }
}
