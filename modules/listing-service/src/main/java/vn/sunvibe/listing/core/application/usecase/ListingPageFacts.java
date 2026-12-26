package vn.sunvibe.listing.core.application.usecase;

/**
 * Use Case Record - whether the web app may show a listing's page now (listing-detail E07-S4 spec E07S4-D3): shown; hidden
 * after being live, with the URL words of its last address, which may be empty; or hidden and never live, so no page of it
 * was ever valid. {@link #toString()} names no value.
 *
 * @param shown                the public read answers the listing at this read
 * @param hiddenUrlWordsOrNull the words of a hidden listing that was live, else null
 */
public record ListingPageFacts(boolean shown, String hiddenUrlWordsOrNull) {

    private static final ListingPageFacts SHOWN = new ListingPageFacts(true, null);
    private static final ListingPageFacts NEVER_LIVE = new ListingPageFacts(false, null);

    public ListingPageFacts {
        if (shown && hiddenUrlWordsOrNull != null) {
            throw new IllegalArgumentException("a shown listing carries no words of a hidden one");
        }
    }

    public static ListingPageFacts shownNow() {
        return SHOWN;
    }

    public static ListingPageFacts hiddenOnceLive(String urlWords) {
        if (urlWords == null) {
            throw new IllegalArgumentException("a listing that was live has an address, its words possibly empty");
        }
        return new ListingPageFacts(false, urlWords);
    }

    public static ListingPageFacts neverLive() {
        return NEVER_LIVE;
    }

    public boolean hiddenOnceLive() {
        return hiddenUrlWordsOrNull != null;
    }

    @Override
    public String toString() {
        return "ListingPageFacts[hidden]";
    }
}
