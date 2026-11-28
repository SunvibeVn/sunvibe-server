package vn.sunvibe.listing.core.application.shared.external.brokerage;

/**
 * A listing's (unit, own agreement) pair, as the set form of E05's answer takes it (listing-publish E06-S7c spec
 * E06S7c-D7; ADR-009: {@code java.*} values only).
 */
public record UnitAgreementPair(String unitId, String agreementId) {

    public UnitAgreementPair {
        if (unitId == null || agreementId == null) {
            throw new IllegalArgumentException("a pair holds a unit and an agreement");
        }
    }
}
