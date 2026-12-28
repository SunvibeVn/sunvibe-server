package vn.sunvibe.property.core.domain.repository;

import vn.sunvibe.property.core.domain.model.property.enums.AssetType;

/**
 * A completed link onto a home, with the place at which its lead was surveyed (property-create intake spec 4.10, SP-2). It is read as
 * values, because a ward may have many. It holds an address and a pin, so it prints its ids only.
 *
 * @param intakeId          the intake that linked
 * @param sourceChecklistId the survey it stands on
 * @param propertyId        the home, which is its result
 * @param wardCode          the ward of that survey
 */
public record LinkedPlaceRow(String intakeId, String leadId, String sourceChecklistId, String propertyId, String wardCode,
                             AssetType assetType, String addressNorm, Double latitudeOrNull, Double longitudeOrNull) {

    @Override
    public String toString() {
        return "LinkedPlaceRow[" + intakeId + " " + propertyId + "]";
    }
}
