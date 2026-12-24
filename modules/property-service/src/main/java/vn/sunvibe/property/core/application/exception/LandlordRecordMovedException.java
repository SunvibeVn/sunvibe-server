package vn.sunvibe.property.core.application.exception;

/**
 * A landlord record changed between the read that chose it and its lock, or another one took the phone meanwhile
 * (property-create paper-owner spec 4.5): the attempt stores nothing and may run once more in a new transaction. The message
 * names no record and no number.
 */
public class LandlordRecordMovedException extends RuntimeException {

    public LandlordRecordMovedException() {
        super("The landlord record changed meanwhile.");
    }
}
