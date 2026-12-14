package vn.sunvibe.brokerage.core.domain.model.agreement;

/**
 * The statement an independent manager makes when activating a version recorded on paper, held by the server with its
 * version (brokerage-agreement US-3, BR-11: the manager looked at the original signed document, compared it with every
 * term of the version and its record, and called the owner on the number held on the lead or the intake; E05-S11 spec
 * S11-D6, section 3.4). The activation records its {@link #VERSION}. The text is a proposal a lawyer reads before any
 * real owner (brief Q-1); a changed text takes a new {@link #VERSION}.
 */
public final class PaperActivationStatement {

    /** The version of the text below, recorded with every activation on the paper basis. */
    public static final String VERSION = "brokerage-activation-2026-12";

    private PaperActivationStatement() {
    }

    /** The statement for one version, naming its number. */
    public static String text(int versionNo) {
        return "I looked at the original signed document Sunvibe holds, not a photo or a copy someone sent me. I compared"
                + " it with every term of version " + versionNo + " and with its record: the number, the date, both"
                + " signatories, the owner's declaration, and the public photo permission with its scope. I called the"
                + " owner on the phone number held on the lead or the intake, not a number written on the document or"
                + " given by someone else, at the time I enter, and the owner confirmed signing this document for this"
                + " unit, with this rent and this photo permission. I told the owner when advertising may start.";
    }
}
