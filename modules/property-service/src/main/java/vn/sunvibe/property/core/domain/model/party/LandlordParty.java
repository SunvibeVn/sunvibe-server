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
     * A verified contact is changed by a manager, and a record with one, or with a recheck due, is never discarded. A discarded
     * record stays as it is.
     */
    private void requireOpenToChange() {
        if (checkedAt != null || recheckSince != null) {
            throw new IllegalStateException("The landlord record is in use.");
        }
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
