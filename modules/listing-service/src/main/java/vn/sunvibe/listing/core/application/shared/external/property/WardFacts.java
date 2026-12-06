package vn.sunvibe.listing.core.application.shared.external.property;

/**
 * A ward of property's catalog as the anonymous detail answer uses it (listing-detail E07-S1 spec E07S1-D2, D16): its
 * code, its name without the kind word, its kind ({@code WARD}, {@code COMMUNE} or {@code SPECIAL_ZONE}), and its
 * province's code and name. Public reference data only; {@code java.*} values.
 */
public record WardFacts(String wardCode, String wardName, String wardType, String provinceCode, String provinceName) {
}
