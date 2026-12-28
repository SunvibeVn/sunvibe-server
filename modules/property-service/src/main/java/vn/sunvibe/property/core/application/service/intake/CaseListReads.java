package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.persistence.LoadedRowsPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CurrentRowPolicy.SourceFacts;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;
import vn.sunvibe.property.core.domain.repository.CaseOwnerAnswerDomainRepository;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The rows behind many cases, those of a list (property-create intake spec 7.2, paper-owner spec PL-39) or those of one intake:
 * each kind is read for many cases at once, up to {@link SetRead#LIMIT} ids in one call, so the statements do not grow case by
 * case. A list ({@link #keep}) of more than {@link #CASES} cases is read in parts, and no row outlives its part: this class
 * keeps none, and the persistence context, where the modules leave what they loaded, is cleared after each part. {@link #of}
 * clears nothing. Inside the caller's transaction, as its ports ask.
 */
@Component
@RequiredArgsConstructor
class CaseListReads {

    /** The most cases whose rows are held at once. */
    static final int CASES = 250;

    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final DuplicateCaseDomainRepository cases;
    private final CaseOwnerAnswerDomainRepository answers;
    private final InventoryReadRepository inventory;
    private final IntakeTrailDomainRepository trail;
    private final IntakeLeadPort leads;
    private final SourceStandingPort standings;
    private final SourceVisitorPort visitors;
    private final IntakeOwners owners;
    private final LoadedRowsPort loaded;

    /**
     * Those of the cases that pass, in their order. Only for a transaction that reads: whatever it has loaded before is let go,
     * so the caller holds domain objects and values, never an entity.
     */
    List<DuplicateCase> keep(List<DuplicateCase> items, BiPredicate<DuplicateCase, CaseReads> wanted) {
        List<DuplicateCase> kept = new ArrayList<>();
        for (int from = 0; from < items.size(); from += CASES) {
            List<DuplicateCase> part = items.subList(from, Math.min(from + CASES, items.size()));
            CaseReads reads = of(part);
            part.stream().filter(item -> wanted.test(item, reads)).forEach(kept::add);
            loaded.release();
        }
        return kept;
    }

    /** The reads of these cases; nothing is read before it is asked for, and nothing the transaction has loaded is let go. */
    CaseReads of(List<DuplicateCase> items) {
        return new Part(items);
    }

    /** What is loaded names the ids that the rules can ask for next, so that one read brings them for every case of the part. */
    private final class Part implements CaseReads {

        private final LocalDate today = IntakeCommandSupport.today(IntakeCommandSupport.now());
        private final SetRead<String, InventoryIntake> rows = new SetRead<>(this::readRows);
        private final SetRead<String, List<InventoryIntake>> rowsOfLead = new SetRead<>(
                ids -> grouped(intakes.findByLeadIds(ids), InventoryIntake::getLeadId));
        private final SetRead<String, IntakeLead> leadsById = new SetRead<>(ids -> leads.systemFacts(ids));
        private final SetRead<String, SourceStandingFacts> sources = new SetRead<>(this::readSources);
        private final SetRead<String, SourceVisitorFacts> visits = new SetRead<>(ids -> visitors.visitors(Set.copyOf(ids)));
        private final SetRead<String, Set<String>> actors = new SetRead<>(ids -> trail.actorsOfLeads(ids));
        private final SetRead<String, List<OwnerProof>> proofsOfLead = new SetRead<>(this::readProofs);
        private final SetRead<OwnerRef, Integer> counters = new SetRead<>(this::readCounters);
        private final SetRead<String, List<DuplicateCase>> casesOf = new SetRead<>(this::readCases);
        private final SetRead<String, List<CaseOwnerAnswer>> answersOf = new SetRead<>(
                ids -> grouped(answers.findByCaseIds(ids), CaseOwnerAnswer::caseId));
        private final SetRead<String, PropertyFacts> homes = new SetRead<>(this::readHomes);
        private final SetRead<String, List<LinkedPlaceRow>> linksOfHome = new SetRead<>(this::readLinks);
        private final SetRead<String, List<OwnerRef>> holders = new SetRead<>(ids -> inventory.currentOwnersOf(ids, today));

        private Part(List<DuplicateCase> items) {
            items.forEach(item -> {
                nameSides(item);
                linksOfHome.name(item.getCandidatePropertyId());
                if (item.decidedAs(CaseOutcome.SAME_ASSET)) {
                    casesOf.name(CasePolicy.waitingIntake(item));
                }
            });
        }

        private void nameSides(DuplicateCase item) {
            rows.name(item.getIntakeId());
            rows.name(item.getCandidateIntakeId());
            homes.name(item.getCandidatePropertyId());
            if (item.decidedAs(CaseOutcome.SAME_ASSET)) {
                answersOf.name(item.getId());
            }
        }

        private Map<String, InventoryIntake> readRows(List<String> ids) {
            Map<String, InventoryIntake> found = new HashMap<>();
            for (InventoryIntake row : intakes.findByIds(ids)) {
                found.put(row.getId(), row);
                homes.name(row.getResultPropertyId());
                visits.name(row.getSourceChecklistId());
                Stream.of(rowsOfLead, leadsById, sources, actors, proofsOfLead).forEach(ofLead -> ofLead.name(row.getLeadId()));
            }
            return found;
        }

        /** Only for the cases that were asked about: the rules look at no link of a case around them. */
        private Map<String, List<LinkedPlaceRow>> readLinks(List<String> propertyIds) {
            List<LinkedPlaceRow> found = intakes.findLinkedPlacesOfHomes(propertyIds);
            for (LinkedPlaceRow link : found) {
                visits.name(link.sourceChecklistId());
                Stream.of(leadsById, sources, actors).forEach(ofLead -> ofLead.name(link.leadId()));
            }
            return grouped(found, LinkedPlaceRow::propertyId);
        }

        private Map<String, SourceStandingFacts> readSources(List<String> leadIds) {
            Map<String, Integer> cycles = new TreeMap<>();
            leadIds.forEach(leadId -> leadsById.find(leadId).ifPresent(lead -> cycles.put(leadId, lead.intentCycle())));
            Map<String, SourceStandingFacts> found = standings.standings(cycles);
            found.values().forEach(source -> visits.name(source.revisionIdOrNull()));
            return found;
        }

        private Map<String, List<OwnerProof>> readProofs(List<String> leadIds) {
            List<OwnerProof> found = proofs.findByLeadIds(leadIds);
            found.stream().filter(OwnerProof::inForce).map(OwnerProof::owner).forEach(counters::name);
            return grouped(found, proof -> proof.getBinding().leadId());
        }

        private Map<OwnerRef, Integer> readCounters(List<OwnerRef> asked) {
            IntakeOwners.Standings found = owners.standings(Set.of(), Set.copyOf(asked));
            return asked.stream().collect(Collectors.toMap(Function.identity(), found::counterOf));
        }

        /** Of the cases around an intake the rules look further into those only that it waits in. */
        private Map<String, List<DuplicateCase>> readCases(List<String> intakeIds) {
            Map<String, List<DuplicateCase>> found = new HashMap<>();
            intakeIds.forEach(id -> found.put(id, new ArrayList<>()));
            for (DuplicateCase item : cases.findForIntakes(intakeIds)) {
                if (item.decidedAs(CaseOutcome.SAME_ASSET) && found.containsKey(CasePolicy.waitingIntake(item))) {
                    nameSides(item);
                }
                Stream.of(item.getIntakeId(), item.getCandidateIntakeId()).filter(found::containsKey)
                        .forEach(id -> found.get(id).add(item));
            }
            return found;
        }

        private Map<String, PropertyFacts> readHomes(List<String> ids) {
            Map<String, PropertyFacts> found = new HashMap<>();
            for (PropertyFacts home : inventory.properties(ids)) {
                found.put(home.id(), home);
                rows.name(home.intakeIdOrNull());
                if (home.ownerId() == null) {
                    holders.name(home.id());
                }
            }
            return found;
        }

        @Override
        public InventoryIntake row(String intakeId) {
            return rows.get(intakeId);
        }

        @Override
        public List<InventoryIntake> rowsOfLead(String leadId) {
            return rowsOfLead.find(leadId).orElse(List.of());
        }

        @Override
        public IntakeLead lead(String leadId) {
            return leadsById.get(leadId);
        }

        @Override
        public SourceFacts sourceFacts(InventoryIntake row) {
            SourceStandingFacts source = sources.get(row.getLeadId());
            return IntakeEvaluator.sourceFacts(lead(row.getLeadId()), source.revisionIdOrNull(), source.reasonOrNull());
        }

        /** An intake has at most one proof in force. */
        @Override
        public Optional<OwnerProof> proofInForce(InventoryIntake row) {
            return proofsOfLead(row.getLeadId()).stream()
                    .filter(proof -> proof.getIntakeId().equals(row.getId()) && proof.inForce()).findFirst();
        }

        @Override
        public List<OwnerProof> proofsOfLead(String leadId) {
            return proofsOfLead.find(leadId).orElse(List.of());
        }

        @Override
        public int counter(OwnerRef owner) {
            return counters.get(owner);
        }

        @Override
        public List<DuplicateCase> casesOf(String intakeId) {
            return casesOf.find(intakeId).orElse(List.of());
        }

        @Override
        public List<CaseOwnerAnswer> answers(Collection<String> caseIds) {
            return caseIds.stream().flatMap(caseId -> answersOf.find(caseId).orElse(List.of()).stream()).toList();
        }

        @Override
        public OwnerRef ownerOfHome(String propertyId) {
            return homes.find(propertyId).map(home -> OwnerRef.ofProperty(home.ownerId(),
                    home.ownerId() != null ? List.of() : holders.find(propertyId).orElse(List.of()))).orElse(null);
        }

        @Override
        public Optional<PropertyFacts> home(String propertyId) {
            return homes.find(propertyId);
        }

        @Override
        public List<LinkedPlaceRow> linksOfHome(String propertyId) {
            return linksOfHome.find(propertyId).orElse(List.of());
        }

        @Override
        public Optional<SourceVisitorFacts> visitorsOf(String revisionId) {
            return visits.find(revisionId);
        }

        /** A lead without a survey that counts was visited by nobody. */
        @Override
        public Optional<OwnerCheckerPolicy.Work> work(IntakeLead lead) {
            String revision = sources.get(lead.leadId()).revisionIdOrNull();
            Optional<SourceVisitorFacts> visit = revision == null ? Optional.of(new SourceVisitorFacts(null, null)) : visits.find(revision);
            return visit.map(known -> new OwnerCheckerPolicy.Work(lead.assigneeOrNull(), lead.earlierAssignees(), known.performedBy(),
                    known.recordedBy(), actors.find(lead.leadId()).orElse(Set.of())));
        }
    }

    private static <T> Map<String, List<T>> grouped(List<T> items, Function<T, String> key) {
        return items.stream().collect(Collectors.groupingBy(key));
    }
}
