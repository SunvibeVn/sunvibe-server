package vn.sunvibe.property.core.domain.model.party;

import java.util.EnumSet;
import java.util.Set;

/**
 * What happened to a landlord record (property-create paper-owner spec 4.2), and which facts an entry of the type
 * needs: the same ones the CHECKs of {@code landlord_party_history} ask for.
 */
public enum LandlordPartyHistoryType {
    CREATED,
    /** Before the first acceptance. */
    NAME_OR_PHONE_CORRECTED,
    ACCEPTED,
    ACCEPTANCE_CANCELLED,
    EVIDENCE_CORRECTED,
    CONTACT_CHANGED,
    PHONE_RELEASED,
    CONTACT_ACCEPTED,
    CONTACT_KEPT,
    STOPPED,
    LEAD_PHONE_DROPPED,
    LEAD_PHONE_RESTORED,
    LEAD_SENT_BY_STAFF,
    DISCARDED,
    FORGOTTEN;

    private static final Set<LandlordPartyHistoryType> OF_THE_DAILY_JOB = EnumSet.of(DISCARDED, FORGOTTEN);
    private static final Set<LandlordPartyHistoryType> OF_A_CHECK =
            EnumSet.of(ACCEPTED, CONTACT_ACCEPTED, CONTACT_KEPT);
    private static final Set<LandlordPartyHistoryType> OF_A_PROOF =
            EnumSet.of(ACCEPTED, ACCEPTANCE_CANCELLED, EVIDENCE_CORRECTED);
    private static final Set<LandlordPartyHistoryType> OF_A_MANAGERS_DECISION =
            EnumSet.of(ACCEPTANCE_CANCELLED, PHONE_RELEASED, LEAD_PHONE_RESTORED, LEAD_SENT_BY_STAFF);

    /** False for what the daily job writes too: it has neither a user nor a lead. */
    public boolean needsActorAndLead() {
        return !OF_THE_DAILY_JOB.contains(this);
    }

    public boolean needsCheck() {
        return OF_A_CHECK.contains(this);
    }

    public boolean needsWithdrawal() {
        return this == STOPPED;
    }

    public boolean needsProof() {
        return OF_A_PROOF.contains(this);
    }

    public boolean needsBasis() {
        return needsCheck() || OF_A_MANAGERS_DECISION.contains(this);
    }
}
