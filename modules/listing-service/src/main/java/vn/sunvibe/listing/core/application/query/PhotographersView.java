package vn.sunvibe.listing.core.application.query;

import java.util.List;

/**
 * The active staff a photo may name as its photographer, in the directory's order (listing-publish US-3 AC-2; E06-S11
 * spec 4.6).
 */
public record PhotographersView(List<Item> items) {

    public PhotographersView {
        items = List.copyOf(items);
    }

    /** One staff account: its id and display name, nothing else of it. */
    public record Item(String userId, String displayName) {

        /** The names never reach a log. */
        @Override
        public String toString() {
            return "PhotographersView.Item[userId=" + userId + "]";
        }
    }
}
