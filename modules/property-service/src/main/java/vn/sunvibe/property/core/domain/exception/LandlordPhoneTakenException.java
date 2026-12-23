package vn.sunvibe.property.core.domain.exception;

/**
 * Another landlord record has this phone, in use or pending: an index refused it, because a concurrent command stored
 * it first (property-create paper-owner spec 6.1). The message never holds the number.
 */
public class LandlordPhoneTakenException extends RuntimeException {

    public LandlordPhoneTakenException(Throwable cause) {
        super("Another landlord record has this phone.", cause);
    }
}
