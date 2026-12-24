package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;

import java.time.LocalDate;

/**
 * Query View - one card of the public list (listing-search E07-S13 spec E07S13-D6): the code and URL words of a shown
 * listing, its type, the catalog's province and ward names and ward kind (null exactly when its publication records no
 * ward), its rooms and area, the published terms, the title, the date of its latest valid confirmation, and the three
 * living conditions of the live version (E07-S9 spec E07S9-D5): the landlord does not live there, the hours are free, pets
 * are allowed. A condition is false when the version says no and when it says nothing. No place code, no id, no state.
 * {@link #toString()} names no value.
 */
public record ListingPublicCardView(String code, String urlWords, String propertyTypeOrNull, String provinceNameOrNull,
                                    String wardNameOrNull, String wardTypeOrNull, int bedrooms, int bathrooms,
                                    double areaSqm, RevisionTerms terms, String title, LocalDate lastConfirmedOn,
                                    boolean noSharedLandlord, boolean flexibleHours, boolean petsAllowed) {

    @Override
    public String toString() {
        return "ListingPublicCardView[hidden]";
    }
}
