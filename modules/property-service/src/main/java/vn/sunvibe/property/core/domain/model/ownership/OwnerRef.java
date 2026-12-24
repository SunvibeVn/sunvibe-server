package vn.sunvibe.property.core.domain.model.ownership;

import java.util.List;

/**
 * Who owns a home, by type and id (property-create paper-owner spec 4.3). A missing ref means that the owner is not known,
 * and an owner that is not known equals nothing.
 */
public record OwnerRef(OwnerType type, String id) {

    public OwnerRef {
        if (type == null || id == null) {
            throw new IllegalArgumentException("An owner needs a type and an id.");
        }
    }

    public static OwnerRef user(String userId) {
        return new OwnerRef(OwnerType.USER, userId);
    }

    public static OwnerRef party(String partyId) {
        return new OwnerRef(OwnerType.PARTY, partyId);
    }

    public boolean isParty() {
        return type == OwnerType.PARTY;
    }

    /** Whether both sides are known and name one owner. False when either side is not known. */
    public static boolean same(OwnerRef oneOrNull, OwnerRef otherOrNull) {
        return oneOrNull != null && oneOrNull.equals(otherOrNull);
    }

    /**
     * The owner of a home: its user owner; without one, the landlord record that its single OWNER row of today names; else
     * null, the owner is not known.
     *
     * @param ownersToday the owners of the home's OWNER rows valid today, a record once per row
     */
    public static OwnerRef ofProperty(String userOwnerIdOrNull, List<OwnerRef> ownersToday) {
        if (userOwnerIdOrNull != null) {
            return user(userOwnerIdOrNull);
        }
        return ownersToday.size() == 1 && ownersToday.getFirst().isParty() ? ownersToday.getFirst() : null;
    }

    /** The type only: a log line never carries an owner. */
    @Override
    public String toString() {
        return "OwnerRef[" + type + "]";
    }
}
