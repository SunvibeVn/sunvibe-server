package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSourcePort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy.SourceFacts;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Reads each row when it is asked for and keeps none, so a command that asks again after a lock or a write sees what stands then. */
@Component
@RequiredArgsConstructor
class SingleCaseReads implements CaseReads {

    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final DuplicateCaseDomainRepository cases;
    private final CaseOwnerAnswerDomainRepository answers;
    private final InventoryReadRepository inventory;
    private final IntakeSourcePort sources;
    private final IntakeLeadPort leads;
    private final IntakeOwners owners;
    private final IntakeWork work;
    private final SourceVisitorPort visitors;

    @Override
    public InventoryIntake row(String intakeId) {
        return intakes.findById(intakeId)
                .orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }

    @Override
    public List<InventoryIntake> rowsOfLead(String leadId) {
        return intakes.findByLeadId(leadId);
    }

    @Override
    public IntakeLead lead(String leadId) {
        return leads.systemFacts(List.of(leadId)).get(leadId);
    }

    @Override
    public SourceFacts sourceFacts(InventoryIntake row) {
        IntakeLead lead = lead(row.getLeadId());
        return IntakeEvaluator.sourceFacts(lead, sources.currentSource(lead.leadId(), lead.intentCycle()));
    }

    @Override
    public Optional<OwnerProof> proofInForce(InventoryIntake row) {
        return proofs.findInForce(row.getId());
    }

    @Override
    public List<OwnerProof> proofsOfLead(String leadId) {
        return proofs.findByLeadId(leadId);
    }

    @Override
    public int counter(OwnerRef owner) {
        return owners.counter(owner);
    }

    @Override
    public List<DuplicateCase> casesOf(String intakeId) {
        return cases.findForIntake(intakeId);
    }

    @Override
    public List<CaseOwnerAnswer> answers(Collection<String> caseIds) {
        return answers.findByCaseIds(caseIds);
    }

    @Override
    public OwnerRef ownerOfHome(String propertyId) {
        return owners.ownerOf(inventory.property(propertyId).orElse(null));
    }

    @Override
    public Optional<InventoryReadRepository.PropertyFacts> home(String propertyId) {
        return inventory.property(propertyId);
    }

    @Override
    public List<LinkedPlaceRow> linksOfHome(String propertyId) {
        return intakes.findLinkedPlacesOfHomes(List.of(propertyId));
    }

    @Override
    public Optional<SourceVisitorFacts> visitorsOf(String revisionId) {
        return Optional.ofNullable(visitors.visitors(Set.of(revisionId)).get(revisionId));
    }

    @Override
    public Optional<OwnerCheckerPolicy.Work> work(IntakeLead lead) {
        return Optional.of(work.of(lead));
    }
}
