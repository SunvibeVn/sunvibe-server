package vn.sunvibe.property.core.application.usecase.intake;

/**
 * The owner of a home, or of one ownership row: an account or a landlord record (property-create paper-owner spec 7.5).
 *
 * @param type {@code USER} or {@code PARTY}
 * @param id   the id of the account or of the record
 */
public record PropertyOwnerView(String type, String id) {

    public static PropertyOwnerView user(String id) {
        return new PropertyOwnerView("USER", id);
    }

    public static PropertyOwnerView party(String id) {
        return new PropertyOwnerView("PARTY", id);
    }

    /** The type only: a log line never carries an owner (brokerage-agreement BR-17). */
    @Override
    public String toString() {
        return "PropertyOwnerView[" + type + "]";
    }
}
