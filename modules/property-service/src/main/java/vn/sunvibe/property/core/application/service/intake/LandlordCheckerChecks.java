package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.SurveyedPlacePolicy;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy.EvidenceFacts;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy.RecordFacts;
import vn.sunvibe.property.core.domain.repository.DuplicateCaseDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.LinkedPlaceRow;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Whether somebody is independent enough to check evidence on paper, or a landlord's contact (property-create paper-owner spec
 * 5.1, 5.2). It runs in its caller's transaction, and decides on what the rows hold there.
 */
@Component
@RequiredArgsConstructor
class LandlordCheckerChecks {

    private final IntakeWork work;
    private final SourceVisitorPort surveys;
    private final IntakeLeadPort leads;
    private final InventoryIntakeDomainRepository intakes;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final DuplicateCaseDomainRepository cases;
    private final InventoryReadRepository inventory;
    private final IntakeEvaluator evaluator;

    /** @param proofOrNull the evidence to check; without any, or for an account's proof, the work on the lead alone decides */
    boolean mayCheck(IntakeActor actor, IntakeLead lead, OwnerProof proofOrNull) {
        if (!actor.checkerRole()) {
            return false;
        }
        OwnerCheckerPolicy.Work worked = work.of(lead);
        Set<String> visitors = visitorsOrNull(intakes.findByLeadId(lead.leadId()));
        if (proofOrNull == null || !proofOrNull.isPaper()) {
            return !LandlordCheckerPolicy.excluded(actor.userId(),
                    new EvidenceFacts(worked, visitors, Set.of(), null, true, null, null));
        }
        LandlordParty party = parties.findById(LandlordPartyId.of(proofOrNull.owner().id())).orElseThrow();
        return !LandlordCheckerPolicy.excluded(actor.userId(), new EvidenceFacts(worked, visitors, recorders(proofOrNull),
                party.getCreatedByUserId(), party.getCheckedAt() != null, party.getNameByUserId(), party.getPhoneByUserId()));
    }

    /** Whether they may let the own phone of this lead count again: nobody who released the landlord's phone since it was dropped. */
    boolean mayRestoreLeadPhone(IntakeActor actor, LandlordParty party, String leadId) {
        return mayCheckRecord(actor, party, leadId)
                && !parties.dropActorsByLead(party.getId()).getOrDefault(leadId, Set.of()).contains(actor.userId());
    }

    /** Whether they may check this landlord's contact from this lead. */
    boolean mayCheckRecord(IntakeActor actor, LandlordParty party, String leadId) {
        return actor.checkerRole() && !LandlordCheckerPolicy.excluded(actor.userId(), recordFacts(party, leadId));
    }

    /**
     * Who had a part in this landlord's record, from every lead that spoke for it. They are read as sets, so the statements hardly
     * grow with the leads. A lead or a survey that has no answer is one whose people nobody knows.
     */
    RecordFacts recordFacts(LandlordParty party, String leadId) {
        List<OwnerProof> ofRecord = proofs.findByPartyId(party.getId().getValue());
        Set<String> leadIds = Stream.concat(Stream.of(leadId), ofRecord.stream()
                .filter(proof -> proof.getOwnerCheck() == OwnerCheckState.DONE)
                .map(proof -> proof.getBinding().leadId())).collect(Collectors.toSet());
        Workers workers = workersOf(leadIds);
        Set<String> waiting = ofRecord.stream().filter(OwnerProof::waitsForCheck)
                .map(proof -> proof.evidenceOrNull().recordedByUserId()).collect(Collectors.toSet());
        Set<String> typers = Stream.of(party.getNameByUserId(), party.getPhoneByUserId(), party.getPendingNameByUserId(),
                party.getPendingPhoneByUserId()).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<String> sinceTheMark = party.getRecheckSince() == null ? Set.of()
                : parties.contactActorsSince(party.getId(), party.getRecheckSince());
        return new RecordFacts(workers.works(), workers.visitorsOrNull(), waiting, party.getCreatedByUserId(), typers, sinceTheMark);
    }

    /** @param visitorsOrNull null when a lead or a survey has no answer, and then nobody knows who worked there */
    private record Workers(List<OwnerCheckerPolicy.Work> works, Set<String> visitorsOrNull) {

        boolean mayHaveWorked(String userId) {
            return visitorsOrNull == null || visitorsOrNull.contains(userId)
                    || works.stream().anyMatch(item -> OwnerCheckerPolicy.hasWorked(userId, item));
        }
    }

    /** Who worked on any of these leads, or visited for a survey of theirs. */
    private Workers workersOf(Set<String> leadIds) {
        Map<String, IntakeLead> facts = leads.systemFacts(leadIds);
        Optional<List<OwnerCheckerPolicy.Work>> works = work.ofEach(facts.values());
        Set<String> visitors = facts.keySet().containsAll(leadIds) && works.isPresent()
                ? visitorsOrNull(intakes.findByLeadIds(leadIds)) : null;
        return new Workers(works.orElse(List.of()), visitors);
    }

    /**
     * Whether somebody may check evidence of a lead that waits behind another one (property-create PL-47): wherever a manager ruled
     * that an intake of the lead waits for one that has no result yet, they had no part in either side, whether the first one is
     * still there or gone. It goes by the lead, so a new selection or survey brings nobody back. True when no such pair is there.
     *
     * @param rowsOfLead every intake of the lead
     */
    boolean independentOfFirstSides(IntakeActor actor, List<InventoryIntake> rowsOfLead) {
        Map<String, InventoryIntake> ofLead = rowsOfLead.stream()
                .collect(Collectors.toMap(InventoryIntake::getId, Function.identity()));
        List<DuplicateCase> pairs = cases.findForIntakes(ofLead.keySet()).stream()
                .filter(item -> !item.onProperty() && item.decidedAs(CaseOutcome.SAME_ASSET)
                        && ofLead.containsKey(CasePolicy.waitingIntake(item))).toList();
        Map<String, String> leadsOfOpen = intakes.findByIds(pairs.stream().map(DuplicateCase::getProceedingIntakeId)
                        .collect(Collectors.toSet())).stream().filter(row -> row.getStatus() != IntakeStatus.COMPLETED)
                .collect(Collectors.toMap(InventoryIntake::getId, InventoryIntake::getLeadId));
        Set<String> waiting = pairs.stream().filter(item -> leadsOfOpen.containsKey(item.getProceedingIntakeId()))
                .map(CasePolicy::waitingIntake).collect(Collectors.toSet());
        return waiting.isEmpty() || actor.checkerRole()
                && waiting.stream().map(ofLead::get).allMatch(row -> independentOfSide(actor, row))
                && neverHadAPart(actor.userId(), Set.copyOf(leadsOfOpen.values()));
    }

    /**
     * They had no part in these leads or in any evidence on paper that was ever recorded there: once the evidence of a side has
     * ended, what stands or was accepted says too little of who made it. They are read as sets, however many they are.
     */
    private boolean neverHadAPart(String userId, Set<String> leadIds) {
        if (workersOf(leadIds).mayHaveWorked(userId)) {
            return false;
        }
        SetRead<String, List<OwnerProof>> evidence = new SetRead<>(ids -> proofs.findByLeadIds(ids).stream()
                .collect(Collectors.groupingBy(proof -> proof.getBinding().leadId())));
        leadIds.forEach(evidence::name);
        List<OwnerProof> paper = leadIds.stream().flatMap(leadId -> evidence.find(leadId).stream()).flatMap(List::stream)
                .filter(OwnerProof::isPaper).toList();
        return paper.stream().noneMatch(proof -> userId.equals(proof.evidenceOrNull().recordedByUserId()))
                && parties.findByIds(paper.stream().map(proof -> LandlordPartyId.of(proof.owner().id())).collect(Collectors.toSet()))
                .stream().noneMatch(party -> madeOrTyped(userId, party));
    }

    private static boolean madeOrTyped(String userId, LandlordParty party) {
        return LandlordCheckerPolicy.madeOrTyped(userId, party.getCreatedByUserId(), party.getCheckedAt() != null,
                party.getNameByUserId(), party.getPhoneByUserId());
    }

    /**
     * A manager decided that this intake and another side are one home: whoever worked on either side cancels no acceptance here,
     * for it would undo what that decision rests on. True when no such decision names the intake.
     */
    boolean independentOfBothSides(IntakeActor actor, String intakeId) {
        return cases.findForIntake(intakeId).stream().filter(item -> item.decidedAs(CaseOutcome.SAME_ASSET))
                .allMatch(item -> actor.checkerRole() && independentOfSides(actor, item));
    }

    /**
     * Whether somebody may say something about the two owners of this case, or undo it (spec 5.2): they had no part in either
     * side, in any evidence there that was accepted and stands or that a side goes by now, or in the contacts it names. While
     * nobody knows the other side's owner, an answer that they would correct names a record of its own: they made it neither.
     */
    boolean independentForAnswer(IntakeActor actor, DuplicateCase item) {
        return actor.checkerRole() && independentOfSides(actor, item) && storedRecords(item).stream()
                .map(record -> parties.findById(LandlordPartyId.of(record)).orElseThrow())
                .noneMatch(party -> madeOrTyped(actor.userId(), party));
    }

    /** The landlord records that {@link #independentForAnswer} reads. */
    Set<String> recordsForAnswer(DuplicateCase item) {
        Stream<String> ofSides = sides(item).orElse(List.of()).stream().flatMap(row -> evidenceOfSide(row).stream())
                .map(proof -> proof.owner().id());
        return Stream.concat(ofSides, storedRecords(item).stream()).collect(Collectors.toSet());
    }

    private Set<String> storedRecords(DuplicateCase item) {
        return item.decidedAs(CaseOutcome.SAME_ASSET) ? CaseOwnerAnswerPolicy.storedRecords(evaluator.answerFacts(item))
                : Set.of();
    }

    private boolean independentOfSides(IntakeActor actor, DuplicateCase item) {
        return sides(item).map(sides -> sides.stream().allMatch(row -> independentOfSide(actor, row))).orElse(false);
    }

    /**
     * A home stands for the intake it came from and for its links (property-create intake spec 4.10, SP-8). One that has none of them
     * was worked by nobody; one that is gone is not known.
     */
    private Optional<List<InventoryIntake>> sides(DuplicateCase item) {
        if (!item.onProperty()) {
            return Optional.of(List.of(rowOf(item.getIntakeId()), rowOf(item.getCandidateIntakeId())));
        }
        InventoryIntake asking = rowOf(item.getIntakeId());
        return inventory.property(item.getCandidatePropertyId()).map(home -> {
            Stream<String> links = SurveyedPlacePolicy.links(asking, intakes.findLinkedPlacesOfHomes(List.of(home.id()))).stream()
                    .map(LinkedPlaceRow::intakeId);
            return Stream.concat(Stream.of(asking),
                    Stream.concat(Stream.ofNullable(home.intakeIdOrNull()), links).map(this::rowOf)).toList();
        });
    }

    private boolean independentOfSide(IntakeActor actor, InventoryIntake row) {
        IntakeLead lead = leads.systemFacts(List.of(row.getLeadId())).get(row.getLeadId());
        List<OwnerProof> paper = evidenceOfSide(row);
        return paper.isEmpty() ? mayCheck(actor, lead, null)
                : paper.stream().allMatch(proof -> mayCheck(actor, lead, proof));
    }

    /** The evidence on paper of an intake that was accepted and not cancelled, is in force, or is what its result names. */
    private List<OwnerProof> evidenceOfSide(InventoryIntake row) {
        return proofs.findByLeadId(row.getLeadId()).stream().filter(OwnerProof::isPaper)
                .filter(proof -> proof.getId().equals(row.getProofId())
                        || proof.getIntakeId().equals(row.getId()) && (proof.accepted() || proof.inForce())).toList();
    }

    private InventoryIntake rowOf(String intakeId) {
        return intakes.findById(intakeId)
                .orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }

    /** Who made or recorded each survey that one of these intakes stood on; null when one of them has no answer. */
    private Set<String> visitorsOrNull(List<InventoryIntake> rows) {
        Set<String> revisions = rows.stream().map(InventoryIntake::getSourceChecklistId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (revisions.isEmpty()) {
            return Set.of();
        }
        SetRead<String, SourceVisitorFacts> visits = new SetRead<>(ids -> surveys.visitors(Set.copyOf(ids)));
        revisions.forEach(visits::name);
        Set<String> visitors = new HashSet<>();
        for (String revision : revisions) {
            Optional<SourceVisitorFacts> visit = visits.find(revision);
            if (visit.isEmpty()) {
                return null;
            }
            visitors.add(visit.get().performedBy());
            visitors.add(visit.get().recordedBy());
        }
        return visitors;
    }

    /** Who recorded this evidence, and any other of its intake since the last acceptance there that counts. */
    private Set<String> recorders(OwnerProof proof) {
        List<OwnerProof> ofIntake = proofs.findByLeadId(proof.getBinding().leadId()).stream()
                .filter(item -> item.isPaper() && item.getIntakeId().equals(proof.getIntakeId())).toList();
        Instant since = PaperOwnerAssembler.latestAcceptance(ofIntake).map(OwnerProof::getOwnerCheckAt).orElse(Instant.MIN);
        return Stream.concat(Stream.of(proof), ofIntake.stream()
                        .filter(item -> !item.evidenceOrNull().recordedAt().isBefore(since)))
                .map(OwnerProof::evidenceOrNull).map(PaperEvidence::recordedByUserId).collect(Collectors.toSet());
    }
}
