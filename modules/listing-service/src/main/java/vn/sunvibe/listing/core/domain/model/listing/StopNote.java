package vn.sunvibe.listing.core.domain.model.listing;

/**
 * The note of a pause, an urgent unpublish or a reinstatement (listing-publish US-8 AC-1, AC-3, AC-4; E06-S8 spec
 * E06S8-D3; plan E06S8-P2): required, and stored by the rule of {@link ReviewNote}, whose home it is (NFC, CR LF and CR
 * as LF, trimmed; 1 to {@value ReviewNote#MAX_CODE_POINTS} code points; no control character but LF and no format
 * character). The note is private staff text (listing BR-2, listing-publish BR-17): no text of this type shows it.
 *
 * @param text the normalized, storable note; never empty
 */
public record StopNote(String text) {

    public StopNote {
        if (text == null || !text.equals(ReviewNote.normalized(text)) || !ReviewNote.storable(text)) {
            throw new IllegalArgumentException("a stop note is stored only in its checked form");
        }
    }

    /** The note of a typed text; a text that normalizes to none, or breaks the stored bounds, is refused. */
    public static StopNote of(String raw) {
        String text = ReviewNote.normalized(raw);
        if (text == null) {
            throw new IllegalArgumentException("a stop note is required");
        }
        if (!ReviewNote.storable(text)) {
            throw new IllegalArgumentException("a stop note breaks its stored bounds");
        }
        return new StopNote(text);
    }

    /**
     * The optional note of an archive (listing-publish E06-S9 spec E06S9-D3): none for no text or a text that normalizes
     * to none, else {@link #of}, so a text that breaks the stored bounds is refused.
     */
    public static StopNote ofOrNull(String rawOrNull) {
        if (ReviewNote.normalized(rawOrNull) == null) {
            return null;
        }
        return of(rawOrNull);
    }

    /** listing BR-2: the note never reaches a log through this text. */
    @Override
    public String toString() {
        return "StopNote[hidden]";
    }
}
