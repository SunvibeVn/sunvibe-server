package vn.sunvibe.property.core.domain.repository;

import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryEntry;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyHistoryType;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.domain.model.party.LeadPhoneMarks;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Landlord records and their history (property-create paper-owner spec 4.2). Reads answer the stored row as it stands
 * now; every write is flushed.
 */
public interface LandlordPartyDomainRepository {

    /**
     * Stores what {@link LandlordParty#create} sets, in one statement that waits for a concurrent insert of the phone.
     *
     * @return false when a record that is not discarded has this phone; the caller then reads it with
     *         {@link #findByPhone}, which is empty when that record was discarded meanwhile (paper-owner spec 4.5)
     */
    boolean insertIfAbsent(LandlordParty party);

    Optional<LandlordParty> findById(LandlordPartyId id);

    /** The records of these ids that exist, in one statement; an empty input reads nothing. */
    List<LandlordParty> findByIds(Collection<LandlordPartyId> ids);

    /**
     * What the standing of each of these records is read from, in one statement and in no order; an unknown id is left out, and
     * an empty input reads nothing.
     */
    List<LandlordStandingFacts> findStandings(Collection<LandlordPartyId> ids);

    /** The row under a FOR NO KEY UPDATE lock, read after the lock is taken (paper-owner spec 6.1). */
    Optional<LandlordParty> lockById(LandlordPartyId id);

    /** {@link #lockById} that waits for nobody: empty as well when another transaction holds the row. */
    Optional<LandlordParty> tryLockById(LandlordPartyId id);

    /**
     * The row under a FOR SHARE lock, read after the lock is taken: whoever completes or restores on the record's evidence
     * keeps it as it is, and lets others do the same (property-create paper-owner spec 6.1).
     */
    Optional<LandlordParty> lockForShare(LandlordPartyId id);

    /** The record that is not discarded and has this phone in use. */
    Optional<LandlordParty> findByPhone(String phone);

    /** The record this phone waits on for a recheck. */
    Optional<LandlordParty> findByPendingPhone(String phone);

    /** How many records that nobody used had this phone. */
    long discardedWithPhone(String phone);

    /**
     * Writes every field, the version unchecked: only under {@link #lockById} of the same transaction.
     *
     * @throws vn.sunvibe.property.core.domain.exception.LandlordPhoneTakenException when a phone index refuses it;
     *         that transaction is lost
     */
    void update(LandlordParty party);

    void recordHistory(LandlordPartyHistoryEntry entry);

    /** Oldest first: by time, then id. */
    List<LandlordPartyHistoryEntry> findHistory(LandlordPartyId partyId);

    /** The entries of this type, the latest first: by time, then id. */
    List<LandlordPartyHistoryEntry> newestOfType(LandlordPartyId id, LandlordPartyHistoryType type, int limit);

    long countOfType(LandlordPartyId id, LandlordPartyHistoryType type);

    /** When this landlord stopped everything last. */
    Optional<Instant> lastStopAt(LandlordPartyId id);

    /** When a manager typed this evidence over an accepted one; empty for evidence that an assignee recorded. */
    Optional<Instant> correctionOf(LandlordPartyId id, String proofId);

    /** Who changed or released this landlord's contact, or corrected evidence of it, from this moment on. */
    Set<String> contactActorsSince(LandlordPartyId id, Instant since);

    /** What was said about this lead's phone, whatever record it was said about (property-create paper-owner spec 4.4). */
    LeadPhoneMarks leadPhoneMarks(String leadId);

    /** {@link #leadPhoneMarks(String)} of each of these leads in one statement; an empty input reads nothing. */
    Map<String, LeadPhoneMarks> leadPhoneMarks(Collection<String> leadIds);

    /**
     * The leads whose phone stopped counting when this record gave up its phone, each with everybody who released the record's
     * phone then or since; a lead whose phone was taken back since is not among them. What another record left on a lead is not
     * asked.
     */
    Map<String, Set<String>> dropActorsByLead(LandlordPartyId id);

    /** When a manager last changed the contact of this record or released its phone; empty when nobody ever did. */
    Optional<Instant> lastContactChangeAt(LandlordPartyId id);

    /** When somebody last finished a recheck of the contact, whichever contact it left; empty when nobody ever did. */
    Optional<Instant> lastRecheckAt(LandlordPartyId id);

    /**
     * The next records after this id that are not discarded, that nobody uses and that no evidence in force names, in the order
     * of the ids. Without a lock, so whoever acts on one asks again.
     */
    List<String> findUnused(String afterId, int limit);

    /** The next records after this id that were discarded by then and still have a name or a phone, as {@link #findUnused}. */
    List<String> findToForget(Instant discardedBy, String afterId, int limit);
}
