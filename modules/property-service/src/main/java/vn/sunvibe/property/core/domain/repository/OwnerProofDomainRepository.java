package vn.sunvibe.property.core.domain.repository;

import vn.sunvibe.property.core.domain.model.intake.OwnerProof;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Owner proofs (property-create intake I-3). Reads answer the stored row as it stands now. */
public interface OwnerProofDomainRepository {

    /** The most leads of one {@link #findByLeadIds}. */
    int MAX_LEADS = 250;

    /** Inserts or writes the row and flushes. */
    void save(OwnerProof proof);

    Optional<OwnerProof> findById(String id);

    /** The row under a FOR NO KEY UPDATE lock, read after the lock is taken. */
    Optional<OwnerProof> lockById(String id);

    /** {@link #lockById} that waits for nobody: empty as well when another transaction holds the row. */
    Optional<OwnerProof> tryLockById(String id);

    /** The one proof of the intake neither withdrawn nor voided, live or not. */
    Optional<OwnerProof> findInForce(String intakeId);

    /** {@link #findInForce} of each of these intakes in one statement; an empty input reads nothing. */
    List<OwnerProof> findInForceOf(Collection<String> intakeIds);

    /** Whether the intake has evidence on paper, in any state. */
    boolean paperProofOnRow(String intakeId);

    /** Whether evidence for this landlord record was ever accepted and that was not cancelled. */
    boolean acceptanceCounts(String partyId);

    /** Whether evidence in force names this landlord record, on any lead; the one proof is left out of the question. */
    boolean inForceNames(String partyId, String exceptProofIdOrNull);

    /** The landlord records that evidence in force on this lead names, on any of its intakes. */
    Set<String> recordsInForceOnLead(String leadId);

    /** The evidence on paper that was recorded last on this intake, in any state. */
    Optional<OwnerProof> latestPaperOnRow(String intakeId);

    /** The lead's evidence on paper that was recorded last, on any of its intakes and in any state. */
    Optional<OwnerProof> latestPaperOnLead(String leadId);

    /** When this landlord record was first checked by nobody of these users; a check that was cancelled is none. */
    Optional<Instant> firstCheckNotBy(String partyId, Set<String> userIds);

    /** The proof when it is one of this lead. */
    Optional<OwnerProof> findOnLead(String leadId, String proofId);

    /** When an account's confirmation on this lead was withdrawn last, by the account or by staff. */
    Optional<Instant> latestAccountWithdrawal(String leadId);

    /** The same for each of these leads that has one, in one statement; an empty input reads nothing. */
    Map<String, Instant> latestAccountWithdrawals(Collection<String> leadIds);

    /** Whether the lead ever had evidence on paper, on any of its intakes and in any state. */
    boolean anyPaperOnLead(String leadId);

    /** All evidence that names this landlord record, on any lead and in any state. */
    List<OwnerProof> findByPartyId(String partyId);

    /** How much of the evidence this user recorded was refused, for whatever landlord. */
    long refusedOfRecorder(String userId);

    /** How many intakes other than this one have evidence with this reference of a paper file. */
    long otherIntakesWithFileReference(String fileReference, String intakeId);

    Optional<OwnerProof> findByRequestId(String requestId);

    /** The proofs of the lead, by the time they were recorded or confirmed, then by id. */
    List<OwnerProof> findByLeadId(String leadId);

    /**
     * The proofs of these leads in one statement, by lead and then as {@link #findByLeadId} orders them. An empty input reads
     * nothing; a caller with more leads splits its set.
     *
     * @throws IllegalArgumentException for more than {@link #MAX_LEADS} leads, before any statement
     */
    List<OwnerProof> findByLeadIds(Collection<String> leadIds);

    /** The proofs of these ids that exist, in one statement; an empty input reads nothing. */
    List<OwnerProof> findByIds(Collection<String> ids);

    /**
     * The accepted proofs ({@link OwnerProof#accepted()}) of these leads in one statement, by lead and in the order of
     * {@link #findByLeadId}; an empty input reads nothing. Evidence that waits, was refused or was cancelled is not read.
     */
    List<OwnerProof> findAcceptedByLeadIds(Collection<String> leadIds);

    /** Every proof of the account, for the signals of the owner check (property-create intake spec 7.1). */
    List<OwnerProof> findByUserId(String userId);

    /** Every proof whose request this user created (property-create intake spec 7.1). */
    List<OwnerProof> findByRequestCreator(String creatorUserId);

    /**
     * Counts a wrong phrase in one guarded statement, so parallel entries all count (A-14). The fifth ends the phrase; the
     * proof stays.
     *
     * @return the attempts after this one; 0 when no phrase is open
     */
    int countWrongPhrase(String id, int limit);

    /** The next leads after this id on which evidence on paper in force waits for a check, in the order of their ids. */
    List<String> findLeadsWithWaitingPaper(String afterLeadId, int limit);

    /**
     * Since when each of these is over: the earliest of its withdrawal, its voiding and the landlord's stop that killed it.
     * Left out: evidence that is not over, the proof of an account, and evidence killed by a stop that the History does not
     * tell, unless something else ended it. An empty input reads nothing.
     */
    Map<String, Instant> findEnds(Collection<String> ids);

    /**
     * The next evidence after this id that is no longer in force, was over by then ({@link #findEnds}) and still has what its
     * recorder typed, in the order of the ids. Without a lock, so whoever acts on one asks again.
     */
    List<String> findOverWithTyped(Instant overBy, String afterId, int limit);
}
