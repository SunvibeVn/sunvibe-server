package vn.sunvibe.brokerage.core.application.shared;

/**
 * The agreement switches the commands read at each request (E05-S4 spec S4-D8). A port, so a test varies it at run time.
 */
public interface AgreementSwitches {

    /**
     * brokerage-agreement BR-19: sending a version to its owner is open on this server. Off until the owner closes the
     * legal evidence gap SV-180 for the environment; while off the send answers 409 AGREEMENT_SENDING_NOT_AVAILABLE. With
     * the paper basis (E05-S11) the send locks the version for signing on paper.
     */
    boolean ownerSendingEnabled();

    /**
     * brokerage-agreement BR-10, US-2 AC-2, E-19 (E05-S11 spec S11-D16): the landlord's online answers (the list of their
     * agreements, the confirmation and the rejection) and the activation of a version the landlord confirmed online are
     * open on this server. Closed in every deployed environment, whatever its configuration: open only in the dev, test
     * and lan profiles, where the end-to-end runs still take the online path until the paper UI replaces it.
     */
    boolean ownerOnlineAnswersEnabled();

    /**
     * brokerage-agreement E-16, D9-20 (E05-S9a spec S9a-D12): a version holding a mandatory fee named with an old English
     * prefill name is refused when it is locked for signing and when it is activated (409 AGREEMENT_FEE_NAME_NOT_ALLOWED).
     * On in every deployed environment, whatever its configuration: off only where the dev, test or lan profiles alone
     * turn it off, which the dev profile does until the UI's end-to-end run writes Vietnamese fee names.
     */
    boolean feeNameCheckEnabled();
}
