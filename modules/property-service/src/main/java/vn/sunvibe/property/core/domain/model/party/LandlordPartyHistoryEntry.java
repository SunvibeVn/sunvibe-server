package vn.sunvibe.property.core.domain.model.party;

import java.time.Instant;

/**
 * One thing that happened to a landlord record; entries are only ever added (property-create paper-owner spec 4.2). It
 * holds no name, phone or old value. What the type needs has to be there; a fact it does not need is kept.
 *
 * @param id a Snowflake the caller draws, so entries of one moment keep their order
 * @param leadIdOrNull the lead the command came from; for LEAD_PHONE_DROPPED the lead whose number stopped counting
 * @param proofIdOrNull the proof it was about; for EVIDENCE_CORRECTED the new one
 * @param basisOrNull a manager's note, never logged: {@link #toString} leaves it out
 */
public record LandlordPartyHistoryEntry(Long id, LandlordPartyId partyId, LandlordPartyHistoryType type,
                                        String actorUserIdOrNull, String leadIdOrNull, String proofIdOrNull,
                                        String basisOrNull, ContactCheck checkOrNull,
                                        WithdrawalReport withdrawalOrNull, Instant occurredAt) {

    public LandlordPartyHistoryEntry {
        required(id != null, "History id");
        required(partyId != null, "Landlord party id");
        required(type != null, "Type");
        required(occurredAt != null, "Occurred at");
        required(!type.needsActorAndLead() || hasText(actorUserIdOrNull), "Actor");
        required(!type.needsActorAndLead() || hasText(leadIdOrNull), "Lead id");
        required(!type.needsProof() || hasText(proofIdOrNull), "Proof id");
        required(!type.needsBasis() || hasText(basisOrNull), "Basis");
        required(!type.needsCheck() || checkOrNull != null, "Check");
        required(!type.needsWithdrawal() || withdrawalOrNull != null, "Withdrawal");
    }

    @Override
    public String toString() {
        return "LandlordPartyHistoryEntry[" + id + " " + type + "]";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static void required(boolean present, String name) {
        if (!present) {
            throw new IllegalArgumentException(name + " is required.");
        }
    }
}
