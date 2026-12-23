package vn.sunvibe.listing.core.domain.policy.listing;

import vn.sunvibe.listing.core.domain.model.listing.RevisionContent;
import vn.sunvibe.listing.core.domain.model.listing.RevisionPart;
import vn.sunvibe.listing.core.domain.model.listing.RevisionRule;
import vn.sunvibe.listing.core.domain.model.listing.RevisionTerms;
import vn.sunvibe.listing.core.domain.model.listing.RevisionViolation;
import vn.sunvibe.listing.core.domain.model.photo.DraftPhotos;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * What a revision needs to be submitted for review (listing-publish US-2 AC-4, BR-2, BR-4, E-4; E06-S2 spec E06S2-D7):
 * a title of 15 to 90 characters, a description of 100 to 3,000 characters, a terms snapshot, and title and description
 * passing the machine check. Every violation once, in this order: the title's presence and length, the description's,
 * the terms, then the title's machine rules and the description's, each in {@link RevisionRule} order, then the machine
 * rules of each fee name of the terms snapshot, each name alone in E05's order with its 1-based position (E06-S7 spec
 * E06S7-D10, listing-publish BR-2 with LP-15, E-20; a fee name's length is E05's rule, so none is checked here).
 * Characters are code points. The same list answers a refused submission and the problems of a Draft's read.
 */
public final class RevisionSubmitRules {

    /** listing-publish BR-2: a title of at least 15 characters. */
    public static final int TITLE_MIN = 15;
    /** listing-publish BR-2: a description of at least 100 characters. */
    public static final int DESCRIPTION_MIN = 100;

    private RevisionSubmitRules() {
    }

    public static List<RevisionViolation> violations(RevisionContent content, RevisionTerms termsOrNull) {
        List<RevisionViolation> violations = new ArrayList<>();
        length(violations, RevisionPart.TITLE, content.titleOrNull(), TITLE_MIN, RevisionContent.TITLE_MAX);
        length(violations, RevisionPart.DESCRIPTION, content.descriptionOrNull(), DESCRIPTION_MIN,
                RevisionContent.DESCRIPTION_MAX);
        // listing-publish BR-4: a revision is submitted with the terms snapshot it advertises
        if (termsOrNull == null) {
            violations.add(new RevisionViolation(RevisionPart.TERMS, RevisionRule.REQUIRED));
        }
        machine(violations, RevisionPart.TITLE, content.titleOrNull());
        machine(violations, RevisionPart.DESCRIPTION, content.descriptionOrNull());
        if (termsOrNull != null) {
            List<RevisionTerms.Fee> fees = termsOrNull.fees();
            for (int index = 0; index < fees.size(); index++) {
                int position = index + 1;
                ListingTextRules.broken(fees.get(index).name())
                        .forEach(rule -> violations.add(new RevisionViolation(RevisionPart.FEE_NAME, rule, position)));
            }
        }
        return List.copyOf(violations);
    }

    /**
     * The rules of a revision with its photos (listing-publish US-2 AC-4, BR-2; E06-S11 spec 5.2, E06S11-D17; E06-S13
     * spec 3.3): the violations above, then the missing cover once when photos are live and none of them is it, then once
     * that a live photo is not READY, whatever their number, then each machine rule a received caption breaks, once over
     * all captions, in {@link RevisionRule} order. No entry names a photo; a revision without photos is asked for none.
     */
    public static List<RevisionViolation> violations(RevisionContent content, RevisionTerms termsOrNull,
                                                     DraftPhotos photos) {
        List<RevisionViolation> violations = new ArrayList<>(violations(content, termsOrNull));
        if (photos.liveCount() > 0 && !photos.coverChosen()) {
            violations.add(new RevisionViolation(RevisionPart.PHOTO_COVER, RevisionRule.REQUIRED));
        }
        if (photos.notReadyCount() > 0) {
            violations.add(new RevisionViolation(RevisionPart.PHOTO_FILE, RevisionRule.NOT_READY));
        }
        Set<RevisionRule> broken = EnumSet.noneOf(RevisionRule.class);
        photos.receivedCaptions().forEach(caption -> broken.addAll(ListingTextRules.broken(caption)));
        broken.forEach(rule -> violations.add(new RevisionViolation(RevisionPart.PHOTO_CAPTION, rule)));
        return List.copyOf(violations);
    }

    private static void length(List<RevisionViolation> violations, RevisionPart part, String textOrNull, int minimum,
                               int maximum) {
        if (textOrNull == null) {
            violations.add(new RevisionViolation(part, RevisionRule.REQUIRED));
            return;
        }
        int length = RevisionContent.codePoints(textOrNull);
        if (length < minimum) {
            violations.add(new RevisionViolation(part, RevisionRule.TOO_SHORT));
        } else if (length > maximum) {
            violations.add(new RevisionViolation(part, RevisionRule.TOO_LONG));
        }
    }

    private static void machine(List<RevisionViolation> violations, RevisionPart part, String textOrNull) {
        ListingTextRules.broken(textOrNull).forEach(rule -> violations.add(new RevisionViolation(part, rule)));
    }
}
