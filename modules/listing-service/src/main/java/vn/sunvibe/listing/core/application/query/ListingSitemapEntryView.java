package vn.sunvibe.listing.core.application.query;

import java.time.Instant;

/**
 * Query View - one shown listing of the sitemap feed (listing-detail E07-S4 spec 4.1): its code and URL words, the time
 * its public data last changed (E07S4-D7), and its place codes, null together for a listing published without a place. No
 * id, title or price (listing-detail BR-15). {@link #toString()} names no value.
 */
public record ListingSitemapEntryView(String code, String urlWords, Instant lastChangedAt, String provinceCodeOrNull,
                                      String wardCodeOrNull) {

    @Override
    public String toString() {
        return "ListingSitemapEntryView[hidden]";
    }
}
