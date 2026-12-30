package vn.sunvibe.brokerage.core.application.shared.external.property;

import java.util.List;

/**
 * The intake basis of a lead: its latest COMPLETED intake, read at one moment.
 *
 * @param intakeId    the intake row
 * @param propertyId  its result property
 * @param state       its readiness state (USABLE, SUSPENDED, ENDED), as property-service names it
 * @param units       the units it maps, in the readiness order
 * @param ownerOrNull the owner of the property, an account or a landlord record; null when property-service knows none
 * @param holdings    every ownership row of the property valid today, any relation and verification
 */
public record IntakeBasisFacts(String intakeId, String propertyId, String state, List<Unit> units,
                               OwnerIdentityFacts ownerOrNull, List<Holding> holdings) {

    public IntakeBasisFacts {
        units = List.copyOf(units);
        holdings = List.copyOf(holdings);
    }

    /** brokerage-agreement BR-17: the text names the property, not its owner or a holding. */
    @Override
    public String toString() {
        return "IntakeBasisFacts[" + intakeId + ", " + propertyId + ", " + state + ", units=" + units.size()
                + ", holdings=" + holdings.size() + "]";
    }

    /**
     * One unit the basis maps.
     *
     * @param unitCodeOrNull its code; null when the unit row is missing
     * @param reasons        the reasons of its readiness, as property-service names them
     */
    public record Unit(String unitId, String unitCodeOrNull, List<String> reasons) {

        public Unit {
            reasons = List.copyOf(reasons);
        }
    }

    /**
     * One ownership row valid today, its values as stored.
     *
     * @param ownerOrNull whom the row names, an account or a landlord record; null when property-service does not say
     */
    public record Holding(OwnerIdentityFacts ownerOrNull, String relation, String verification) {

        /** brokerage-agreement BR-17: whom the row names stays out of the text. */
        @Override
        public String toString() {
            return "Holding[hidden]";
        }
    }
}
