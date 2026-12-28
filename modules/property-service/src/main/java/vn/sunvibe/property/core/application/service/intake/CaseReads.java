package vn.sunvibe.property.core.application.service.intake;

import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy.SourceFacts;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * What the rules about a duplicate case read (property-create intake spec 4.3, 4.10, paper-owner spec 4.10). The rules stand in
 * {@link IntakeEvaluator} and {@link CaseAnswerChecks} once: a single case and a command read row by row
 * ({@link SingleCaseReads}); a list, and a read that shows the cases of an intake, get the same rows for many cases at once
 * ({@link CaseListReads}).
 */
interface CaseReads {

    /** An intake that a case names. */
    InventoryIntake row(String intakeId);

    /** Every intake of the lead, by number. */
    List<InventoryIntake> rowsOfLead(String leadId);

    IntakeLead lead(String leadId);

    SourceFacts sourceFacts(InventoryIntake row);

    Optional<OwnerProof> proofInForce(InventoryIntake row);

    /** In the order they were recorded or confirmed. */
    List<OwnerProof> proofsOfLead(String leadId);

    /** The counter that a live proof of this owner carries now. */
    int counter(OwnerRef owner);

    /** The cases that name the intake on either side, the oldest first. */
    List<DuplicateCase> casesOf(String intakeId);

    /** What managers said about the owners in these cases, for each case in the order they said it. */
    List<CaseOwnerAnswer> answers(Collection<String> caseIds);

    /** The owner of the home today; null when nobody knows them, or there is no such home. */
    OwnerRef ownerOfHome(String propertyId);

    /** The home as it is stored; none when it has no row. */
    Optional<PropertyFacts> home(String propertyId);

    /** The completed links onto this home, in every ward (property-create intake spec 4.10, SP-2). */
    List<LinkedPlaceRow> linksOfHome(String propertyId);

    /** Who made and who recorded the visit of this survey, also when it is marked or replaced; none when nobody can say. */
    Optional<SourceVisitorFacts> visitorsOf(String revisionId);

    /**
     * What the work on this lead leaves behind. When nobody can say who made the survey that the lead stands on, a set read answers
     * none and a single case fails.
     */
    Optional<OwnerCheckerPolicy.Work> work(IntakeLead lead);
}
