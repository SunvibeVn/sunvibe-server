package vn.sunvibe.property.core.domain.model.party;

import vn.sunvibe.property.core.domain.model.shared.ValueObject;

/**
 * The id of a landlord record: a ULID of 26 characters (ADR-006) that the caller gives, stored as
 * {@code landlord_parties.id}.
 */
public final class LandlordPartyId extends ValueObject<LandlordPartyId> {

    private final String value;

    private LandlordPartyId(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Landlord party id is required.");
        }
        this.value = value;
    }

    public static LandlordPartyId of(String value) {
        return new LandlordPartyId(value);
    }

    public String getValue() {
        return value;
    }

    @Override
    protected boolean equalsCore(LandlordPartyId other) {
        return value.equals(other.value);
    }

    @Override
    protected int hashCodeCore() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return value;
    }
}
