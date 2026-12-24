package vn.sunvibe.property.core.domain.policy.intake;

import vn.sunvibe.property.core.domain.model.intake.OwnerPath;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;

import java.util.Optional;

/** Which path an intake is on, and whether it takes evidence on paper (property-create paper-owner spec 4.8; BR-31, E-28). */
public final class OwnerPathPolicy {

    private OwnerPathPolicy() {
    }

    /**
     * What decides the path of the current row; without one, only the result and the switch count. For a completed row only
     * its own home counts, and the other facts are not looked at.
     *
     * @param completedRow      the current row is completed
     * @param homeOwnerOrNull   the owner of the home of a completed row; null when it is not known
     * @param paperProofOnRow   the row has evidence on paper, in any state
     * @param leadHasResult     the lead has a completed result
     * @param resultOwnerOrNull the owner of the home of the lead's latest result; null when it is not known
     * @param accountWorkOnRow  the row has an account's request or proof, in any state
     * @param switchOn          the paper path is on
     */
    public record PathFacts(boolean completedRow, OwnerRef homeOwnerOrNull, boolean paperProofOnRow, boolean leadHasResult,
                            OwnerRef resultOwnerOrNull, boolean accountWorkOnRow, boolean switchOn) {
    }

    /** A completed row follows the owner of its home; else the first line that matches. Empty: that owner is not known. */
    public static Optional<OwnerPath> of(PathFacts facts) {
        if (facts.completedRow()) {
            return ofOwner(facts.homeOwnerOrNull());
        }
        if (facts.paperProofOnRow()) {
            return Optional.of(OwnerPath.PAPER);
        }
        if (facts.leadHasResult()) {
            return ofOwner(facts.resultOwnerOrNull());
        }
        if (facts.accountWorkOnRow()) {
            return Optional.of(OwnerPath.ACCOUNT);
        }
        return Optional.of(facts.switchOn() ? OwnerPath.PAPER : OwnerPath.ACCOUNT);
    }

    /**
     * While the switch is on: on the paper path, and on an account path that only the row's own account work made. That one
     * moves to paper, one way.
     */
    public static boolean takesEvidence(PathFacts facts) {
        boolean ownAccountWork = !facts.completedRow() && !facts.leadHasResult() && facts.accountWorkOnRow();
        return facts.switchOn()
                && (ownAccountWork || of(facts).filter(path -> path == OwnerPath.PAPER).isPresent());
    }

    private static Optional<OwnerPath> ofOwner(OwnerRef ownerOrNull) {
        return Optional.ofNullable(ownerOrNull).map(owner -> owner.isParty() ? OwnerPath.PAPER : OwnerPath.ACCOUNT);
    }
}
