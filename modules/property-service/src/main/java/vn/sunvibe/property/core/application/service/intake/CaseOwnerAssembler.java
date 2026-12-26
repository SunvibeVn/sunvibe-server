package vn.sunvibe.property.core.application.service.intake;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.property.core.application.usecase.intake.IntakeActor;
import vn.sunvibe.property.core.application.usecase.intake.InventoryCaseView;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy;
import vn.sunvibe.property.core.domain.policy.intake.CaseOwnerAnswerPolicy.Rule;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Reading;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Side;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository.PropertyFacts;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The owners in a case for one reader (property-create paper-owner spec 7.3, PL-38). They are named while the case asks whether
 * they are one person, or while what was said about that can be corrected, and only to somebody independent of both sides. Each
 * record that is named leaves a row in the access log. It runs in the transaction of the read or the command: without its rows no
 * name leaves, and what the command did is undone.
 */
@Component
@RequiredArgsConstructor
class CaseOwnerAssembler {

    private static final String CASE_OWNERS_READ = "CASE_OWNERS_READ";

    private final IntakeEvaluator evaluator;
    private final LandlordCheckerChecks checkers;
    private final InventoryIntakeDomainRepository intakes;
    private final InventoryReadRepository inventory;
    private final OwnerProofDomainRepository proofs;
    private final LandlordPartyDomainRepository parties;
    private final IntakeTrailDomainRepository trail;

    /** @param mayRead the case names its owners to this reader now; the basis of a ruling with an answer goes with them */
    record CaseOwners(String waitingIntakeIdOrNull, List<InventoryCaseView.OwnerSide> sides,
                      List<InventoryCaseView.OwnerAnswer> answers, boolean mayRead) {
    }

    /**
     * A side of the case.
     *
     * @param intakeOrNull   the side's intake; of a home the one it came from
     * @param ownerOrNull    null while nobody knows them
     * @param evidenceOrNull what the owner is read from
     */
    private record Known(InventoryIntake intakeOrNull, OwnerRef ownerOrNull, OwnerProof evidenceOrNull) {
    }

    /** @param facts the case as {@link IntakeEvaluator#answerFacts} reads it */
    CaseOwners owners(CaseFacts facts, IntakeActor actor) {
        DuplicateCase item = facts.row();
        boolean sameAsset = item.decidedAs(CaseOutcome.SAME_ASSET);
        boolean ownNeeded = answerNeeded(facts, item.getCandidateIntakeId());
        boolean otherNeeded = !item.onProperty() && answerNeeded(facts, item.getIntakeId());
        List<Asked> asked = sameAsset ? asked(facts, actor) : List.of();
        boolean question = ownNeeded || otherNeeded || asked.stream().anyMatch(Asked::answerable);
        boolean independent = checkers.independentForAnswer(actor, item);
        Named named = new Named(question && independent, rowOf(item.getIntakeId()));
        Known own = known(facts, facts.side());
        Known other = item.onProperty() ? home(facts) : known(facts, facts.candidateOrNull());
        List<InventoryCaseView.OwnerSide> sides = List.of(
                new InventoryCaseView.OwnerSide(item.getIntakeId(), idOf(own.evidenceOrNull()), ownNeeded,
                        named.owner(own.ownerOrNull(), own.evidenceOrNull(), own)),
                new InventoryCaseView.OwnerSide(item.getCandidateIntakeId(),
                        item.onProperty() ? null : idOf(other.evidenceOrNull()), otherNeeded,
                        named.owner(other.ownerOrNull(), other.evidenceOrNull(), other)));
        String waiting = sameAsset ? CasePolicy.waitingIntake(item) : null;
        boolean ownWaits = item.getIntakeId().equals(waiting);
        List<InventoryCaseView.OwnerAnswer> answers = asked.stream()
                .map(each -> answer(each, independent, named, ownWaits ? own : other, ownWaits ? other : own)).toList();
        named.log(item, actor);
        return new CaseOwners(waiting, sides, answers, named.mayRead);
    }

    /**
     * Whether a ruling that both sides are one home, under which the other one goes on, has to say who the owners are. A case
     * that takes no decision any more asks nothing.
     */
    private boolean answerNeeded(CaseFacts facts, String goesOnOrNull) {
        return CasePolicy.read(facts) == Reading.OPEN && evaluator.asksWith(facts.row(), goesOnOrNull);
    }

    // ==================== the sides ====================

    private Known known(CaseFacts facts, Side side) {
        DuplicateCase item = facts.row();
        InventoryIntake intake = rowOf(side.intakeId());
        if (item.decidedAs(CaseOutcome.SAME_ASSET) && !CasePolicy.waitingIntake(item).equals(side.intakeId())) {
            return new Known(intake, facts.otherOwnerOrNull(),
                    evaluator.otherProof(facts).flatMap(proofs::findById).orElse(null));
        }
        // Of two intakes that nobody ruled on either one can go on, and then a correction that waits for its check still names it
        boolean canGoOn = item.getStatus() == CaseStatus.OPEN && !item.onProperty();
        OwnerProof evidence = canGoOn ? evaluator.evidenceIfItGoesOn(side).orElse(null)
                : side.checkedOwnerOrNull() == null ? null : proofs.findInForce(side.intakeId()).orElse(null);
        return new Known(intake, evidence == null ? null : evidence.owner(), evidence);
    }

    /** The home that the case names itself, with the evidence that the intake it came from names. */
    private Known home(CaseFacts facts) {
        InventoryIntake origin = inventory.property(facts.row().getCandidatePropertyId()).map(PropertyFacts::intakeIdOrNull)
                .map(this::rowOf).orElse(null);
        OwnerProof evidence = origin == null || origin.getProofId() == null ? null
                : proofs.findById(origin.getProofId()).orElse(null);
        return new Known(origin, facts.propertyOwnerOrNull(), evidence);
    }

    // ==================== what was said ====================

    /**
     * An owner of the waiting intake that counts for the case.
     *
     * @param about        their latest accepted evidence, which an answer names
     * @param standsOrNull what was said last about them
     * @param rules        what the rule of a later answer (PL-36) says to this reader, for each answer there is
     */
    private record Asked(OwnerRef owner, OwnerProof about, CaseOwnerAnswer standsOrNull, boolean due, Set<Rule> rules) {

        /** Somebody can answer about them now, if not the author of the answer that stands. */
        private boolean answerable() {
            return rules.contains(Rule.ALLOWED) || rules.contains(Rule.BY_ITS_AUTHOR);
        }
    }

    /** @param facts a case ruled to be one home */
    private List<Asked> asked(CaseFacts facts, IntakeActor actor) {
        InventoryIntake waiting = rowOf(CasePolicy.waitingIntake(facts.row()));
        List<CaseFacts> pairs = evaluator.pairsHolding(waiting);
        OwnerProof inForce = proofs.findInForce(waiting.getId()).orElse(null);
        List<OwnerRef> due = CaseOwnerAnswerPolicy.due(facts, pairs);
        List<Asked> asked = new ArrayList<>();
        for (OwnerRef owner : CaseOwnerAnswerPolicy.ownersShown(facts)) {
            OwnerProof about = CaseOwnerAnswerPolicy.latestAcceptance(facts, owner).orElseThrow();
            Set<Rule> rules = Stream.of(OwnerAnswer.values()).map(answer -> CaseOwnerAnswerPolicy.ruleFor(answer, actor.userId(),
                    facts, pairs, about, inForce)).collect(Collectors.toSet());
            CaseOwnerAnswer stands = CaseOwnerAnswerPolicy.standing(facts, owner).orElse(null);
            asked.add(new Asked(owner, about, stands, due.contains(owner), rules));
        }
        return asked;
    }

    private static InventoryCaseView.OwnerAnswer answer(Asked asked, boolean independent, Named named, Known waiting,
                                                       Known other) {
        CaseOwnerAnswer stands = asked.standsOrNull();
        return new InventoryCaseView.OwnerAnswer(asked.about().getId(), stands == null ? null : stands.answer().name(),
                stands == null ? null : stands.answeredAt(), asked.due(), independent && asked.rules().contains(Rule.ALLOWED),
                named.owner(asked.owner(), asked.about(), waiting),
                stands == null ? null : named.owner(stands.otherOwner(), null, other));
    }

    // ==================== names ====================

    /** Hands out the names of one answer and remembers each record with the side that named it first. */
    private final class Named {

        private final boolean mayRead;
        private final InventoryIntake ofTheCase;
        private final Map<String, InventoryIntake> records = new LinkedHashMap<>();

        private Named(boolean mayRead, InventoryIntake ofTheCase) {
            this.mayRead = mayRead;
            this.ofTheCase = ofTheCase;
        }

        private InventoryCaseView.Owner owner(OwnerRef ownerOrNull, OwnerProof evidenceOrNull, Known side) {
            if (!mayRead || ownerOrNull == null) {
                return null;
            }
            if (!ownerOrNull.isParty()) {
                return new InventoryCaseView.Owner("ACCOUNT", null, null, null);
            }
            LandlordParty record = parties.findById(LandlordPartyId.of(ownerOrNull.id())).orElseThrow();
            records.putIfAbsent(ownerOrNull.id(), side.intakeOrNull() == null ? ofTheCase : side.intakeOrNull());
            boolean itsPaper = evidenceOrNull != null && evidenceOrNull.owner().equals(ownerOrNull);
            return new InventoryCaseView.Owner("PAPER", record.getFullName(),
                    itsPaper ? evidenceOrNull.evidenceOrNull().documentType().name() : null,
                    itsPaper ? evidenceOrNull.evidenceOrNull().documentDate() : null);
        }

        private void log(DuplicateCase item, IntakeActor actor) {
            Instant now = IntakeCommandSupport.now();
            records.forEach((record, side) -> trail.recordCaseOwnerAccess(actor.userId(), side.getLeadId(), side.getId(),
                    item.getId(), record, CASE_OWNERS_READ, now));
        }
    }

    private static String idOf(OwnerProof proofOrNull) {
        return proofOrNull == null ? null : proofOrNull.getId();
    }

    private InventoryIntake rowOf(String intakeId) {
        return intakes.findById(intakeId).orElseThrow(() -> new IllegalStateException("A case names a row that does not exist."));
    }
}
