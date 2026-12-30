package vn.sunvibe.property.core.domain.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The insert-only trail of an intake (property-create intake I-4, property-create intake spec 4.12): the assignee commands, which make up the actor
 * set of D5-7 and D5-15, and the access log. Neither holds a phone, email, code, phrase, password or address.
 */
public interface IntakeTrailDomainRepository {

    /** The most leads of one {@link #actorsOfLeads}. */
    int MAX_LEADS = 250;

    void recordEvent(String intakeId, String actorUserIdOrNull, String action, Instant occurredAt);

    /** When this happened last on any intake of the lead. */
    Optional<Instant> latestOnLead(String leadId, String action);

    void recordAccess(String userId, String leadId, String intakeIdOrNull, String caseIdOrNull, String action,
                      Instant accessedAt);

    /**
     * A read or an attempt about a landlord (property-create paper-owner spec 9.2).
     *
     * @param partyIdOrNull the landlord record it was about; null while no record is decided
     */
    void recordLandlordAccess(String userId, String leadId, String intakeIdOrNull, String partyIdOrNull, String action,
                              Instant accessedAt);

    /** A landlord's name was read in a duplicate case (property-create paper-owner spec 9.2). */
    void recordCaseOwnerAccess(String userId, String leadId, String intakeId, String caseId, String partyId, String action,
                               Instant accessedAt);

    /** How often anybody tried to record evidence on the lead after this time. */
    int evidenceAttemptsOnLead(String leadId, Instant since);

    /** How often this user tried to record evidence or to change a contact after this time, on any lead. */
    int attemptsOfUser(String userId, Instant since);

    /** Whether this user was denied a landlord's check on this lead after this time. */
    boolean deniedSince(String userId, String leadId, Instant since);

    /** Whether an acceptance by this user on this lead met a staff phone after this time; a refused recording is none. */
    boolean acceptedPhoneRefusedSince(String userId, String leadId, Instant since);

    /** How often a phone that somebody gave on this lead was refused as a staff phone. */
    int staffPhoneRefusalsOnLead(String leadId);

    /**
     * Everyone who ran an assignee command on any intake of the lead, and every account that ever confirmed on one, whatever
     * became of the confirmation (property-create paper-owner PL-50). Evidence on paper names no account, and a request that
     * nobody confirmed adds nobody.
     */
    Set<String> actorsOfLead(String leadId);

    /**
     * {@link #actorsOfLead} of each of these leads in one statement; a lead with none is absent. An empty input reads nothing;
     * a caller with more leads splits its set.
     *
     * @throws IllegalArgumentException for more than {@link #MAX_LEADS} leads, before any statement
     */
    Map<String, Set<String>> actorsOfLeads(Collection<String> leadIds);
}
