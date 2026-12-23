package vn.sunvibe.listing.core.application.service;

import vn.sunvibe.listing.core.domain.model.listing.ListingCode;

/**
 * Reads the text staff type or paste into the code lookup as one listing code, or none (listing-detail BR-16, US-12
 * AC-1, E-25; E07-S15b spec section 4.1, E07S15b-D2, D25). A text holding {@code /} is a link, read by the code at the
 * end of its last segment; any other text loses its white space and dashes and is a code of the alphabet, with or
 * without {@code TD}, or an owner request code ({@code SV}). Exact match only: but for the case of a to z, no character
 * is mapped to another, so a misread code finds nothing or another listing. Pure and stateless; it logs nothing.
 */
final class ListingCodeNormalizer {

    /** What the text reads as; {@code codeOrNull} is a well-formed listing code exactly when the kind is LISTING_CODE. */
    record Normalized(Kind kind, String codeOrNull) {
    }

    /** A discriminator used only in code. */
    enum Kind { LISTING_CODE, OWNER_REQUEST_CODE, MALFORMED }

    /** The code's characters after {@code TD}: two groups of four. */
    private static final int CODE_CHARACTERS = 8;
    /** {@code TD-XXXX-XXXX}. */
    private static final int CODE_LENGTH = 12;
    private static final String LISTING_PREFIX = "TD";
    private static final String OWNER_REQUEST_PREFIX = "SV";
    private static final Normalized MALFORMED = new Normalized(Kind.MALFORMED, null);
    private static final Normalized OWNER_REQUEST = new Normalized(Kind.OWNER_REQUEST_CODE, null);

    private ListingCodeNormalizer() {
    }

    static Normalized normalize(String text) {
        if (text == null) {
            return MALFORMED;
        }
        String upper = upperAscii(text.strip());
        return upper.indexOf('/') >= 0 ? listingCode(codeOfLink(upper)) : ofText(upper);
    }

    /** Only a to z become capitals: a letter such as the long s, whose capital is an ASCII one, stays and is refused. */
    private static String upperAscii(String text) {
        StringBuilder upper = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            upper.append(c >= 'a' && c <= 'z' ? (char) (c - 'a' + 'A') : c);
        }
        return upper.toString();
    }

    /**
     * A link (ASSUMPTION A3): cut at the first {@code ?} or {@code #}, its last non-empty segment between {@code /} is
     * the code itself or ends in a dash and the code; the host and the other segments are not read.
     */
    private static String codeOfLink(String link) {
        int end = link.length();
        int query = link.indexOf('?');
        int fragment = link.indexOf('#');
        if (query >= 0) {
            end = query;
        }
        if (fragment >= 0 && fragment < end) {
            end = fragment;
        }
        String segment = null;
        for (String part : link.substring(0, end).split("/")) {
            if (!part.isEmpty()) {
                segment = part;
            }
        }
        if (segment == null) {
            return null;
        }
        if (segment.length() == CODE_LENGTH) {
            return segment;
        }
        if (segment.length() > CODE_LENGTH && segment.charAt(segment.length() - CODE_LENGTH - 1) == '-') {
            return segment.substring(segment.length() - CODE_LENGTH);
        }
        return null;
    }

    /**
     * A typed text (ASSUMPTION A2): every white space and dash punctuation character removed, then {@code TD} and eight
     * code characters, or exactly eight, is a listing code; {@code SV} and eight is an owner request code.
     */
    private static Normalized ofText(String text) {
        StringBuilder kept = new StringBuilder(text.length());
        text.codePoints()
                .filter(c -> !Character.isWhitespace(c) && !Character.isSpaceChar(c)
                        && Character.getType(c) != Character.DASH_PUNCTUATION)
                .forEach(kept::appendCodePoint);
        String rest = kept.toString();
        if (rest.length() == CODE_CHARACTERS + 2 && rest.startsWith(LISTING_PREFIX) && ofAlphabet(rest.substring(2))) {
            return listingCode(codeOf(rest.substring(2)));
        }
        if (rest.length() == CODE_CHARACTERS && ofAlphabet(rest)) {
            return listingCode(codeOf(rest));
        }
        if (rest.length() == CODE_CHARACTERS + 2 && rest.startsWith(OWNER_REQUEST_PREFIX)
                && ofAlphabet(rest.substring(2))) {
            return OWNER_REQUEST;
        }
        return MALFORMED;
    }

    /** Only a well-formed code is answered, so only such a code ever reaches a read. */
    private static Normalized listingCode(String codeOrNull) {
        return ListingCode.isWellFormed(codeOrNull) ? new Normalized(Kind.LISTING_CODE, codeOrNull) : MALFORMED;
    }

    private static boolean ofAlphabet(String characters) {
        return characters.chars().allMatch(c -> ListingCode.ALPHABET.indexOf(c) >= 0);
    }

    private static String codeOf(String eight) {
        return LISTING_PREFIX + "-" + eight.substring(0, 4) + "-" + eight.substring(4);
    }
}
