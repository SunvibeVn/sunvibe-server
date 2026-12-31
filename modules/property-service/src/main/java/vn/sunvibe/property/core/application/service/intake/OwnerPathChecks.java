package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.exception.IntakeError;
import vn.sunvibe.property.core.application.exception.IntakeRefusedException;
import vn.sunvibe.property.core.application.shared.PaperPathSwitch;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerPath;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.OwnerPathPolicy;
import vn.sunvibe.property.core.domain.policy.intake.OwnerPathPolicy.PathFacts;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.util.Optional;

/**
 * Which path a lead's intake is on (property-create paper-owner spec 4.8), and the refusal of a command of the other one. The
 * facts are those of the state the caller read, so a command that read it under its locks decides on them.
 */
@Component
@RequiredArgsConstructor
class OwnerPathChecks {

    private final PaperPathSwitch paperPath;
    private final OwnerProofDomainRepository proofs;
    private final InventoryReadRepository inventory;
    private final IntakeOwners owners;

    /**
     * @param pathOrNull    null when the owner that decides is not known: then neither path is open
     * @param takesEvidence the path is open for evidence on paper
     */
    record Reading(OwnerPath pathOrNull, boolean takesEvidence) {
    }

    /** Both from one reading of the facts. */
    Reading read(IntakeState state) {
        PathFacts facts = facts(state);
        return new Reading(OwnerPathPolicy.of(facts).orElse(null), OwnerPathPolicy.takesEvidence(facts));
    }

    /** Empty when the owner that decides is not known: then neither path is open. */
    Optional<OwnerPath> of(IntakeState state) {
        return OwnerPathPolicy.of(facts(state));
    }

    /** On paper as if the switch were on: what a landlord on paper may still say does not hang on it (spec 4.7, PL-49). */
    boolean onPaperWhateverTheSwitch(IntakeState state) {
        return OwnerPathPolicy.of(facts(state, true)).orElse(null) == OwnerPath.PAPER;
    }

    /**
     * A result of an account whose home cannot be read at all keeps the answers it had before there was a paper path: a
     * request on it binds nobody (property-create intake spec 4.2). No account ever answers for a result on paper.
     */
    void requireAccount(IntakeState state) {
        OwnerPath path = of(state).orElse(null);
        if (path != OwnerPath.ACCOUNT && (path != null || homeOfResultExists(state) || resultOnPaper(state))) {
            throw new IntakeRefusedException(IntakeError.OWNER_PATH_CLOSED);
        }
    }

    /** For a checker on a lead without evidence: evidence that exists is checked whatever the path is by now. */
    void requirePaper(IntakeState state) {
        if (of(state).orElse(null) != OwnerPath.PAPER) {
            throw new IntakeRefusedException(IntakeError.OWNER_PATH_CLOSED);
        }
    }

    void requireTakesEvidence(IntakeState state) {
        if (!OwnerPathPolicy.takesEvidence(facts(state))) {
            throw new IntakeRefusedException(IntakeError.OWNER_PATH_CLOSED);
        }
    }

    /** The landlord record that owns the home of the lead's latest result; empty without a result, or when a user owns it. */
    Optional<LandlordPartyId> landlordOfResult(IntakeState state) {
        return Optional.ofNullable(state.latestCompletedOrNull()).map(this::ownerOfHome).filter(OwnerRef::isParty)
                .map(owner -> LandlordPartyId.of(owner.id()));
    }

    private PathFacts facts(IntakeState state) {
        return facts(state, paperPath.on());
    }

    private PathFacts facts(IntakeState state, boolean switchOn) {
        InventoryIntake row = state.currentOrNull();
        InventoryIntake result = state.latestCompletedOrNull();
        // An account's proof answers a request of its row, so the request tells of both
        boolean accountWork = state.latestRequestOrNull() != null;
        if (row != null && row.getStatus() == IntakeStatus.COMPLETED) {
            return new PathFacts(true, ownerOfHome(row), false, true, null, accountWork, switchOn);
        }
        return new PathFacts(false, null, row != null && paperOnRow(state, row), result != null,
                result == null ? null : ownerOfHome(result), accountWork, switchOn);
    }

    /** Evidence in force was read with the state. */
    private boolean paperOnRow(IntakeState state, InventoryIntake row) {
        return state.proofOrNull() != null && state.proofOrNull().isPaper() || proofs.paperProofOnRow(row.getId());
    }

    /** Asked only when the owner that decides is not known, so the lead has a result. */
    private boolean homeOfResultExists(IntakeState state) {
        return inventory.property(state.latestCompletedOrNull().getResultPropertyId()).isPresent();
    }

    /** By the proof that the result was completed or restored with; asked as the one above. */
    private boolean resultOnPaper(IntakeState state) {
        return proofs.findById(state.latestCompletedOrNull().getProofId()).filter(OwnerProof::isPaper).isPresent();
    }

    private OwnerRef ownerOfHome(InventoryIntake completed) {
        return owners.ownerOf(inventory.property(completed.getResultPropertyId()).orElse(null));
    }
}
