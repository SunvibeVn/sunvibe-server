package vn.sunvibe.listing.core.application.query;

import vn.sunvibe.listing.core.domain.model.listing.AgreementReasonGroup;
import vn.sunvibe.listing.core.domain.model.listing.DisplayReason;
import vn.sunvibe.listing.core.domain.model.listing.ListingState;

import java.util.List;
import java.util.Objects;

/**
 * The answer of the code lookup (listing-detail E07-S15b spec section 4.5, E07S15b-D3): a found listing, no match, or
 * an owner request code. The found part is present exactly when the outcome is {@link Outcome#FOUND}. A code no listing
 * holds and a listing outside the caller's scope give the same no-match view.
 */
public record ListingCodeLookupView(Outcome outcome, Found foundOrNull) {

    public ListingCodeLookupView {
        Objects.requireNonNull(outcome, "outcome");
        if ((outcome == Outcome.FOUND) != (foundOrNull != null)) {
            throw new IllegalArgumentException("a found part goes with the FOUND outcome only");
        }
    }

    /** No listing the caller may read holds the code, or the text is no listing code (E07S15b-D3). */
    public static ListingCodeLookupView noMatch() {
        return new ListingCodeLookupView(Outcome.NO_MATCH, null);
    }

    /** The text is an owner request code, which names no listing (E07S15b-D2, D3). */
    public static ListingCodeLookupView ownerRequestCode() {
        return new ListingCodeLookupView(Outcome.OWNER_REQUEST_CODE, null);
    }

    public enum Outcome { FOUND, NO_MATCH, OWNER_REQUEST_CODE }

    /**
     * The found listing (E07S15b-D4 to D6, D9): its state and verdict as the internal list answers them, its place from
     * the publication snapshot or else the unit profile, and its current Sale. {@link #toString()} names no field.
     *
     * @param propertyTypeOrNull  the property type code; null when neither the publication nor the unit profile gives one
     * @param wardNameOrNull      the catalog's ward name; null when the catalog lacks the ward or holds it in another
     *                            province, like the ward type and the province name
     * @param visible             shown publicly now: Published, a publication row and no reason
     * @param conditionsRead      false when a fact of the listing could not be read; then no reason but the state's
     * @param reasons             the reasons that stop its live revision from being shown, in their fixed order
     * @param reasonGroups        E05's reason groups, only when {@code reasons} holds {@code ADVERTISING_RIGHT}
     * @param assignedSaleNameOrNull the current Sale's display name; null without a standing, an assignee or a name
     * @param assignedToViewer    the caller is the current Sale
     */
    public record Found(String listingId, String code, String propertyTypeOrNull, String wardNameOrNull,
                        String wardTypeOrNull, String provinceNameOrNull, ListingState state, boolean visible,
                        boolean conditionsRead, List<DisplayReason> reasons, List<AgreementReasonGroup> reasonGroups,
                        String assignedSaleNameOrNull, boolean assignedToViewer) {

        public Found {
            reasons = List.copyOf(reasons);
            reasonGroups = List.copyOf(reasonGroups);
        }

        @Override
        public String toString() {
            return "Found[hidden]";
        }
    }
}
