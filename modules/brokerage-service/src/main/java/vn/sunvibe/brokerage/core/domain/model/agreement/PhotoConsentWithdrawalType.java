package vn.sunvibe.brokerage.core.domain.model.agreement;

/**
 * Which photo items the owner withdrew (brokerage-agreement US-7 AC-1, BR-9; E05-S9b spec S9b-D3): the interior and the
 * common areas, the exterior, or both. Stored and exposed.
 */
public enum PhotoConsentWithdrawalType {
    INTERIOR,
    EXTERIOR,
    BOTH
}
