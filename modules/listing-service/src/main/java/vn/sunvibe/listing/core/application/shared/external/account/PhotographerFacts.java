package vn.sunvibe.listing.core.application.shared.external.account;

/**
 * A staff account that may be named as a photo's photographer (listing-publish BR-5; E06-S11 spec 5.7): its id and
 * display name only. The name never reaches a log.
 */
public record PhotographerFacts(String userId, String displayName) {

    @Override
    public String toString() {
        return "PhotographerFacts[userId=" + userId + "]";
    }
}
