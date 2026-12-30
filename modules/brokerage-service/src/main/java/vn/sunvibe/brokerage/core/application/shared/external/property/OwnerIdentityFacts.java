package vn.sunvibe.brokerage.core.application.shared.external.property;

/**
 * The landlord of a home, or of one of its ownership rows, as property-service names it (brokerage-agreement BR-4): an
 * account or a landlord record.
 *
 * @param type {@code USER} or {@code PARTY}; any other value is a landlord this module does not know
 * @param id   the id of the account or of the record
 */
public record OwnerIdentityFacts(String type, String id) {

    /** brokerage-agreement BR-17: the type only, never the id. */
    @Override
    public String toString() {
        return "OwnerIdentityFacts[" + type + "]";
    }
}
