package vn.sunvibe.brokerage.core.domain.model.agreement;

import java.util.Arrays;
import java.util.Optional;

/**
 * Why a manager refused to activate a version (brokerage-agreement US-3 AC-3, BR-11, E-7; E05-S6 spec S6-D4, E05-S11 spec
 * S11-D7): the signed document differs from the version, the owner's side was not signed by the owner who confirmed it,
 * the record differs from the document, or the owner denied signing or named other terms on the call. Not reaching the
 * owner is no reason (E-20). Stored on the version.
 */
public enum ActivationRefusalType {
    DOCUMENT_DIFFERS,
    SIGNER_NOT_OWNER,
    /** The paper record differs from the signed document (E05-S11 spec S11-D7). */
    RECORD_WRONG,
    /** On the call, the owner said they did not sign, or named other terms (E05-S11 spec S11-D7). */
    OWNER_DENIED;

    /** The type of a stored or sent code; empty for any other text. */
    public static Optional<ActivationRefusalType> of(String codeOrNull) {
        return Arrays.stream(values()).filter(type -> type.name().equals(codeOrNull)).findFirst();
    }
}
