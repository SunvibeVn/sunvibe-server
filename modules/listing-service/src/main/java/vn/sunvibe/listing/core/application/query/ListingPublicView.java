package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.RevisionFeatures;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;

import java.time.LocalDate;

/**
 * Query View - the anonymous answer about a listing (listing-publish E06-S7 spec E06S7-D6; listing-publish BR-14 without
 * photos): the public columns of its publication row, the URL words built from its type, bedrooms and ward
 * (listing-publish E06-S7 spec E06S7-D2(b)), the catalog's province and ward names and ward kind for its codes
 * (listing-detail E07-S1 spec E07S1-D2, a named departure from ADR-012 decision 1), and the date of its latest valid
 * confirmation (KT-3). The names and the kind are null exactly when the codes are.
 * {@code liveOn} is the Vietnam date of the put live (listing BR-6 group 9). {@code surveyVisitedOnOrNull} is KT-1, the
 * Vietnam date of the latest visit with a PASSED checklist among the unit's USABLE intakes, null when none holds
 * (listing-detail E07-S3 spec E07S3-D9). No id, no digest, no state, no reason. {@link #toString()} names no value.
 */
public record ListingPublicView(String code, String transactionType, String propertyTypeOrNull,
                                String provinceCodeOrNull, String wardCodeOrNull, String urlWords,
                                String provinceNameOrNull, String wardNameOrNull, String wardTypeOrNull, int bedrooms,
                                int bathrooms, double areaSqm, RevisionTerms terms, String title, String description,
                                RevisionFeatures features, LocalDate liveOn, LocalDate lastConfirmedOn,
                                LocalDate surveyVisitedOnOrNull) {

    @Override
    public String toString() {
        return "ListingPublicView[hidden]";
    }
}
