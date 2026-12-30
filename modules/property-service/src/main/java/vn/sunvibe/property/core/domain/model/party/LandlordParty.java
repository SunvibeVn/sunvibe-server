package vn.sunvibe.property.core.domain.model.party;

import java.time.Instant;
import java.util.Objects;

/**
 * Domain Model - LandlordParty (Aggregate Root)
 * <p>
 * The landlord of a paper-owned property: a person who signs on paper and has no account, so this is no user and holds
 * no identity number (property-create paper-owner spec 4.2; ADR-005). The name and the phone are the contact in use;
 * the pending ones wait for a recheck. Accounts are held by id only; auth-service owns them. It prints only its id.
 */
public final class LandlordParty {

    private final LandlordPartyId id;
    private final String fullName;               // null only once forgotten
    private final String phone;                  // null only once forgotten, or after a release
    private final LandlordPartyState state;
    private final int stops;                     // how often the landlord stopped everything
    private final Instant checkedAt;             // null = the contact in use was never verified
    private final Instant recheckSince;          // null = no recheck is due
    private final String pendingName;
    private final String pendingPhone;
    private final String createdByUserId;
    private final String nameByUserId;           // who typed each value
    private final String phoneByUserId;
    private final String pendingNameByUserId;
    private final String pendingPhoneByUserId;
    private final Instant discardedAt;           // not used, so its phone is free again
    private final Instant forgottenAt;           // name and phone were erased
    private final long version;                  // the optimistic check of a manager's command
    private final Instant createdAt;
    private final Instant updatedAt;

    // Invariants: what the table has as NOT NULL and no more, so that any stored row reads back.
    private LandlordParty(LandlordPartyId id, String fullName, String phone, LandlordPartyState state, int stops,
                          Instant checkedAt, Instant recheckSince, String pendingName, String pendingPhone,
                          String createdByUserId, String nameByUserId, String phoneByUserId, String pendingNameByUserId,
                          String pendingPhoneByUserId, Instant discardedAt, Instant forgottenAt, long version,
                          Instant createdAt, Instant updatedAt) {
        this.id = required(id, "Landlord party id");
        this.fullName = fullName;
        this.phone = phone;
        this.state = required(state, "State");
        this.stops = stops;
        this.checkedAt = checkedAt;
        this.recheckSince = recheckSince;
        this.pendingName = pendingName;
        this.pendingPhone = pendingPhone;
        this.createdByUserId = requiredText(createdByUserId, "Creator");
        this.nameByUserId = nameByUserId;
        this.phoneByUserId = phoneByUserId;
        this.pendingNameByUserId = pendingNameByUserId;
        this.pendingPhoneByUserId = pendingPhoneByUserId;
        this.discardedAt = discardedAt;
        this.forgottenAt = forgottenAt;
        this.version = version;
        this.createdAt = required(createdAt, "Created at");
        this.updatedAt = required(updatedAt, "Updated at");
    }

    // ==================== Factory Methods ====================

    /** A new record: ACTIVE, no stop, not verified, version 0; its creator typed the name and the phone. */
    public static LandlordParty create(LandlordPartyId id, String fullName, String phone, String createdByUserId,
                                       Instant now) {
        return new LandlordParty(id, requiredText(fullName, "Full name"), requiredText(phone, "Phone"),
                LandlordPartyState.ACTIVE, 0, null, null, null, null, createdByUserId, createdByUserId, createdByUserId,
                null, null, null, null, 0L, now, now);
    }

    /**
     * Load from database (reconstruct).
     */
    public static LandlordParty load(LandlordPartyId id, String fullName, String phone, LandlordPartyState state,
                                     int stops, Instant checkedAt, Instant recheckSince, String pendingName,
                                     String pendingPhone, String createdByUserId, String nameByUserId,
                                     String phoneByUserId, String pendingNameByUserId, String pendingPhoneByUserId,
                                     Instant discardedAt, Instant forgottenAt, long version, Instant createdAt,
                                     Instant updatedAt) {
        return new LandlordParty(id, fullName, phone, state, stops, checkedAt, recheckSince, pendingName, pendingPhone,
                createdByUserId, nameByUserId, phoneByUserId, pendingNameByUserId, pendingPhoneByUserId, discardedAt,
                forgottenAt, version, createdAt, updatedAt);
    }

    // ==================== Before anybody verified it ====================

    /**
     * What was typed is replaced in place, so a typing error leaves no second person behind (property-create paper-owner spec
     * 4.5). Who typed a value changes only with that value. The same instance when nothing changes.
     */
    public LandlordParty corrected(String newFullName, String newPhone, String userId, Instant now) {
        requireOpenToChange();
        boolean sameName = Objects.equals(fullName, newFullName);
        boolean samePhone = Objects.equals(phone, newPhone);
        if (sameName && samePhone) {
            return this;
        }
        return new LandlordParty(id, requiredText(newFullName, "Full name"), requiredText(newPhone, "Phone"), state, stops,
                null, null, null, null, createdByUserId, sameName ? nameByUserId : userId, samePhone ? phoneByUserId : userId,
                null, null, null, null, version + 1, createdAt, now);
    }

    /** Nobody uses it, so its phone is free for another record; the name and the phone stay for now (BR-23). */
    public LandlordParty discarded(Instant now) {
        requireOpenToChange();
        return new LandlordParty(id, fullName, phone, state, stops, null, null, null, null, createdByUserId, nameByUserId,
                phoneByUserId, null, null, now, forgottenAt, version + 1, createdAt, now);
    }

    /**
     * Some time after the discard its name and phone are erased (property-create BR-23). That there was a record, what became of
     * it and which staff made it and typed its contact stays: a check of the other lead of a case asks for them (PL-47).
     */
    public LandlordParty forgotten(Instant now) {
        if (discardedAt == null || forgottenAt != null) {
            throw new IllegalStateException("Only a discarded landlord record is forgotten, and once.");
        }
        return new LandlordParty(id, null, null, state, stops, null, null, null, null, createdByUserId, nameByUserId,
                phoneByUserId, null, null, discardedAt, now, version + 1, createdAt, now);
    }

    /**
     * A verified contact is changed by a manager, and a record with one, or with a recheck due, is never discarded. A discarded
     * record stays as it is.
     */
    private void requireOpenToChange() {
        if (checkedAt != null || recheckSince != null) {
            throw new IllegalStateException("The landlord record is in use.");
        }
        requireNotDiscarded();
    }

    // ==================== After a check ====================

    /**
     * Evidence of this record was accepted (property-create paper-owner spec 4.4): the record is ACTIVE, and its contact is
     * verified from now on unless it was before. One that was never used takes the name of that evidence, because the checker
     * compared it with the paper. The same instance when nothing changes, so that one call may serve two homes.
     *
     * @param recordedByUserId who typed the name of the evidence
     * @param usedBefore       evidence of this record counted before this acceptance
     */
    public LandlordParty verified(String evidenceName, String recordedByUserId, boolean usedBefore, Instant now) {
        if (recheckSince != null) {
            throw new IllegalStateException("The landlord record waits for a recheck.");
        }
        requireNotDiscarded();
        boolean sameName = usedBefore || Objects.equals(fullName, evidenceName);
        if (sameName && checkedAt != null && state == LandlordPartyState.ACTIVE) {
            return this;
        }
        return withCheck(sameName ? fullName : requiredText(evidenceName, "Full name"), LandlordPartyState.ACTIVE,
                checkedAt == null ? now : checkedAt, sameName ? nameByUserId : recordedByUserId, now);
    }

    /**
     * After a cancellation the verification is read again from the acceptances that remain (property-create paper-owner spec
     * 4.4). The same instance when it stays and the record is still used. One that no longer is ends as {@link #unusedAgain}: the
     * next acceptance may rename it, so a checker who read it before has to read it again.
     *
     * @param firstCountingCheckOrNull the earliest acceptance that verifies this contact; null when none does
     * @param stillUsed                whether an acceptance that counts names it, also one that verifies nothing
     */
    public LandlordParty verificationReadAgain(Instant firstCountingCheckOrNull, boolean stillUsed, Instant now) {
        if (!stillUsed) {
            return unusedAgain(now);
        }
        return Objects.equals(checkedAt, firstCountingCheckOrNull) ? this
                : withCheck(fullName, state, firstCountingCheckOrNull, nameByUserId, now);
    }

    // ==================== When the landlord stops everything ====================

    /**
     * The landlord stops every home (property-create paper-owner spec 4.7): the counter moves, so whatever was made for this
     * record before now is over. Also for one that is stopped already, because evidence may have been made since.
     */
    public LandlordParty stopped(Instant now) {
        requireNotDiscarded();
        return withStop(stops + 1, now);
    }

    /**
     * The acceptance that ended the last stop was cancelled (spec 4.4): the landlord said nothing new, so the counter stays and
     * evidence made since goes on waiting.
     */
    public LandlordParty stoppedAgain(Instant now) {
        if (stops == 0) {
            throw new IllegalStateException("The landlord never stopped anything.");
        }
        return withStop(stops, now);
    }

    private LandlordParty withStop(int newStops, Instant now) {
        return new LandlordParty(id, fullName, phone, LandlordPartyState.STOPPED, newStops, checkedAt, recheckSince, pendingName,
                pendingPhone, createdByUserId, nameByUserId, phoneByUserId, pendingNameByUserId, pendingPhoneByUserId, discardedAt,
                forgottenAt, version + 1, createdAt, now);
    }

    private LandlordParty withCheck(String newFullName, LandlordPartyState newState, Instant newCheckedAt,
                                    String newNameByUserId, Instant now) {
        return new LandlordParty(id, newFullName, phone, newState, stops, newCheckedAt, recheckSince, pendingName, pendingPhone,
                createdByUserId, newNameByUserId, phoneByUserId, pendingNameByUserId, pendingPhoneByUserId, discardedAt,
                forgottenAt, version + 1, createdAt, now);
    }

    // ==================== When a manager changes a verified contact ====================

    /**
     * A manager types another name or phone (property-create paper-owner spec 4.6): it waits beside the verified one until
     * somebody independent checks it. The stored value, typed again, takes the waiting one back. The mark keeps its first time,
     * and a value that is sent again keeps who typed it.
     *
     * @param nameOrNull  null leaves the name and what waits for it alone
     * @param phoneOrNull as the name
     */
    public LandlordParty contactChanged(String nameOrNull, String phoneOrNull, String userId, Instant now) {
        requireNotDiscarded();
        String newPendingName = waiting(nameOrNull, fullName, pendingName);
        String newPendingPhone = waiting(phoneOrNull, phone, pendingPhone);
        return new LandlordParty(id, fullName, phone, state, stops, checkedAt, markedSince(now), newPendingName, newPendingPhone,
                createdByUserId, nameByUserId, phoneByUserId, typer(newPendingName, pendingName, pendingNameByUserId, userId),
                typer(newPendingPhone, pendingPhone, pendingPhoneByUserId, userId), null, forgottenAt, version + 1, createdAt, now);
    }

    private static String waiting(String typedOrNull, String stored, String waiting) {
        if (typedOrNull == null) {
            return waiting;
        }
        return typedOrNull.equals(stored) ? null : typedOrNull;
    }

    private static String typer(String newValue, String oldValue, String oldTyper, String userId) {
        if (newValue == null) {
            return null;
        }
        return newValue.equals(oldValue) ? oldTyper : userId;
    }

    /**
     * The record gives up its phone (spec 4.6), so that another landlord can have it: nothing of it is kept, and what waited
     * goes with it.
     */
    public LandlordParty released(Instant now) {
        requireNotDiscarded();
        if (phone == null) {
            throw new IllegalStateException("The landlord record has no phone.");
        }
        return new LandlordParty(id, fullName, null, state, stops, checkedAt, markedSince(now), null, null, createdByUserId,
                nameByUserId, null, null, null, null, forgottenAt, version + 1, createdAt, now);
    }

    /**
     * Somebody independent checked the contact (spec 4.6): the mark goes, and the contact is verified from now on. A landlord who
     * stopped everything stays stopped.
     *
     * @param newContact what waits takes the place of the stored values, and brings who typed it; else it is dropped
     */
    public LandlordParty rechecked(boolean newContact, Instant now) {
        requireNotDiscarded();
        if (recheckSince == null) {
            throw new IllegalStateException("No recheck of the landlord record is due.");
        }
        if (newContact && pendingName == null && pendingPhone == null) {
            throw new IllegalStateException("No new contact of the landlord record waits.");
        }
        boolean newName = newContact && pendingName != null;
        boolean newPhone = newContact && pendingPhone != null;
        if (!newPhone && phone == null) {
            throw new IllegalStateException("The landlord record would have no phone.");
        }
        return new LandlordParty(id, newName ? pendingName : fullName, newPhone ? pendingPhone : phone, state, stops, now, null,
                null, null, createdByUserId, newName ? pendingNameByUserId : nameByUserId,
                newPhone ? pendingPhoneByUserId : phoneByUserId, null, null, null, forgottenAt, version + 1, createdAt, now);
    }

    /**
     * The only acceptance was cancelled (spec 4.4): nobody uses the record, so no recheck of it is due and nothing of it is
     * verified. It may have no phone then.
     */
    public LandlordParty unusedAgain(Instant now) {
        requireNotDiscarded();
        return new LandlordParty(id, fullName, phone, state, stops, null, null, null, null, createdByUserId, nameByUserId,
                phoneByUserId, null, null, null, forgottenAt, version + 1, createdAt, now);
    }

    /** Whether a recheck with this outcome finds what it needs (spec 4.6): the mark, a value that waits, a phone afterwards. */
    public boolean canBeRechecked(ContactCheckOutcome outcome) {
        return recheckSince != null && switch (outcome) {
            case NEW_CONTACT -> pendingPhone != null || pendingName != null && phone != null;
            case CHECKED_CONTACT -> phone != null;
            case STAFF_SENT_LEAD -> true;
        };
    }

    /** Whether these values change what a recheck of the new contact would leave; null says nothing about a value. */
    public boolean differs(String nameOrNull, String phoneOrNull) {
        return nameOrNull != null && !nameOrNull.equals(pendingName == null ? fullName : pendingName)
                || phoneOrNull != null && !phoneOrNull.equals(pendingPhone == null ? phone : pendingPhone);
    }

    private Instant markedSince(Instant now) {
        return recheckSince == null ? now : recheckSince;
    }

    private void requireNotDiscarded() {
        if (discardedAt != null) {
            throw new IllegalStateException("The landlord record is discarded.");
        }
    }

    // ==================== Getters ====================

    public LandlordPartyId getId() {
        return id;
    }

    public String getFullName() {
        return fullName;
    }

    public String getPhone() {
        return phone;
    }

    public LandlordPartyState getState() {
        return state;
    }

    public int getStops() {
        return stops;
    }

    public Instant getCheckedAt() {
        return checkedAt;
    }

    public Instant getRecheckSince() {
        return recheckSince;
    }

    public String getPendingName() {
        return pendingName;
    }

    public String getPendingPhone() {
        return pendingPhone;
    }

    public String getCreatedByUserId() {
        return createdByUserId;
    }

    public String getNameByUserId() {
        return nameByUserId;
    }

    public String getPhoneByUserId() {
        return phoneByUserId;
    }

    public String getPendingNameByUserId() {
        return pendingNameByUserId;
    }

    public String getPendingPhoneByUserId() {
        return pendingPhoneByUserId;
    }

    public Instant getDiscardedAt() {
        return discardedAt;
    }

    public Instant getForgottenAt() {
        return forgottenAt;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public String toString() {
        return "LandlordParty[" + id + "]";
    }

    private static <T> T required(T value, String name) {
        if (value == null) {
            throw new IllegalArgumentException(name + " is required.");
        }
        return value;
    }

    private static String requiredText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required.");
        }
        return value;
    }
}
