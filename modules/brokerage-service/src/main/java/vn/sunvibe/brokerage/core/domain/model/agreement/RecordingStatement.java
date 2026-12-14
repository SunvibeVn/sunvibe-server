package vn.sunvibe.brokerage.core.domain.model.agreement;

/**
 * The statement staff make when recording the signed paper document of a version, held by the server with its version
 * (brokerage-agreement US-2 AC-1, BR-10: staff compared the signed document with every term of the version, the owner
 * signing it is the owner recorded at the intake as one individual, BR-4; E05-S11 spec S11-D3, section 3.2). The record
 * keeps its {@link #VERSION}. The text is a proposal a lawyer reads before any real owner (brief Q-1); a changed text
 * takes a new {@link #VERSION}.
 */
public final class RecordingStatement {

    /** The version of the text below, recorded with every signed paper record. */
    public static final String VERSION = "brokerage-paper-record-2026-12";

    private static final String TERMS = ". Every term matches, including the period, the rent and lease conditions, the"
            + " advertising scope, the public photo permission with its scope, and the name of each fee. The owner's"
            + " signatory on the document is the owner Sunvibe recorded at the intake of this unit, as one individual. The"
            + " document holds the owner's declaration that they have the right to let the unit and to allow Sunvibe to"
            + " advertise it. The document type, number, signing date and both signatories I record are as written on the"
            + " document. I keep no copy of the document here.";

    private RecordingStatement() {
    }

    /** The statement for one version, naming its number and its unit's code ("this unit" without a code). */
    public static String text(int versionNo, String unitCodeOrNull) {
        String unit = unitCodeOrNull == null ? "this unit" : "unit " + unitCodeOrNull;
        return "I compared the signed paper document with version " + versionNo + " of this agreement for " + unit
                + TERMS;
    }
}
