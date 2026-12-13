package vn.sunvibe.brokerage.core.domain.model.agreement;

/**
 * Which photo item an owner withdrew their public photo permission for (brokerage-agreement US-7 AC-1, BR-9; E05-S9a
 * spec S9a-D3): the inside of the unit, its outside, or both. Stored and exposed.
 */
public enum PhotoConsentWithdrawalType {
    INTERIOR,
    EXTERIOR,
    BOTH
}
