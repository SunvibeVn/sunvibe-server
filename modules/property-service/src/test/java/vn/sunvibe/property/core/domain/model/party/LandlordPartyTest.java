package vn.sunvibe.property.core.domain.model.party;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * The record of a landlord without an account (property-create paper-owner spec 4.2): what a new one starts with, what
 * every one needs, and that it prints nothing but its id.
 */
class LandlordPartyTest {

    private static final LandlordPartyId ID = LandlordPartyId.of("01PARTY0000000000000000001");
    private static final String NAME = "Landlord One";
    private static final String PHONE = "+84900000001";
    private static final String CREATOR = "01SALE00000000000000000001";
    private static final Instant NOW = Instant.parse("2026-12-23T02:00:00Z");

    @Test
    void create_validValues_isActiveAndNotVerified() {
        LandlordParty party = LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW);

        assertEquals(ID, party.getId());
        assertEquals(NAME, party.getFullName());
        assertEquals(PHONE, party.getPhone());
        assertEquals(LandlordPartyState.ACTIVE, party.getState());
        assertEquals(0, party.getStops());
        assertEquals(0L, party.getVersion());
        assertNull(party.getCheckedAt());
        assertNull(party.getRecheckSince());
        assertNull(party.getPendingName());
        assertNull(party.getPendingPhone());
        assertNull(party.getPendingNameByUserId());
        assertNull(party.getPendingPhoneByUserId());
        assertNull(party.getDiscardedAt());
        assertNull(party.getForgottenAt());
        assertEquals(CREATOR, party.getCreatedByUserId());
        assertEquals(CREATOR, party.getNameByUserId());
        assertEquals(CREATOR, party.getPhoneByUserId());
        assertEquals(NOW, party.getCreatedAt());
        assertEquals(NOW, party.getUpdatedAt());
    }

    @Test
    void create_missingValue_throws() {
        refused("Landlord party id", () -> LandlordParty.create(null, NAME, PHONE, CREATOR, NOW));
        for (String missing : new String[] {null, " "}) {
            refused("Full name", () -> LandlordParty.create(ID, missing, PHONE, CREATOR, NOW));
            refused("Phone", () -> LandlordParty.create(ID, NAME, missing, CREATOR, NOW));
            refused("Creator", () -> LandlordParty.create(ID, NAME, PHONE, missing, NOW));
        }
        refused("Created at", () -> LandlordParty.create(ID, NAME, PHONE, CREATOR, null));
    }

    @Test
    void load_missingRequiredValue_throws() {
        refused("Landlord party id", () -> stored(null, LandlordPartyState.ACTIVE, CREATOR, NOW, NOW));
        refused("State", () -> stored(ID, null, CREATOR, NOW, NOW));
        refused("Creator", () -> stored(ID, LandlordPartyState.ACTIVE, null, NOW, NOW));
        refused("Creator", () -> stored(ID, LandlordPartyState.ACTIVE, " ", NOW, NOW));
        refused("Created at", () -> stored(ID, LandlordPartyState.ACTIVE, CREATOR, null, NOW));
        refused("Updated at", () -> stored(ID, LandlordPartyState.ACTIVE, CREATOR, NOW, null));
    }

    /** Thirty days after a discard the name, the phone and who typed them are gone, and the row still reads. */
    @Test
    void load_forgottenRecord_isAccepted() {
        Instant discarded = NOW.plusSeconds(60);
        Instant forgotten = NOW.plusSeconds(120);

        LandlordParty party = LandlordParty.load(ID, null, null, LandlordPartyState.ACTIVE, 0, null, null, null, null,
                CREATOR, null, null, null, null, discarded, forgotten, 2L, NOW, forgotten);

        assertNull(party.getFullName());
        assertNull(party.getPhone());
        assertNull(party.getNameByUserId());
        assertNull(party.getPhoneByUserId());
        assertEquals(discarded, party.getDiscardedAt());
        assertEquals(forgotten, party.getForgottenAt());
    }

    // ==================== before anybody verified it ====================

    private static final String COLLEAGUE = "01SALE00000000000000000002";
    private static final Instant LATER = NOW.plusSeconds(600);

    /** Who typed a value may not check it, so a colleague who sends the other value again takes nothing over (spec 4.2, 5.2). */
    @Test
    void corrected_onlyTheChangedValueMovesItsTyper() {
        LandlordParty party = LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW);

        LandlordParty name = party.corrected("Landlord Two", PHONE, COLLEAGUE, LATER);
        assertEquals("Landlord Two", name.getFullName());
        assertEquals(COLLEAGUE, name.getNameByUserId());
        assertEquals(PHONE, name.getPhone());
        assertEquals(CREATOR, name.getPhoneByUserId());

        LandlordParty phone = party.corrected(NAME, "+84900000002", COLLEAGUE, LATER);
        assertEquals(NAME, phone.getFullName());
        assertEquals(CREATOR, phone.getNameByUserId());
        assertEquals("+84900000002", phone.getPhone());
        assertEquals(COLLEAGUE, phone.getPhoneByUserId());

        for (LandlordParty changed : List.of(name, phone)) {
            assertEquals(ID, changed.getId());
            assertEquals(CREATOR, changed.getCreatedByUserId());
            assertEquals(1L, changed.getVersion());
            assertEquals(NOW, changed.getCreatedAt());
            assertEquals(LATER, changed.getUpdatedAt());
            assertEquals(LandlordPartyState.ACTIVE, changed.getState());
        }
    }

    @Test
    void corrected_nothingChanged_sameVersion() {
        LandlordParty party = LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW);

        assertSame(party, party.corrected(NAME, PHONE, COLLEAGUE, LATER));
    }

    @Test
    void corrected_verifiedOrDiscardedRecord_throws() {
        assertThrows(IllegalStateException.class, () -> inUse(NOW, null).corrected("Landlord Two", PHONE, CREATOR, LATER));
        assertThrows(IllegalStateException.class, () -> inUse(null, NOW).corrected("Landlord Two", PHONE, CREATOR, LATER));
        LandlordParty discarded = LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW).discarded(NOW);
        assertThrows(IllegalStateException.class, () -> discarded.corrected("Landlord Two", PHONE, CREATOR, LATER));
    }

    @Test
    void discarded_verifiedRecord_throws() {
        assertThrows(IllegalStateException.class, () -> inUse(NOW, null).discarded(LATER));
        assertThrows(IllegalStateException.class, () -> inUse(null, NOW).discarded(LATER));
    }

    /** The time of the discard is set once. */
    @Test
    void discarded_again_throws() {
        LandlordParty discarded = LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW).discarded(NOW);

        assertThrows(IllegalStateException.class, () -> discarded.discarded(LATER));
    }

    /** Its phone is free for another record from then on; name and phone are erased later (BR-23). */
    @Test
    void discarded_keepsNameAndPhone() {
        LandlordParty discarded = LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW).discarded(LATER);

        assertEquals(LATER, discarded.getDiscardedAt());
        assertEquals(NAME, discarded.getFullName());
        assertEquals(PHONE, discarded.getPhone());
        assertEquals(CREATOR, discarded.getNameByUserId());
        assertEquals(CREATOR, discarded.getPhoneByUserId());
        assertEquals(1L, discarded.getVersion());
        assertEquals(LATER, discarded.getUpdatedAt());
        assertNull(discarded.getForgottenAt());
    }

    /** Both contacts and who typed them; the rest says what the record was (BR-23). */
    @Test
    void forgotten_discardedRecord_erasesEveryValue() {
        LandlordParty stored = LandlordParty.load(ID, NAME, PHONE, LandlordPartyState.STOPPED, 2, null, null, "Landlord Two",
                "+84900000002", CREATOR, COLLEAGUE, MANAGER, CREATOR, CREATOR, NOW, null, 5L, NOW, NOW);

        LandlordParty forgotten = stored.forgotten(LATER);

        assertEquals(List.of(), Stream.of(forgotten.getFullName(), forgotten.getPhone(), forgotten.getPendingName(),
                forgotten.getPendingPhone(), forgotten.getPendingNameByUserId(), forgotten.getPendingPhoneByUserId())
                .filter(Objects::nonNull).toList());
        assertEquals(COLLEAGUE, forgotten.getNameByUserId());
        assertEquals(MANAGER, forgotten.getPhoneByUserId());
        assertEquals(LATER, forgotten.getForgottenAt());
        assertEquals(NOW, forgotten.getDiscardedAt());
        assertEquals(LandlordPartyState.STOPPED, forgotten.getState());
        assertEquals(2, forgotten.getStops());
        assertEquals(CREATOR, forgotten.getCreatedByUserId());
        assertEquals(6L, forgotten.getVersion());
        assertEquals(LATER, forgotten.getUpdatedAt());
    }

    @Test
    void forgotten_recordThatIsNotDiscarded_throws() {
        assertThrows(IllegalStateException.class, () -> LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW).forgotten(LATER));
        assertThrows(IllegalStateException.class, () -> inUse(NOW, null).forgotten(LATER));
    }

    // ==================== once somebody verified it (property-create paper-owner spec 4.4) ====================

    /** Two Sales typed two names for one number: the paper that was checked first names the record (BR-23). */
    @Test
    void verified_unusedRecord_takesTheEvidencesName() {
        LandlordParty party = LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW);

        LandlordParty verified = party.verified("Landlord Two", COLLEAGUE, false, LATER);

        assertEquals("Landlord Two", verified.getFullName());
        assertEquals(COLLEAGUE, verified.getNameByUserId());
        assertEquals(LATER, verified.getCheckedAt());
        assertEquals(PHONE, verified.getPhone());
        assertEquals(CREATOR, verified.getPhoneByUserId());
        assertEquals(CREATOR, verified.getCreatedByUserId());
        assertEquals(1L, verified.getVersion());
        assertEquals(LATER, verified.getUpdatedAt());
        LandlordParty sameName = party.verified(NAME, COLLEAGUE, false, LATER);
        assertEquals(CREATOR, sameName.getNameByUserId(), "who typed a value changes only with that value");
        assertEquals(LATER, sameName.getCheckedAt());
    }

    /** What a later Sale typed names nobody anew; a contact that was verified no more is verified again. */
    @Test
    void verified_usedRecord_keepsItsName() {
        LandlordParty verified = inUse(null, null).verified("Landlord Two", COLLEAGUE, true, LATER);

        assertEquals(NAME, verified.getFullName());
        assertEquals(CREATOR, verified.getNameByUserId());
        assertEquals(LATER, verified.getCheckedAt());
        assertEquals(3L, verified.getVersion());
    }

    /** One call may serve two homes: the second acceptance must not fail for a version that nobody changed. */
    @Test
    void verified_nothingChanged_sameVersion() {
        LandlordParty party = inUse(NOW, null);

        assertSame(party, party.verified("Landlord Two", COLLEAGUE, true, LATER));
    }

    @Test
    void verified_duringRecheckOrDiscarded_throws() {
        assertThrows(IllegalStateException.class, () -> inUse(NOW, NOW).verified(NAME, CREATOR, true, LATER));
        LandlordParty discarded = LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW).discarded(NOW);
        assertThrows(IllegalStateException.class, () -> discarded.verified(NAME, CREATOR, false, LATER));
    }

    @Test
    void verificationReadAgain_none_clears() {
        LandlordParty cleared = inUse(NOW, null).verificationReadAgain(null, true, LATER);

        assertNull(cleared.getCheckedAt());
        assertEquals(3L, cleared.getVersion());
        assertEquals(LATER, cleared.getUpdatedAt());
        assertEquals(NAME, cleared.getFullName());
        assertEquals(PHONE, cleared.getPhone());
        assertEquals(CREATOR, cleared.getNameByUserId());
    }

    @Test
    void verificationReadAgain_anotherOrTheSame() {
        LandlordParty party = inUse(NOW, null);

        assertEquals(NOW.plusSeconds(5), party.verificationReadAgain(NOW.plusSeconds(5), true, LATER).getCheckedAt());
        assertSame(party, party.verificationReadAgain(NOW, true, LATER));
    }

    /** Each outcome of a recheck needs the mark; a new contact a value that waits, and either one a phone afterwards. */
    @Test
    void canBeRechecked_perOutcome() {
        LandlordParty unmarked = inUse(NOW, null);
        LandlordParty renamed = unmarked.contactChanged("Landlord Two", null, COLLEAGUE, NOW);
        LandlordParty takenBack = renamed.contactChanged(unmarked.getFullName(), null, COLLEAGUE, NOW);
        LandlordParty released = unmarked.released(NOW);
        LandlordParty releasedAndRenamed = released.contactChanged("Landlord Two", null, COLLEAGUE, NOW);
        LandlordParty newPhone = released.contactChanged(null, "+84900000002", COLLEAGUE, NOW);

        assertEquals(Set.of(), possible(unmarked));
        assertEquals(Set.of(ContactCheckOutcome.values()), possible(renamed));
        assertEquals(Set.of(ContactCheckOutcome.CHECKED_CONTACT, ContactCheckOutcome.STAFF_SENT_LEAD), possible(takenBack));
        assertEquals(Set.of(ContactCheckOutcome.STAFF_SENT_LEAD), possible(released));
        assertEquals(Set.of(ContactCheckOutcome.STAFF_SENT_LEAD), possible(releasedAndRenamed));
        assertEquals(Set.of(ContactCheckOutcome.NEW_CONTACT, ContactCheckOutcome.STAFF_SENT_LEAD), possible(newPhone));
    }

    private static Set<ContactCheckOutcome> possible(LandlordParty party) {
        return Stream.of(ContactCheckOutcome.values()).filter(party::canBeRechecked).collect(Collectors.toSet());
    }

    /** Nobody uses it, so no recheck of it is due any more. */
    @Test
    void verificationReadAgain_noLongerUsed_dropsTheMark() {
        LandlordParty released = inUse(NOW, null).released(NOW);

        LandlordParty unused = released.verificationReadAgain(null, false, LATER);

        assertNull(unused.getRecheckSince());
        assertNull(unused.getPhone());
        assertNull(unused.getCheckedAt());
        assertEquals(released.getVersion() + 1, unused.getVersion());
    }

    /** The next acceptance may rename it, so a checker who read it before must not meet the version they read. */
    @Test
    void verificationReadAgain_noLongerUsed_newVersion() {
        LandlordParty unused = inUse(null, null).verificationReadAgain(null, false, LATER);

        assertNull(unused.getCheckedAt());
        assertEquals(3L, unused.getVersion());
        assertEquals(LATER, unused.getUpdatedAt());
        assertEquals(NAME, unused.getFullName());
    }

    /** Also a second time, because evidence may have been made since the first (property-create paper-owner spec 4.7). */
    @Test
    void stopped_eachTime_movesTheCounter() {
        LandlordParty once = inUse(NOW, NOW).stopped(LATER);
        LandlordParty twice = once.stopped(LATER.plusSeconds(1));

        assertEquals(LandlordPartyState.STOPPED, once.getState());
        assertEquals(1, once.getStops());
        assertEquals(3L, once.getVersion());
        assertEquals(LATER, once.getUpdatedAt());
        assertEquals(NOW, once.getCheckedAt());
        assertEquals(NOW, once.getRecheckSince());
        assertEquals(PHONE, once.getPhone());
        assertEquals(LandlordPartyState.STOPPED, twice.getState());
        assertEquals(2, twice.getStops());
        assertEquals(4L, twice.getVersion());
    }

    @Test
    void stopped_discardedRecord_throws() {
        LandlordParty discarded = inUse(null, null).discarded(LATER);

        assertThrows(IllegalStateException.class, () -> discarded.stopped(LATER));
    }

    @Test
    void stoppedAgain_keepsTheCounter() {
        LandlordParty active = inUse(null, null).stopped(NOW).verified(NAME, CREATOR, true, NOW);
        assertEquals(LandlordPartyState.ACTIVE, active.getState());

        LandlordParty again = active.stoppedAgain(LATER);

        assertEquals(LandlordPartyState.STOPPED, again.getState());
        assertEquals(1, again.getStops());
        assertEquals(active.getVersion() + 1, again.getVersion());
        assertThrows(IllegalStateException.class, () -> inUse(NOW, null).stoppedAgain(LATER));
    }

    // ==================== a manager changes the contact, somebody else checks it (spec 4.6) ====================

    private static final String MANAGER = "01MANAGER0000000000000001";
    private static final String OTHER_NAME = "Landlord Two";
    private static final String OTHER_PHONE = "+84900000002";

    /** What a contact change, a release, a recheck and the end of the last acceptance make of each stored contact. */
    @Test
    void contactOperations_fromEachState() {
        record Case(String from, LandlordParty party, String changedBoth, String released, String newContact, String oldContact,
                    String unused) {
        }
        String refused = "refused";
        List<Case> cases = List.of(
                new Case("active", contact(NAME, PHONE, null, null, null),
                        "One/1 recheck Two/2", "One/- recheck -/-", refused, refused, "One/1 unchecked"),
                new Case("stopped", contact(NAME, PHONE, null, null, null).stopped(NOW),
                        "One/1 stopped recheck Two/2", "One/- stopped recheck -/-", refused, refused, "One/1 stopped unchecked"),
                new Case("recheck, both pending", contact(NAME, PHONE, NOW, OTHER_NAME, OTHER_PHONE),
                        "One/1 recheck Two/2", "One/- recheck -/-", "Two/2", "One/1", "One/1 unchecked"),
                new Case("recheck, a name pending", contact(NAME, PHONE, NOW, OTHER_NAME, null),
                        "One/1 recheck Two/2", "One/- recheck -/-", "Two/1", "One/1", "One/1 unchecked"),
                new Case("recheck, a phone pending", contact(NAME, PHONE, NOW, null, OTHER_PHONE),
                        "One/1 recheck Two/2", "One/- recheck -/-", "One/2", "One/1", "One/1 unchecked"),
                new Case("recheck, nothing pending", contact(NAME, PHONE, NOW, null, null),
                        "One/1 recheck Two/2", "One/- recheck -/-", refused, "One/1", "One/1 unchecked"),
                new Case("no phone, nothing pending", contact(NAME, null, NOW, null, null),
                        "One/- recheck Two/2", refused, refused, refused, "One/- unchecked"),
                new Case("no phone, a name pending", contact(NAME, null, NOW, OTHER_NAME, null),
                        "One/- recheck Two/2", refused, refused, refused, "One/- unchecked"),
                new Case("no phone, a phone pending", contact(NAME, null, NOW, null, OTHER_PHONE),
                        "One/- recheck Two/2", refused, "One/2", refused, "One/- unchecked"),
                new Case("discarded", LandlordParty.create(ID, NAME, PHONE, CREATOR, NOW).discarded(NOW),
                        refused, refused, refused, refused, refused));

        for (Case each : cases) {
            LandlordParty party = each.party();
            assertEquals(each.changedBoth(), after(party, () -> party.contactChanged(OTHER_NAME, OTHER_PHONE, MANAGER, LATER)),
                    each.from() + ": changed");
            assertEquals(each.released(), after(party, () -> party.released(LATER)), each.from() + ": released");
            assertEquals(each.newContact(), after(party, () -> party.rechecked(true, LATER)), each.from() + ": new contact");
            assertEquals(each.oldContact(), after(party, () -> party.rechecked(false, LATER)), each.from() + ": old contact");
            assertEquals(each.unused(), after(party, () -> party.unusedAgain(LATER)), each.from() + ": unused again");
        }
    }

    /** The result as text, and what every operation keeps; {@code refused} when the record does not allow it. */
    private static String after(LandlordParty before, Supplier<LandlordParty> operation) {
        LandlordParty party;
        try {
            party = operation.get();
        } catch (IllegalStateException e) {
            return "refused";
        }
        assertEquals(before.getVersion() + 1, party.getVersion());
        assertEquals(before.getStops(), party.getStops());
        assertEquals(CREATOR, party.getCreatedByUserId());
        assertEquals(before.getCreatedAt(), party.getCreatedAt());
        assertEquals(LATER, party.getUpdatedAt());
        String contact = last(party.getFullName()) + "/" + last(party.getPhone())
                + (party.getState() == LandlordPartyState.STOPPED ? " stopped" : "");
        if (party.getRecheckSince() != null) {
            return contact + " recheck " + last(party.getPendingName()) + "/" + last(party.getPendingPhone());
        }
        assertNull(party.getPendingName());
        assertNull(party.getPendingPhone());
        assertNull(party.getPendingNameByUserId());
        assertNull(party.getPendingPhoneByUserId());
        return party.getCheckedAt() == null ? contact + " unchecked" : contact;
    }

    /** The word or the digit that tells two values of these tests apart. */
    private static String last(String value) {
        return value == null ? "-" : value.startsWith("+") ? value.substring(value.length() - 1) : value.split(" ")[1];
    }

    @Test
    void rechecked_newContact_typersFollow() {
        LandlordParty both = contact(NAME, PHONE, NOW, OTHER_NAME, OTHER_PHONE).rechecked(true, LATER);
        assertEquals(MANAGER, both.getNameByUserId());
        assertEquals(MANAGER, both.getPhoneByUserId());
        assertEquals(LATER, both.getCheckedAt());

        LandlordParty phoneOnly = contact(NAME, PHONE, NOW, null, OTHER_PHONE).rechecked(true, LATER);
        assertEquals(CREATOR, phoneOnly.getNameByUserId());
        assertEquals(MANAGER, phoneOnly.getPhoneByUserId());
    }

    @Test
    void rechecked_oldContact_keepsTypers() {
        LandlordParty kept = contact(NAME, PHONE, NOW, OTHER_NAME, OTHER_PHONE).rechecked(false, LATER);

        assertEquals(CREATOR, kept.getNameByUserId());
        assertEquals(CREATOR, kept.getPhoneByUserId());
        assertEquals(LATER, kept.getCheckedAt());
    }

    /** Evidence that was accepted before the mark may serve a recheck, so a second change does not move its time. */
    @Test
    void contactChanged_twice_markKeepsItsFirstTime() {
        LandlordParty once = contact(NAME, PHONE, null, null, null).contactChanged(OTHER_NAME, null, MANAGER, LATER);
        LandlordParty twice = once.contactChanged(null, OTHER_PHONE, COLLEAGUE, LATER.plusSeconds(60));

        assertEquals(LATER, once.getRecheckSince());
        assertEquals(LATER, twice.getRecheckSince());
        assertEquals(OTHER_NAME, twice.getPendingName(), "a value that is not sent stays as it is");
        assertEquals(MANAGER, twice.getPendingNameByUserId());
        assertEquals(OTHER_PHONE, twice.getPendingPhone());
        assertEquals(COLLEAGUE, twice.getPendingPhoneByUserId());
        assertEquals(LATER, twice.released(LATER.plusSeconds(90)).getRecheckSince());
    }

    /** Who typed a value may not check it, so a colleague who sends a waiting value again does not free its typer (spec 4.2). */
    @Test
    void contactChanged_waitingValueAgain_keepsItsTyper() {
        LandlordParty changed = contact(NAME, PHONE, NOW, OTHER_NAME, null)
                .contactChanged(OTHER_NAME, OTHER_PHONE, COLLEAGUE, LATER);

        assertEquals(MANAGER, changed.getPendingNameByUserId());
        assertEquals(COLLEAGUE, changed.getPendingPhoneByUserId());
    }

    /** Typing the stored value takes the waiting one back; the recheck still follows. */
    @Test
    void contactChanged_backToTheStoredValue_dropsTheWaitingOne() {
        LandlordParty changed = contact(NAME, PHONE, NOW, OTHER_NAME, OTHER_PHONE).contactChanged(null, PHONE, COLLEAGUE, LATER);

        assertNull(changed.getPendingPhone());
        assertNull(changed.getPendingPhoneByUserId());
        assertEquals(OTHER_NAME, changed.getPendingName());
        assertEquals(NOW, changed.getRecheckSince());
    }

    /** Compared with what a recheck of the new contact would leave; a value that is not sent changes nothing. */
    @Test
    void differs_eachValue() {
        LandlordParty stored = contact(NAME, PHONE, null, null, null);
        LandlordParty waiting = contact(NAME, PHONE, NOW, OTHER_NAME, OTHER_PHONE);

        assertFalse(stored.differs(NAME, PHONE));
        assertFalse(stored.differs(null, null));
        assertTrue(stored.differs(OTHER_NAME, PHONE));
        assertTrue(stored.differs(null, OTHER_PHONE));
        assertFalse(waiting.differs(OTHER_NAME, OTHER_PHONE));
        assertFalse(waiting.differs(null, OTHER_PHONE));
        assertTrue(waiting.differs(NAME, null));
        assertTrue(waiting.differs(null, PHONE));
        assertTrue(contact(NAME, null, NOW, null, null).differs(null, PHONE));
    }

    /** A verified record; what waits was typed by the manager. */
    private static LandlordParty contact(String name, String phone, Instant recheckSince, String pendingName, String pendingPhone) {
        return LandlordParty.load(ID, name, phone, LandlordPartyState.ACTIVE, 0, NOW, recheckSince, pendingName, pendingPhone,
                CREATOR, CREATOR, phone == null ? null : CREATOR, pendingName == null ? null : MANAGER,
                pendingPhone == null ? null : MANAGER, null, null, 2L, NOW, NOW);
    }

    private static LandlordParty inUse(Instant checkedAt, Instant recheckSince) {
        return LandlordParty.load(ID, NAME, PHONE, LandlordPartyState.ACTIVE, 0, checkedAt, recheckSince, null, null, CREATOR,
                CREATOR, CREATOR, null, null, null, null, 2L, NOW, NOW);
    }

    @Test
    void toString_showsTheIdOnly() {
        LandlordParty party = LandlordParty.load(ID, NAME, PHONE, LandlordPartyState.ACTIVE, 1, NOW, NOW,
                "Landlord Two", "+84900000002", CREATOR, CREATOR, CREATOR, CREATOR, CREATOR, null, null, 3L, NOW, NOW);

        assertEquals("LandlordParty[" + ID + "]", party.toString());
    }

    private static LandlordParty stored(LandlordPartyId id, LandlordPartyState state, String creator, Instant createdAt,
                                        Instant updatedAt) {
        return LandlordParty.load(id, NAME, PHONE, state, 0, null, null, null, null, creator, CREATOR, CREATOR, null,
                null, null, null, 0L, createdAt, updatedAt);
    }

    private static void refused(String name, Executable call) {
        assertEquals(name + " is required.", assertThrows(IllegalArgumentException.class, call).getMessage());
    }
}
