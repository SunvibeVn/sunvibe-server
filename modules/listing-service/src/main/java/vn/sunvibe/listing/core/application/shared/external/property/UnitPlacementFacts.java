package vn.sunvibe.listing.core.application.shared.external.property;

/**
 * Where a unit sits (listing-publish E06-S9 spec E06S9-D12, D13): its code, if any, and its property, as property's
 * intake read answers them; the review page's history of the property's other units groups by the property.
 */
public record UnitPlacementFacts(String unitId, String unitCodeOrNull, String propertyId) {
}
