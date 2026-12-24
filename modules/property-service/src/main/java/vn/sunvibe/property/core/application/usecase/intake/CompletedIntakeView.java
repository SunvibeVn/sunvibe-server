package vn.sunvibe.property.core.application.usecase.intake;

import java.util.List;

/**
 * The latest COMPLETED intake of a lead, as {@link CompletedIntakeUseCase} publishes it. Its text shows no owner and no
 * holding: a log line never carries an owner (brokerage-agreement BR-17).
 *
 * @param intakeId      the intake row
 * @param propertyId    its result property
 * @param readiness     its readiness, as {@link InventoryIntakeReadinessUseCase#readiness} computes it
 * @param ownerIdOrNull the account that owns the result property; null when no account does
 * @param holdings      every ownership row of the result property valid today, any relation and verification, ordered
 *                      by user, record and relation
 * @param ownerOrNull   the owner of the result property, an account or a landlord record; null when it is not known
 */
public record CompletedIntakeView(String intakeId, String propertyId, IntakeBlockView.Readiness readiness,
                                  String ownerIdOrNull, List<OwnershipHolding> holdings,
                                  PropertyOwnerView ownerOrNull) {

    public CompletedIntakeView {
        holdings = List.copyOf(holdings);
    }

    @Override
    public String toString() {
        return "CompletedIntakeView[" + intakeId + ", " + propertyId + ", " + readiness.state() + ", holdings="
                + holdings.size() + "]";
    }

    /**
     * One ownership row valid today, its values as stored.
     *
     * @param userId the account it names; null when it names a landlord record
     * @param owner  whom it names
     */
    public record OwnershipHolding(String userId, String relationType, String verificationState,
                                   PropertyOwnerView owner) {

        @Override
        public String toString() {
            return "OwnershipHolding[hidden]";
        }
    }
}
