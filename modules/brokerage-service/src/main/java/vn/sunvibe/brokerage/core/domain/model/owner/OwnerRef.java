package vn.sunvibe.brokerage.core.domain.model.owner;

/**
 * The landlord of a home or of an agreement (brokerage-agreement BR-4): an account or a landlord record. The id alone names
 * nobody, because the ids of the two types come from different tables, so landlords are compared with {@link #same} and
 * never by an id.
 */
public record OwnerRef(OwnerType type, String id) {

    /** @throws IllegalArgumentException a missing type, or a missing or blank id; the message holds no value */
    public OwnerRef {
        if (type == null || id == null || id.isBlank()) {
            throw new IllegalArgumentException("A landlord needs its type and its id.");
        }
    }

    /** The landlord with this account. */
    public static OwnerRef user(String userId) {
        return new OwnerRef(OwnerType.USER, userId);
    }

    /** The landlord with this landlord record. */
    public static OwnerRef party(String partyId) {
        return new OwnerRef(OwnerType.PARTY, partyId);
    }

    /**
     * The landlord of these stored or answered values; null when one is missing or the type is none this server knows. An
     * unknown landlord stops a home (fail-closed), so it is never read as an account.
     */
    public static OwnerRef ofCodeOrNull(String typeOrNull, String idOrNull) {
        if (idOrNull == null || idOrNull.isBlank()) {
            return null;
        }
        for (OwnerType type : OwnerType.values()) {
            if (type.name().equals(typeOrNull)) {
                return new OwnerRef(type, idOrNull);
            }
        }
        return null;
    }

    /**
     * Whether both are the same landlord: the same type and the same id. False when either is not known, both included: two
     * unknown landlords are not one.
     */
    public static boolean same(OwnerRef oneOrNull, OwnerRef otherOrNull) {
        return oneOrNull != null && oneOrNull.equals(otherOrNull);
    }

    /** The user id of an account; null for a landlord record. */
    public String userIdOrNull() {
        return type == OwnerType.USER ? id : null;
    }

    /** The id of a landlord record; null for an account. */
    public String partyIdOrNull() {
        return type == OwnerType.PARTY ? id : null;
    }

    /** brokerage-agreement BR-17: the type only, never the id. */
    @Override
    public String toString() {
        return "OwnerRef[" + type + "]";
    }
}
