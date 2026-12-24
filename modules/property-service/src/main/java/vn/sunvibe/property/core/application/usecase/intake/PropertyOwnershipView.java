package vn.sunvibe.property.core.application.usecase.intake;

import java.util.List;

/**
 * The owner data of one property for the brokerage-agreement BR-4 check (E05-S1 S1-D4), as {@link PropertyOwnershipUseCase}
 * publishes it. It holds ids of owners, so its text names the property and the number of holdings only: a log line never
 * carries an owner (brokerage-agreement BR-17).
 *
 * @param propertyId    the property
 * @param ownerIdOrNull the account that owns it; null when no account does
 * @param holdings      every ownership row of the property valid today in Vietnam, any relation and verification, ordered
 *                      by user, record and relation
 * @param ownerOrNull   its owner, an account or a landlord record; null when it is not known
 */
public record PropertyOwnershipView(String propertyId, String ownerIdOrNull, List<Holding> holdings,
                                    PropertyOwnerView ownerOrNull) {

    public PropertyOwnershipView {
        holdings = List.copyOf(holdings);
    }

    @Override
    public String toString() {
        return "PropertyOwnershipView[" + propertyId + ", holdings=" + holdings.size() + "]";
    }

    /**
     * One ownership row valid today, its values as stored.
     *
     * @param userId the account it names; null when it names a landlord record
     * @param owner  whom it names
     */
    public record Holding(String userId, String relationType, String verificationState, PropertyOwnerView owner) {

        @Override
        public String toString() {
            return "Holding[hidden]";
        }
    }
}
