package vn.sunvibe.property.core.domain.model.party;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * What happened to a landlord record (property-create paper-owner spec 4.2). The needs of each type are written out
 * here and not read from the enum, so that they are compared with the CHECKs of the table's migration.
 */
class LandlordPartyHistoryEntryTest {

    private static final Instant AT = Instant.parse("2026-12-23T02:00:00Z");
    private static final ContactCheck CHECK = new ContactCheck(AT, CheckMethod.CALL, Set.of(CheckNumber.LEAD_PHONE),
            LeadSender.LANDLORD, "v1");
    private static final WithdrawalReport WITHDRAWAL = new WithdrawalReport(LocalDate.of(2026, 12, 22),
            WithdrawalChannel.PHONE_CALL, WithdrawalInformant.LANDLORD);

    private static final List<String> FACTS = List.of("History id", "Landlord party id", "Type", "Occurred at", "Actor",
            "Lead id", "Proof id", "Basis", "Check", "Withdrawal");
    private static final Set<LandlordPartyHistoryType> WITHOUT_ACTOR = EnumSet.of(LandlordPartyHistoryType.DISCARDED,
            LandlordPartyHistoryType.FORGOTTEN);
    private static final Set<LandlordPartyHistoryType> WITH_PROOF = EnumSet.of(LandlordPartyHistoryType.ACCEPTED,
            LandlordPartyHistoryType.ACCEPTANCE_CANCELLED, LandlordPartyHistoryType.EVIDENCE_CORRECTED);
    private static final Set<LandlordPartyHistoryType> WITH_CHECK = EnumSet.of(LandlordPartyHistoryType.ACCEPTED,
            LandlordPartyHistoryType.CONTACT_ACCEPTED, LandlordPartyHistoryType.CONTACT_KEPT);
    private static final Set<LandlordPartyHistoryType> WITH_BASIS = EnumSet.of(LandlordPartyHistoryType.ACCEPTED,
            LandlordPartyHistoryType.CONTACT_ACCEPTED, LandlordPartyHistoryType.CONTACT_KEPT,
            LandlordPartyHistoryType.ACCEPTANCE_CANCELLED, LandlordPartyHistoryType.PHONE_RELEASED,
            LandlordPartyHistoryType.LEAD_PHONE_RESTORED, LandlordPartyHistoryType.LEAD_SENT_BY_STAFF);

    /** Every fact given is accepted for every type; without one, only the types that need it refuse. */
    @ParameterizedTest
    @EnumSource
    void entry_withoutWhatItsTypeNeeds_throws(LandlordPartyHistoryType type) {
        assertDoesNotThrow(() -> entryWithout(type, "nothing"));
        Set<String> needed = needsOf(type);
        for (String fact : FACTS) {
            if (needed.contains(fact)) {
                assertEquals(fact + " is required.", assertThrows(IllegalArgumentException.class,
                        () -> entryWithout(type, fact), fact).getMessage());
            } else {
                assertDoesNotThrow(() -> entryWithout(type, fact), fact);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(names = {"DISCARDED", "FORGOTTEN"})
    void entry_ofTheDailyJob_needsNoActorAndNoLead(LandlordPartyHistoryType type) {
        LandlordPartyHistoryEntry entry = new LandlordPartyHistoryEntry(7L, id(), type, null, null, null, null, null,
                null, AT);

        assertEquals(type, entry.type());
        assertNull(entry.actorUserIdOrNull());
        assertNull(entry.leadIdOrNull());
    }

    /** An id or a basis of spaces is none. */
    @Test
    void entry_blankText_throws() {
        assertThrows(IllegalArgumentException.class, () -> new LandlordPartyHistoryEntry(7L, id(),
                LandlordPartyHistoryType.CREATED, " ", "lead", null, null, null, null, AT));
        assertThrows(IllegalArgumentException.class, () -> new LandlordPartyHistoryEntry(7L, id(),
                LandlordPartyHistoryType.PHONE_RELEASED, "actor", "lead", null, " ", null, null, AT));
    }

    /** A report of a stop needs all three of its facts. */
    @Test
    void withdrawal_missingFact_throws() {
        assertThrows(IllegalArgumentException.class,
                () -> new WithdrawalReport(null, WithdrawalChannel.EMAIL, WithdrawalInformant.LANDLORD));
        assertThrows(IllegalArgumentException.class,
                () -> new WithdrawalReport(LocalDate.of(2026, 12, 22), null, WithdrawalInformant.LANDLORD));
        assertThrows(IllegalArgumentException.class,
                () -> new WithdrawalReport(LocalDate.of(2026, 12, 22), WithdrawalChannel.EMAIL, null));
    }

    @Test
    void toString_showsNoBasis() {
        assertEquals("LandlordPartyHistoryEntry[7 ACCEPTED]",
                entryWithout(LandlordPartyHistoryType.ACCEPTED, "nothing").toString());
    }

    private static Set<String> needsOf(LandlordPartyHistoryType type) {
        Set<String> needed = new HashSet<>(List.of("History id", "Landlord party id", "Type", "Occurred at"));
        if (!WITHOUT_ACTOR.contains(type)) {
            needed.addAll(List.of("Actor", "Lead id"));
        }
        if (WITH_PROOF.contains(type)) {
            needed.add("Proof id");
        }
        if (WITH_BASIS.contains(type)) {
            needed.add("Basis");
        }
        if (WITH_CHECK.contains(type)) {
            needed.add("Check");
        }
        if (type == LandlordPartyHistoryType.STOPPED) {
            needed.add("Withdrawal");
        }
        return needed;
    }

    private static LandlordPartyHistoryEntry entryWithout(LandlordPartyHistoryType type, String fact) {
        return new LandlordPartyHistoryEntry(unless(fact, "History id", 7L), unless(fact, "Landlord party id", id()),
                unless(fact, "Type", type), unless(fact, "Actor", "actor"), unless(fact, "Lead id", "lead"),
                unless(fact, "Proof id", "proof"), unless(fact, "Basis", "Called back"), unless(fact, "Check", CHECK),
                unless(fact, "Withdrawal", WITHDRAWAL), unless(fact, "Occurred at", AT));
    }

    private static <T> T unless(String left, String fact, T value) {
        return fact.equals(left) ? null : value;
    }

    private static LandlordPartyId id() {
        return LandlordPartyId.of("01PARTY0000000000000000001");
    }
}
