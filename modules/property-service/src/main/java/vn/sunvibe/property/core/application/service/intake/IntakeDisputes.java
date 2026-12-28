package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Reading;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Whether a property is in dispute (property-create intake spec 4.11, property-create BR-19): a candidate in a live OPEN case other than
 * LINK_PLACE, or named, directly or as a COMPLETED winner's result, by a SAME_ASSET decision that holds its waiting intake.
 * The readiness of a result also reads the stored decisions that stop the whole asset (brokerage-agreement BR-3 (a) and
 * (c), SV-215).
 */
@Component
@RequiredArgsConstructor
public class IntakeDisputes {

    private final DuplicateCaseDomainRepository cases;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final IntakeEvaluator evaluator;
    private final CaseOwnerAnswerDomainRepository answers;

    /**
     * A decided pair with a landlord record on a side answers what {@link #ownerDisputed} answers for it, so a landlord comes
     * back while another intake of the same person still waits (property-create paper-owner spec 4.10).
     */
    public boolean disputed(String propertyId) {
        return casesNaming(propertyId).stream().anyMatch(item -> disputes(item, propertyId));
    }

    private boolean disputes(DuplicateCase item, String propertyId) {
        CaseFacts facts = evaluator.caseFacts(item);
        Optional<Boolean> onPaper = !item.decidedAs(CaseOutcome.SAME_ASSET) ? Optional.empty()
                : disputedOnPaper(item, proofsOfWaitingLead(item, intakes::findById, proofs::findByLeadId), this::answersOf,
                facts.propertyOwnerOrNull());
        return onPaper.orElseGet(() -> holds(facts, propertyId));
    }

    /**
     * brokerage-agreement BR-3 (c), E-15 (SV-215): a SAME_ASSET decision that names the property, directly or as a COMPLETED
     * winner's result, showed another owner: its waiting intake has an accepted proof of an owner other than the
     * property's that was in force when the manager ruled or was confirmed after ({@link CasePolicy#showsAnotherOwner}).
     * An OPEN case, the property owner's own proofs and a proof that died before the decision do not count; a proof that
     * counted keeps counting after it dies, until a separate flow exists. A pair with a landlord record on a side also reads
     * what a manager said about the two owners (property-create paper-owner spec 4.10). Read from the stored cases and proofs.
     */
    public boolean ownerDisputed(String propertyId, OwnerRef ownerOrNull) {
        return ownerDisputedOf(casesNaming(propertyId), intakes::findById, proofs::findByLeadId, this::answersOf, ownerOrNull);
    }

    /**
     * brokerage-agreement BR-3 (a), property-create D5-12 and BR-20 (SV-215): a manager ruled that an intake of another lead
     * is a different asset from the property, and that intake was made after a COMPLETED result of the lead on the property,
     * so the result stands on an asset only reconciliation can put right: a newer result does not end the stop. A ruling made
     * before every result of the lead there does not count (SV-414): the lead linked to the property lawfully after it. Read
     * from the stored cases and rows, whatever that lead's status.
     */
    public boolean resultRuledOut(String propertyId, String exceptLeadId) {
        return resultRuledOutOf(cases.findNamingProperty(propertyId), () -> intakes.findCompletedByResult(propertyId),
                intakes::findById, exceptLeadId);
    }

    private List<CaseOwnerAnswer> answersOf(String caseId) {
        return answers.findByCaseIds(List.of(caseId));
    }

    private List<DuplicateCase> casesNaming(String propertyId) {
        return casesNamingOf(cases.findNamingProperty(propertyId), intakes.findCompletedByResult(propertyId),
                cases::findForIntake);
    }

    // ==================== the decisions, fed by loaded rows (E05-S6b, S6b-D6) ====================

    /**
     * The cases that name a property: those naming it as their candidate, then, for each COMPLETED result on it, the cases
     * of that result that it won (the property did not exist when they were decided, so they do not name it).
     *
     * @param casesOfIntake the cases of an intake on either side of a pair
     */
    static List<DuplicateCase> casesNamingOf(List<DuplicateCase> namingProperty, List<InventoryIntake> completedOnProperty,
                                             Function<String, List<DuplicateCase>> casesOfIntake) {
        List<DuplicateCase> found = new ArrayList<>(namingProperty);
        for (InventoryIntake winner : completedOnProperty) {
            casesOfIntake.apply(winner.getId()).stream()
                    .filter(item -> winner.getId().equals(item.getProceedingIntakeId())).forEach(found::add);
        }
        return found;
    }

    /**
     * {@link #ownerDisputed} over the cases that name the property; the waiting intake and its lead's proofs are asked for a
     * decided SAME_ASSET case only, the answers of managers for one of those with a landlord record on a side only.
     */
    static boolean ownerDisputedOf(List<DuplicateCase> casesNaming, Function<String, Optional<InventoryIntake>> intakeById,
                                   Function<String, List<OwnerProof>> proofsOfLead,
                                   Function<String, List<CaseOwnerAnswer>> answersOfCase, OwnerRef ownerOrNull) {
        for (DuplicateCase row : casesNaming) {
            if (!row.decidedAs(CaseOutcome.SAME_ASSET)) {
                continue;
            }
            List<OwnerProof> ofWaitingLead = proofsOfWaitingLead(row, intakeById, proofsOfLead);
            if (disputedOnPaper(row, ofWaitingLead, answersOfCase, ownerOrNull)
                    .orElseGet(() -> CasePolicy.showsAnotherOwner(row, ofWaitingLead, ownerOrNull))) {
                return true;
            }
        }
        return false;
    }

    /** Whether the answers of managers decide what this decided pair says of the home it names (paper-owner spec 4.10). */
    static boolean readByAnswers(DuplicateCase row, List<OwnerProof> ofWaitingLead, OwnerRef ownerOrNull) {
        return CaseOwnerAnswerPolicy.recordOnASide(CaseFacts.ofHome(row, ofWaitingLead, List.of(), ownerOrNull));
    }

    /** What a decided pair with a landlord record on a side says of the home it names; empty where two accounts meet. */
    private static Optional<Boolean> disputedOnPaper(DuplicateCase row, List<OwnerProof> ofWaitingLead,
                                                     Function<String, List<CaseOwnerAnswer>> answersOfCase,
                                                     OwnerRef ownerOrNull) {
        if (!readByAnswers(row, ofWaitingLead, ownerOrNull)) {
            return Optional.empty();
        }
        return Optional.of(CaseOwnerAnswerPolicy.homeDisputed(
                CaseFacts.ofHome(row, ofWaitingLead, answersOfCase.apply(row.getId()), ownerOrNull)));
    }

    private static List<OwnerProof> proofsOfWaitingLead(DuplicateCase row,
                                                        Function<String, Optional<InventoryIntake>> intakeById,
                                                        Function<String, List<OwnerProof>> proofsOfLead) {
        return intakeById.apply(CasePolicy.waitingIntake(row)).map(waiting -> proofsOfLead.apply(waiting.getLeadId()))
                .orElse(List.of());
    }

    /**
     * {@link #resultRuledOut} over the cases naming the property as their candidate; its COMPLETED results and the ruled
     * intakes are asked only when a DIFFERENT_ASSET ruling stands.
     */
    static boolean resultRuledOutOf(List<DuplicateCase> namingProperty, Supplier<List<InventoryIntake>> completedOnProperty,
                                    Function<String, Optional<InventoryIntake>> intakeById, String exceptLeadId) {
        List<DuplicateCase> rulings = namingProperty.stream()
                .filter(row -> row.getStatus() == CaseStatus.DECIDED && row.getOutcome() == CaseOutcome.DIFFERENT_ASSET)
                .toList();
        if (rulings.isEmpty()) {
            return false;
        }
        List<InventoryIntake> onProperty = completedOnProperty.get();
        return rulings.stream().flatMap(row -> intakeById.apply(row.getIntakeId()).stream())
                .filter(ruled -> !ruled.getLeadId().equals(exceptLeadId))
                .anyMatch(ruled -> madeAfterAResult(ruled, onProperty));
    }

    /** Whether the intake was made after one of these results of its own lead ({@code intake_no} counts per lead). */
    private static boolean madeAfterAResult(InventoryIntake intake, List<InventoryIntake> results) {
        return results.stream().anyMatch(result -> result.getLeadId().equals(intake.getLeadId())
                && result.getIntakeNo() < intake.getIntakeNo());
    }

    private static boolean holds(CaseFacts facts, String propertyId) {
        Reading reading = CasePolicy.read(facts);
        if (reading == Reading.OPEN) {
            return facts.row().getSignal() != CaseSignal.LINK_PLACE;
        }
        return reading == Reading.WAITING && propertyId.equals(CasePolicy.namedProperty(facts));
    }
}
