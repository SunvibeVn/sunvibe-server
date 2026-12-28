package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The rows that {@link IntakeDisputes} asks for behind the cases of a home, read together for a set of homes or for one, so
 * that more cases take no more statements; the decisions stay there. Each call reads anew and keeps nothing, inside the
 * caller's transaction: {@link IntakeReadiness#viewToShow} runs before any lock or write, the set read of units also under the
 * locks of a listing command.
 */
@Component
@RequiredArgsConstructor
class DisputeReads {

    private final DuplicateCaseDomainRepository cases;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final CaseOwnerAnswerDomainRepository answers;

    /**
     * The dispute rows of the properties, loaded as {@link IntakeDisputes} reads them for one: the cases naming each
     * property, the cases of its COMPLETED results, which a result won (brokerage-agreement BR-3 (c) through a winner's
     * case, E05S6b-P9); the intakes a decided SAME_ASSET case of either list waits on and those a DIFFERENT_ASSET ruling
     * of the naming list names; and the accepted proofs of the waiting intakes' leads, in one statement with those of the
     * leads on the homes of landlord records. What managers said about two owners is one statement more, and only when such a
     * SAME_ASSET case has a landlord record on a side.
     *
     * @param completedByProperty every COMPLETED row on each home, of any lead
     * @param ownerByProperty     the owner of each home; null for one whose owner nobody knows
     */
    Rows of(Map<String, List<InventoryIntake>> completedByProperty, Map<String, OwnerRef> ownerByProperty) {
        Map<String, List<DuplicateCase>> namingByProperty = cases.findNamingProperties(completedByProperty.keySet()).stream()
                .collect(Collectors.groupingBy(DuplicateCase::getCandidatePropertyId));
        // a case is filed under both of its intakes, so the lookup of one answers what findForIntake answers for it
        Map<String, List<DuplicateCase>> casesByIntake = new HashMap<>();
        for (DuplicateCase item : cases.findForIntakes(completedByProperty.values().stream().flatMap(List::stream)
                .map(InventoryIntake::getId).toList())) {
            casesByIntake.computeIfAbsent(item.getIntakeId(), id -> new ArrayList<>()).add(item);
            if (item.getCandidateIntakeId() != null) {
                casesByIntake.computeIfAbsent(item.getCandidateIntakeId(), id -> new ArrayList<>()).add(item);
            }
        }
        Map<String, List<DuplicateCase>> casesNamingByProperty = new HashMap<>();
        Set<String> waiting = new TreeSet<>();
        Set<String> ruled = new TreeSet<>();
        completedByProperty.forEach((propertyId, onProperty) -> {
            List<DuplicateCase> naming = namingByProperty.getOrDefault(propertyId, List.of());
            List<DuplicateCase> casesNaming = IntakeDisputes.casesNamingOf(naming, onProperty,
                    intakeId -> casesByIntake.getOrDefault(intakeId, List.of()));
            casesNamingByProperty.put(propertyId, casesNaming);
            casesNaming.stream().filter(item -> decided(item, CaseOutcome.SAME_ASSET))
                    .forEach(item -> waiting.add(CasePolicy.waitingIntake(item)));
            naming.stream().filter(item -> decided(item, CaseOutcome.DIFFERENT_ASSET))
                    .forEach(item -> ruled.add(item.getIntakeId()));
        });
        Set<String> wanted = new TreeSet<>(waiting);
        wanted.addAll(ruled);
        Map<String, InventoryIntake> intakesById = intakes.findByIds(wanted).stream()
                .collect(Collectors.toMap(InventoryIntake::getId, Function.identity()));
        Set<String> leadsWithProofs = new TreeSet<>();
        completedByProperty.forEach((propertyId, onProperty) -> {
            if (ownerByProperty.get(propertyId) != null && ownerByProperty.get(propertyId).isParty()) {
                onProperty.forEach(row -> leadsWithProofs.add(row.getLeadId()));
            }
        });
        waiting.stream().map(intakesById::get).filter(Objects::nonNull).map(InventoryIntake::getLeadId)
                .forEach(leadsWithProofs::add);
        Map<String, List<OwnerProof>> proofsByLead = proofs.findAcceptedByLeadIds(leadsWithProofs).stream()
                .collect(Collectors.groupingBy(proof -> proof.getBinding().leadId()));
        Rows read = new Rows(namingByProperty, casesNamingByProperty, intakesById, proofsByLead, Map.of());
        Set<String> readByAnswers = new TreeSet<>();
        casesNamingByProperty.forEach((propertyId, casesNaming) -> casesNaming.stream()
                .filter(item -> decided(item, CaseOutcome.SAME_ASSET))
                .filter(item -> IntakeDisputes.readByAnswers(item, read.proofsOfWaitingLead(item),
                        ownerByProperty.get(propertyId)))
                .forEach(item -> readByAnswers.add(item.getId())));
        return read.with(answers.findByCaseIds(readByAnswers));
    }

    /** What was read, for the homes it was read for. */
    record Rows(Map<String, List<DuplicateCase>> namingByProperty, Map<String, List<DuplicateCase>> casesNamingByProperty,
                Map<String, InventoryIntake> intakesById, Map<String, List<OwnerProof>> proofsByLead,
                Map<String, List<CaseOwnerAnswer>> answersByCase) {

        /** {@link IntakeDisputes#ownerDisputed} for one of these homes. */
        boolean ownerDisputed(String propertyId, OwnerRef ownerOrNull) {
            return IntakeDisputes.ownerDisputedOf(casesNamingByProperty.get(propertyId), this::intake, this::proofsOfLead,
                    this::answersOfCase, ownerOrNull);
        }

        /** {@link IntakeDisputes#resultRuledOut} for one of these homes. */
        boolean resultRuledOut(String propertyId, List<InventoryIntake> completedOnProperty, String exceptLeadId) {
            return IntakeDisputes.resultRuledOutOf(namingByProperty.getOrDefault(propertyId, List.of()),
                    () -> completedOnProperty, this::intake, exceptLeadId);
        }

        /** The accepted proofs of a lead that waits in a case of these homes, or has a result on a landlord record's one. */
        List<OwnerProof> proofsOfLead(String leadId) {
            return proofsByLead.getOrDefault(leadId, List.of());
        }

        private Rows with(List<CaseOwnerAnswer> answers) {
            return new Rows(namingByProperty, casesNamingByProperty, intakesById, proofsByLead,
                    answers.stream().collect(Collectors.groupingBy(CaseOwnerAnswer::caseId)));
        }

        private Optional<InventoryIntake> intake(String intakeId) {
            return Optional.ofNullable(intakesById.get(intakeId));
        }

        private List<OwnerProof> proofsOfWaitingLead(DuplicateCase item) {
            return intake(CasePolicy.waitingIntake(item)).map(row -> proofsOfLead(row.getLeadId())).orElse(List.of());
        }

        private List<CaseOwnerAnswer> answersOfCase(String caseId) {
            return answersByCase.getOrDefault(caseId, List.of());
        }
    }

    private static boolean decided(DuplicateCase item, CaseOutcome outcome) {
        return item.getStatus() == CaseStatus.DECIDED && item.getOutcome() == outcome;
    }
}
