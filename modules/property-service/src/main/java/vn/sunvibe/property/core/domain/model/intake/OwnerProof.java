package vn.sunvibe.property.core.domain.model.intake;

import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.ContactCheck;

import java.time.Instant;

/**
 * What a result knows about the home's owner. The first kind is the account's own confirmation and the manager's check of it
 * (property-create intake spec 4.6, I-3, D5-7, D5-10); it records who controlled the account, not who owns the asset
 * (property-create BR-3). The second kind is evidence on paper that names a landlord record (property-create paper-owner spec
 * 4.3): it has no account, no request and no phrase. The phrase hash, the basis and the evidence stay out of every log.
 */
public final class OwnerProof {

    /** A-14: wrong entries that end a phrase. */
    public static final int MAX_WRONG_PHRASES = 5;

    private final String id;
    private final String intakeId;
    private final String requestId;
    private final ProofBinding binding;
    private final String userId;
    private String statementVersion;
    private Instant confirmedAt;
    private final int signInLosses;
    private Instant withdrawnAt;
    private Instant voidedAt;
    private OwnerCheckState ownerCheck;
    private String phraseHash;
    private Instant phraseExpiresAt;
    private int phraseFailedAttempts;
    private String ownerCheckByUserId;
    private String ownerCheckBasis;
    private Instant ownerCheckAt;
    /** Null for the proof of an account. */
    private PaperEvidence evidence;

    private OwnerProof(String id, String intakeId, String requestId, ProofBinding binding, String userId,
                       String statementVersion, Instant confirmedAt, Instant withdrawnAt, Instant voidedAt,
                       OwnerCheckState ownerCheck, int signInLosses, String phraseHash, Instant phraseExpiresAt,
                       int phraseFailedAttempts, String ownerCheckByUserId, String ownerCheckBasis, Instant ownerCheckAt,
                       PaperEvidence evidence) {
        this.id = id;
        this.intakeId = intakeId;
        this.requestId = requestId;
        this.binding = binding;
        this.userId = userId;
        this.statementVersion = statementVersion;
        this.confirmedAt = confirmedAt;
        this.withdrawnAt = withdrawnAt;
        this.voidedAt = voidedAt;
        this.ownerCheck = ownerCheck;
        this.signInLosses = signInLosses;
        this.phraseHash = phraseHash;
        this.phraseExpiresAt = phraseExpiresAt;
        this.phraseFailedAttempts = phraseFailedAttempts;
        this.ownerCheckByUserId = ownerCheckByUserId;
        this.ownerCheckBasis = ownerCheckBasis;
        this.ownerCheckAt = ownerCheckAt;
        this.evidence = evidence;
    }

    public static OwnerProof create(String id, String intakeId, String requestId, ProofBinding binding, String userId,
                                    String statementVersion, int signInLosses, Instant now) {
        return new OwnerProof(id, intakeId, requestId, binding, userId, statementVersion, now, null, null,
                OwnerCheckState.REQUIRED, signInLosses, null, null, 0, null, null, null, null);
    }

    public static OwnerProof load(String id, String intakeId, String requestId, ProofBinding binding, String userId,
                                  String statementVersion, Instant confirmedAt, Instant withdrawnAt, Instant voidedAt,
                                  OwnerCheckState ownerCheck, int signInLosses, String phraseHash,
                                  Instant phraseExpiresAt, int phraseFailedAttempts, String ownerCheckByUserId,
                                  String ownerCheckBasis, Instant ownerCheckAt) {
        return new OwnerProof(id, intakeId, requestId, binding, userId, statementVersion, confirmedAt, withdrawnAt, voidedAt,
                ownerCheck, signInLosses, phraseHash, phraseExpiresAt, phraseFailedAttempts, ownerCheckByUserId,
                ownerCheckBasis, ownerCheckAt, null);
    }

    /**
     * Evidence on paper as staff record it (property-create paper-owner spec 4.4): it waits for a check and knows nothing of
     * one yet.
     */
    public static OwnerProof recorded(String id, String intakeId, ProofBinding binding, PaperEvidence evidence) {
        if (evidence == null || !evidence.asTyped()) {
            throw new IllegalArgumentException("Evidence is recorded with what was typed and without a check.");
        }
        return loadPaper(id, intakeId, binding, null, null, null, null, OwnerCheckState.REQUIRED, null, null, null, evidence);
    }

    /**
     * Evidence on paper as it is stored.
     *
     * @param statementVersionOrNull the version of the questions a checker asked; null until it is accepted
     * @param confirmedAtOrNull      when the landlord was called or met; null until it is accepted
     */
    public static OwnerProof loadPaper(String id, String intakeId, ProofBinding binding, String statementVersionOrNull,
                                       Instant confirmedAtOrNull, Instant withdrawnAt, Instant voidedAt,
                                       OwnerCheckState ownerCheck, String ownerCheckByUserId, String ownerCheckBasis,
                                       Instant ownerCheckAt, PaperEvidence evidence) {
        if (evidence == null) {
            throw new IllegalArgumentException("Evidence is required.");
        }
        return new OwnerProof(id, intakeId, null, binding, null, statementVersionOrNull, confirmedAtOrNull, withdrawnAt,
                voidedAt, ownerCheck, -1, null, null, 0, ownerCheckByUserId, ownerCheckBasis, ownerCheckAt, evidence);
    }

    /** Whether this is evidence on paper; else it is the proof of an account. */
    public boolean isPaper() {
        return evidence != null;
    }

    /** Whom the proof names as the owner: the account, or the landlord record. */
    public OwnerRef owner() {
        return isPaper() ? OwnerRef.party(evidence.partyId()) : OwnerRef.user(userId);
    }

    /** What its owner's counter has to equal still: the account's losses of sign-in, or the landlord's stops. */
    public int counter() {
        return isPaper() ? evidence.partyStops() : signInLosses;
    }

    /**
     * Checked, and on paper not cancelled (property-create paper-owner spec 4.1). The check stays a fact, so a proof is
     * still accepted when it is withdrawn or voided later.
     */
    public boolean accepted() {
        return ownerCheck == OwnerCheckState.DONE && (!isPaper() || evidence.cancelledAtOrNull() == null);
    }

    /** When the owner's word ended: the later of the withdrawal and the correction; null when neither happened. */
    public Instant stoppedAtOrNull() {
        Instant correctedAt = isPaper() ? evidence.correctedAtOrNull() : null;
        if (withdrawnAt == null || correctedAt == null) {
            return withdrawnAt == null ? correctedAt : withdrawnAt;
        }
        return withdrawnAt.isAfter(correctedAt) ? withdrawnAt : correctedAt;
    }

    public PaperEvidence evidenceOrNull() {
        return evidence;
    }

    /** Neither withdrawn nor voided: the row the partial unique index of I-3 counts. */
    public boolean inForce() {
        return withdrawnAt == null && voidedAt == null;
    }

    /**
     * I-3, D5-10: in force, on this binding, and its owner's counter has not moved since: the account has lost no sign-in,
     * the landlord has not stopped everything. A negative counter is not known, so it equals nothing.
     */
    public boolean isLive(ProofBinding current, int ownerCounter) {
        return inForce() && binding.equals(current) && sameCounter(ownerCounter);
    }

    /** Whether the owner's counter is known and has not moved since this proof was made. */
    public boolean sameCounter(int ownerCounter) {
        return ownerCounter >= 0 && counter() == ownerCounter;
    }

    public void withdraw(Instant now) {
        withdrawnAt = now;
        phraseHash = null;
    }

    /** The owner's word on a proof that is over: the withdrawal moves to it, and the proof stays over since its first end. */
    public void withdrawAgain(Instant now) {
        if (withdrawnAt != null) {
            voidNow(withdrawnAt);
        }
        withdraw(now);
    }

    public void voidNow(Instant now) {
        if (voidedAt == null) {
            voidedAt = now;
        }
        phraseHash = null;
    }

    /** A new start replaces any open phrase and zeroes its counter (property-create intake spec 4.6 step 6). */
    public void startCheck(String newPhraseHash, Instant expiresAt, String managerUserId, String basis, Instant now) {
        requireAccount();
        phraseHash = newPhraseHash;
        phraseExpiresAt = expiresAt;
        phraseFailedAttempts = 0;
        ownerCheckByUserId = managerUserId;
        ownerCheckBasis = basis;
        ownerCheckAt = now;
    }

    public boolean phraseOpen(Instant now) {
        return phraseHash != null && phraseExpiresAt != null && now.isBefore(phraseExpiresAt)
                && phraseFailedAttempts < MAX_WRONG_PHRASES;
    }

    public void countWrongPhrase() {
        requireAccount();
        phraseFailedAttempts++;
    }

    /** The starting manager stays as who checked; the hash goes and the expiry stays as the record of a start. */
    public void checkDone(Instant now) {
        requireAccount();
        ownerCheck = OwnerCheckState.DONE;
        ownerCheckAt = now;
        phraseHash = null;
    }

    /** property-create intake spec 4.6 step 6: the proof is void, and the refusal overwrites who, why and when. */
    public void refuse(String managerUserId, String basis, Instant now) {
        requireAccount();
        ownerCheck = OwnerCheckState.REFUSED;
        ownerCheckByUserId = managerUserId;
        ownerCheckBasis = basis;
        ownerCheckAt = now;
        voidNow(now);
    }

    /**
     * An independent checker reached the landlord (property-create paper-owner spec 4.4): what was typed goes, for the record
     * holds the contact now. Whoever recorded the evidence never checks it, and a letter of authority proves no owner.
     */
    public void acceptEvidence(ContactCheck check, String checkerUserId, String basis, Instant now) {
        requireWaiting();
        if (checkerUserId.equals(evidence.recordedByUserId())) {
            throw new IllegalStateException("Evidence is not checked by its recorder.");
        }
        if (evidence.documentType() == PaperDocumentType.AUTHORIZATION) {
            throw new IllegalStateException("A letter of authority is never accepted.");
        }
        ownerCheck = OwnerCheckState.DONE;
        confirmedAt = check.contactedAt();
        statementVersion = check.questionVersion();
        checkedBy(checkerUserId, basis, now);
        evidence = evidence.accepted(check);
    }

    /**
     * The evidence is over. It keeps why and who sent the lead, and nothing of a call; what was typed stays for its reader
     * (property-create paper-owner spec 4.4, 5.3).
     *
     * @param leadSentBy a name of {@code LeadSender}, or {@code NOT_ASKED}
     */
    public void refuseEvidence(PaperRefusalReason reason, String leadSentBy, String checkerUserId, String basis, Instant now) {
        requireWaiting();
        ownerCheck = OwnerCheckState.REFUSED;
        checkedBy(checkerUserId, basis, now);
        evidence = evidence.refused(reason, leadSentBy);
        voidNow(now);
    }

    /**
     * An acceptance that named the wrong person never counts again (property-create paper-owner spec 4.4). The check stays a
     * fact, and evidence that was over before keeps the time it ended.
     */
    public void cancelAcceptance(String userId, String basis, Instant now) {
        requireAcceptedEvidence("Only accepted evidence on paper is cancelled.");
        evidence = evidence.cancelled(userId, basis, now);
        voidNow(now);
    }

    /**
     * A corrected copy takes the place of accepted evidence (property-create paper-owner spec 4.4, 4.6): it is over, and its
     * check stays a fact. Evidence that was over before keeps the time it ended, and that of a withdrawal; a later correction
     * moves the time of the correction, because it ends what was checked since.
     */
    public void corrected(Instant now) {
        requireAcceptedEvidence("Only accepted evidence on paper is corrected.");
        evidence = evidence.corrected(now);
        voidNow(now);
    }

    /** Whether this is evidence that still has the name and the phone its recorder typed. */
    public boolean hasTyped() {
        return isPaper() && evidence.typedPhoneOrNull() != null;
    }

    /**
     * What the recorder typed is erased, some time after the evidence was over (property-create paper-owner spec 4.2). Evidence
     * that the landlord's stop killed stays in force and goes on waiting without it.
     */
    public void typedCleared(Instant now) {
        if (!hasTyped()) {
            throw new IllegalStateException("No typed name and phone are left.");
        }
        evidence = evidence.typedCleared(now);
    }

    private void requireAcceptedEvidence(String message) {
        if (!isPaper() || !accepted()) {
            throw new IllegalStateException(message);
        }
    }

    private void checkedBy(String checkerUserId, String basis, Instant now) {
        ownerCheckByUserId = checkerUserId;
        ownerCheckBasis = basis;
        ownerCheckAt = now;
    }

    private void requireWaiting() {
        if (!waitsForCheck()) {
            throw new IllegalStateException("No evidence on paper waits for a check.");
        }
    }

    /** Evidence on paper in force that nobody has accepted or refused. */
    public boolean waitsForCheck() {
        return isPaper() && inForce() && ownerCheck == OwnerCheckState.REQUIRED;
    }

    /**
     * property-create intake spec 4.6 step 6: for the signals a proof counts as refused if it is REFUSED, or if it is no longer live after a start
     * without DONE, however it died, so nothing dodges one.
     *
     * @param live whether the proof is live now
     */
    public boolean countsAsRefused(boolean live) {
        return ownerCheck == OwnerCheckState.REFUSED
                || (!live && phraseExpiresAt != null && ownerCheck != OwnerCheckState.DONE);
    }

    /** The phrase and the account's losses of sign-in belong to the first kind; evidence on paper has commands of its own. */
    private void requireAccount() {
        if (isPaper()) {
            throw new IllegalStateException("Evidence on paper has no account.");
        }
    }

    public String getId() {
        return id;
    }

    public String getIntakeId() {
        return intakeId;
    }

    /** Null for evidence on paper. */
    public String getRequestId() {
        return requestId;
    }

    public ProofBinding getBinding() {
        return binding;
    }

    /** Null for evidence on paper: {@link #owner} names the owner of either kind. */
    public String getUserId() {
        return userId;
    }

    public String getStatementVersion() {
        return statementVersion;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public Instant getWithdrawnAt() {
        return withdrawnAt;
    }

    public Instant getVoidedAt() {
        return voidedAt;
    }

    public OwnerCheckState getOwnerCheck() {
        return ownerCheck;
    }

    public int getSignInLosses() {
        requireAccount();
        return signInLosses;
    }

    public String getPhraseHash() {
        return phraseHash;
    }

    public Instant getPhraseExpiresAt() {
        return phraseExpiresAt;
    }

    public int getPhraseFailedAttempts() {
        return phraseFailedAttempts;
    }

    public String getOwnerCheckByUserId() {
        return ownerCheckByUserId;
    }

    public String getOwnerCheckBasis() {
        return ownerCheckBasis;
    }

    public Instant getOwnerCheckAt() {
        return ownerCheckAt;
    }

    @Override
    public String toString() {
        return "OwnerProof[" + id + " " + ownerCheck + "]";
    }
}
