package vn.sunvibe.property.core.domain.policy.intake;

import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.OwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What the answers of managers about two owners mean, for a decided pair with a landlord record on a side (property-create
 * paper-owner spec 4.10, PL-35 to PL-37). Pure: who owns what now, the proofs and the answers all come in with the facts.
 *
 * <p>{@code ofTheIntake} are the decided SAME_ASSET cases that wait on one intake with the selection it has now, the case
 * that is asked about included. An intake is tied to one home, so what one pair means can depend on the others.
 */
public final class CaseOwnerAnswerPolicy {

    /** The order in which answers were given. */
    static final Comparator<CaseOwnerAnswer> AS_GIVEN = Comparator.comparing(CaseOwnerAnswer::answeredAt)
            .thenComparingLong(CaseOwnerAnswer::id);

    private CaseOwnerAnswerPolicy() {
    }

    // ==================== one pair ====================

    /** A SAME_ASSET pair holds while it names a home, or while its open winner is live; otherwise it speaks of nobody. */
    public static boolean holds(CaseFacts facts) {
        return facts.row().decidedAs(CaseOutcome.SAME_ASSET) && (namesHome(facts) || CasePolicy.winner(facts).live());
    }

    /**
     * Whether the pair is read by its answers: an owner on either side is a landlord record, or the pair names a home whose
     * owner is not known. Otherwise two accounts meet, and nobody is asked anything.
     */
    public static boolean recordOnASide(CaseFacts facts) {
        return isRecord(facts.otherOwnerOrNull()) || isRecord(CasePolicy.presentOwner(facts))
                || facts.waitingProofs().stream().anyMatch(OwnerProof::isPaper)
                || facts.propertyOwnerOrNull() == null && namesHome(facts);
    }

    /**
     * The answer that stands about an owner of the waiting intake: the latest one about them that names the other side's
     * owner of now, or, while nobody knows that owner, the latest one. An answer whose proof was cancelled stands no more.
     */
    public static Optional<CaseOwnerAnswer> standing(CaseFacts facts, OwnerRef waitingOwner) {
        OwnerRef other = facts.otherOwnerOrNull();
        return facts.answers().stream().filter(answer -> answer.waitingOwner().equals(waitingOwner))
                .filter(answer -> other == null || answer.otherOwner().equals(other))
                .filter(answer -> hasProof(facts, answer)).max(AS_GIVEN);
    }

    /** {@link #standing}, and nothing while the other side's owner is not known. */
    public static Optional<CaseOwnerAnswer> counting(CaseFacts facts, OwnerRef waitingOwner) {
        return facts.otherOwnerOrNull() == null ? Optional.empty() : standing(facts, waitingOwner);
    }

    /** Whether a decision on this pair needs an answer: both owners are known, differ, and are not both accounts. */
    public static boolean asks(CaseFacts facts) {
        return askedAbout(CasePolicy.presentOwner(facts), facts.otherOwnerOrNull());
    }

    /**
     * Whether a pair of two open intakes goes on holding the one that waits although the first one is gone (property-create
     * PL-47): it stands on evidence on paper that was accepted at the ruling or before, when nobody asked the checker about a part
     * in the other side. Without live evidence there is nothing to hold, and an account confirmed the asset by itself. A first
     * side that has a result is there for good and reads live.
     */
    public static boolean waitsForNewCheck(CaseFacts facts) {
        DuplicateCase row = facts.row();
        if (row.onProperty() || !row.decidedAs(CaseOutcome.SAME_ASSET) || !isRecord(CasePolicy.presentOwner(facts))) {
            return false;
        }
        return !CasePolicy.winner(facts).live() && facts.waitingProofs().stream().filter(OwnerProof::inForce)
                .noneMatch(proof -> proof.getOwnerCheckAt().isAfter(row.getDecidedAt()));
    }

    /** Whether "other person" is what counts about any owner of the waiting intake, a former one included. */
    static boolean otherPersonCounts(CaseFacts facts) {
        return owners(facts).anyMatch(owner -> counting(facts, owner)
                .filter(answer -> answer.answer() == OwnerAnswer.OTHER_PERSON).isPresent());
    }

    /**
     * Whether the pair disputes the home it names (property-create E-15, brokerage-agreement BR-3 (c)): another account
     * confirmed the home of an account, which is for good; "other person" counts about an owner; or nobody has answered yet
     * about somebody whose evidence a manager accepted. A proof shows an owner when it was in force at the decision or was
     * accepted later, and goes on doing so after it dies.
     */
    public static boolean homeDisputed(CaseFacts facts) {
        OwnerRef home = facts.otherOwnerOrNull();
        boolean anotherAccount = home != null && !home.isParty() && shown(facts)
                .anyMatch(owner -> !owner.isParty() && !owner.equals(home));
        return anotherAccount || otherPersonCounts(facts) || shown(facts)
                .anyMatch(owner -> !owner.equals(home) && counting(facts, owner).isEmpty());
    }

    // ==================== the cases of one intake ====================

    /**
     * The answers about somebody who is not the landlord of this intake: their evidence was recorded before an "other person"
     * of another pair said so of the record it names. The target of such an answer is somebody else as well, so the search
     * goes on from it, always with the time of the "other person" it started from. Only what nobody has corrected counts.
     */
    static Set<Long> bindsNothing(List<CaseFacts> ofTheIntake) {
        return ofTheIntake.stream().flatMap(CaseOwnerAnswerPolicy::uncorrected)
                .filter(answer -> answer.answer() == OwnerAnswer.OTHER_PERSON)
                .flatMap(start -> aboutSomebodyElse(start, ofTheIntake).stream())
                .map(CaseOwnerAnswer::id).collect(Collectors.toSet());
    }

    /** What this one "other person" says of the answers of the other pairs. */
    private static Set<CaseOwnerAnswer> aboutSomebodyElse(CaseOwnerAnswer start, List<CaseFacts> ofTheIntake) {
        Map<String, Instant> recordedAt = new HashMap<>();
        ofTheIntake.stream().flatMap(facts -> facts.waitingProofs().stream()).filter(OwnerProof::isPaper)
                .forEach(proof -> recordedAt.put(proof.getId(), proof.evidenceOrNull().recordedAt()));
        List<CaseOwnerAnswer> samePerson = ofTheIntake.stream().flatMap(CaseOwnerAnswerPolicy::uncorrected)
                .filter(CaseOwnerAnswer::samePersonOfTwoRecords)
                .filter(answer -> !answer.caseId().equals(start.caseId())).toList();
        Set<CaseOwnerAnswer> found = new HashSet<>();
        Set<OwnerRef> somebodyElse = new HashSet<>(Set.of(start.otherOwner()));
        boolean more = true;
        while (more) {
            more = false;
            for (CaseOwnerAnswer answer : samePerson) {
                Instant recorded = recordedAt.get(answer.waitingProofId());
                if (somebodyElse.contains(answer.waitingOwner()) && recorded != null && recorded.isBefore(start.answeredAt())) {
                    found.add(answer);
                    more |= somebodyElse.add(answer.otherOwner());
                }
            }
        }
        return found;
    }

    /**
     * The answer that binds the intake to a landlord record (PL-35): of the "same person" about two records that count, the
     * one given first of those that can bind. A repeat has the place of the answer it repeats.
     */
    public static Optional<CaseOwnerAnswer> binding(List<CaseFacts> ofTheIntake) {
        Set<Long> aboutSomebodyElse = bindsNothing(ofTheIntake);
        Optional<OwnerRef> ownHome = ownerOfOwnHome(ofTheIntake);
        CaseOwnerAnswer first = null;
        CaseOwnerAnswer firstPlace = null;
        for (CaseFacts facts : ofTheIntake) {
            if (otherPersonCounts(facts)) {
                continue;
            }
            List<CaseOwnerAnswer> canBind = owners(facts).flatMap(owner -> counting(facts, owner).stream())
                    .filter(CaseOwnerAnswer::samePersonOfTwoRecords)
                    .filter(answer -> !aboutSomebodyElse.contains(answer.id()))
                    .filter(answer -> ownHome.isEmpty() || ownHome.get().equals(answer.otherOwner())).toList();
            for (CaseOwnerAnswer answer : canBind) {
                CaseOwnerAnswer place = firstOfItsRun(facts, answer);
                if (firstPlace == null || AS_GIVEN.compare(place, firstPlace) < 0) {
                    first = answer;
                    firstPlace = place;
                }
            }
        }
        return Optional.ofNullable(first);
    }

    /**
     * Whether "same person" leads from one landlord record to another, directly or through further ones (spec 4.5 step 1 for a
     * lead with a result): each step is the latest answer of its pair about its two owners, and its proof was not cancelled.
     * Whether the other side's owner is still known does not matter. Answers can go round in a circle.
     *
     * @param ofTheLead the pairs in which any intake of the lead waits
     */
    public static boolean leadsTo(OwnerRef from, OwnerRef to, List<CaseFacts> ofTheLead) {
        List<CaseOwnerAnswer> steps = ofTheLead.stream().flatMap(CaseOwnerAnswerPolicy::uncorrected)
                .filter(CaseOwnerAnswer::samePersonOfTwoRecords).toList();
        Set<OwnerRef> reached = new HashSet<>(Set.of(from));
        boolean more = true;
        while (more) {
            more = false;
            for (CaseOwnerAnswer step : steps) {
                if (reached.contains(step.waitingOwner())) {
                    more |= reached.add(step.otherOwner());
                }
            }
        }
        return !from.equals(to) && reached.contains(to);
    }

    /** Whether this pair ties the intake to its other side: the owners are equal, or its answer is the one that binds. */
    public static boolean ties(CaseFacts facts, List<CaseFacts> ofTheIntake) {
        return tiesByEqualOwners(facts) || bindsHere(facts, binding(ofTheIntake));
    }

    /**
     * The pair that stands in the way of a decision, because it ties the intake to another home than the decision names
     * (PL-35). A decision names the home of its pair when the owners are equal, or when it says "same person" of two records
     * and an answer can bind the intake; a pair with an open winner names none.
     *
     * @param decided the pair as it is with the decision and its answer, one of {@code ofTheIntake}
     */
    public static Optional<CaseFacts> tiedToAnotherHome(CaseFacts decided, List<CaseFacts> ofTheIntake) {
        String home = CasePolicy.namedProperty(decided);
        boolean samePerson = decided.canBind() && counting(decided, CasePolicy.presentOwner(decided))
                .filter(CaseOwnerAnswer::samePersonOfTwoRecords).isPresent();
        if (home == null || !samePerson && !tiesByEqualOwners(decided)) {
            return Optional.empty();
        }
        return ofTheIntake.stream().filter(other -> ties(other, ofTheIntake))
                .filter(other -> CasePolicy.namedProperty(other) != null && !CasePolicy.namedProperty(other).equals(home))
                .findFirst();
    }

    /**
     * Whether the evidence in force of the intake is over because of its answers (PL-37): the intake is bound to a record and
     * the next evidence can bind to it, an answer that counts says of the landlord whom the evidence names that they are that
     * very person, and the landlord has no home of their own among the pairs. The rule is one for a new answer, for the
     * answer that binds after a correction and for a repeat, which is asked as if it stood already.
     */
    public static boolean endsEvidence(List<CaseFacts> ofTheIntake, OwnerProof inForceOrNull) {
        Optional<CaseOwnerAnswer> binding = binding(ofTheIntake);
        if (inForceOrNull == null || binding.isEmpty()) {
            return false;
        }
        String target = binding.get().targetPartyIdOrNull();
        boolean canBind = ofTheIntake.stream().anyMatch(facts -> facts.canBind() && bindsHere(facts, binding));
        boolean namesTheTarget = ofTheIntake.stream().flatMap(facts -> counting(facts, inForceOrNull.owner()).stream())
                .anyMatch(answer -> target.equals(answer.targetPartyIdOrNull()));
        return canBind && namesTheTarget && ofTheIntake.stream().filter(facts -> !bindsHere(facts, binding))
                .noneMatch(CaseOwnerAnswerPolicy::tiesByEqualOwners);
    }

    /** The owners of the waiting intake that count for a pair ruled to be one home, once each, in the order of their evidence. */
    public static List<OwnerRef> ownersShown(CaseFacts facts) {
        return shown(facts).toList();
    }

    /**
     * The owners of the waiting intake that a manager has to be asked about in this pair: everybody whom an accepted proof
     * shows and nobody has answered about, and the landlord of accepted evidence in force that the same answer again would
     * end (PL-36). Nobody while the other side's owner is not known.
     */
    public static List<OwnerRef> due(CaseFacts facts, List<CaseFacts> ofTheIntake) {
        OwnerRef other = facts.otherOwnerOrNull();
        if (other == null || !holds(facts)) {
            return List.of();
        }
        Set<OwnerRef> due = new LinkedHashSet<>();
        shown(facts).filter(owner -> askedAbout(owner, other) && counting(facts, owner).isEmpty()).forEach(due::add);
        facts.waitingProofs().stream().filter(OwnerProof::inForce).filter(proof -> repeatEnds(facts, ofTheIntake, proof, proof))
                .map(OwnerProof::owner).forEach(due::add);
        return List.copyOf(due);
    }

    /** Whether the same "same person" once more, spoken of this proof, would end the evidence in force. */
    private static boolean repeatEnds(CaseFacts facts, List<CaseFacts> ofTheIntake, OwnerProof about, OwnerProof inForce) {
        Optional<CaseOwnerAnswer> stands = counting(facts, about.owner()).filter(CaseOwnerAnswer::samePersonOfTwoRecords);
        if (stands.isEmpty() || !inForce.isPaper() || ofTheIntake.stream().noneMatch(item -> sameCase(item, facts))) {
            return false;
        }
        CaseOwnerAnswer latest = stands.get();
        CaseOwnerAnswer repeat = CaseOwnerAnswer.of(Long.MAX_VALUE, latest.caseId(), about.getId(), latest.waitingOwner(),
                latest.otherOwner(), latest.answer(), latest.basis(), latest.answeredByUserId(), latest.answeredAt());
        CaseFacts asked = facts.withAnswer(repeat);
        return endsEvidence(ofTheIntake.stream().map(item -> sameCase(item, facts) ? asked : item).toList(), inForce);
    }

    // ==================== an answer after the decision ====================

    /** What somebody independent of both sides may do with an answer they want to give now (PL-36). */
    public enum Rule {
        /** A first answer, a correction by somebody else, or a repeat that ends accepted evidence. */
        ALLOWED,
        /** Nothing is asked about this owner, or the answer stands already and would change nothing. */
        NO_QUESTION,
        /** Only another manager corrects the answer that stands. */
        BY_ITS_AUTHOR
    }

    /**
     * Whether this answer about the owner whom the proof names may be given (PL-36).
     *
     * @param about         an accepted proof of the waiting intake that was not cancelled
     * @param inForceOrNull the evidence that the waiting intake goes by now
     */
    public static Rule ruleFor(OwnerAnswer answer, String userId, CaseFacts facts, List<CaseFacts> ofTheIntake, OwnerProof about,
                               OwnerProof inForceOrNull) {
        DuplicateCase row = facts.row();
        OwnerRef other = facts.otherOwnerOrNull();
        if (!row.decidedAs(CaseOutcome.SAME_ASSET) || !CasePolicy.notOverBefore(about, row.getDecidedAt())
                || other != null && !askedAbout(about.owner(), other)) {
            return Rule.NO_QUESTION;
        }
        Optional<CaseOwnerAnswer> stands = standing(facts, about.owner());
        if (stands.isEmpty()) {
            return other == null ? Rule.NO_QUESTION : Rule.ALLOWED;
        }
        if (stands.get().answer() == answer) {
            return inForceOrNull != null && inForceOrNull.accepted() && repeatEnds(facts, ofTheIntake, about, inForceOrNull)
                    ? Rule.ALLOWED : Rule.NO_QUESTION;
        }
        return stands.get().answeredByUserId().equals(userId) ? Rule.BY_ITS_AUTHOR : Rule.ALLOWED;
    }

    /** The latest acceptance of the waiting intake for this owner that was not cancelled: what an answer about them speaks of. */
    public static Optional<OwnerProof> latestAcceptance(CaseFacts facts, OwnerRef waitingOwner) {
        return facts.waitingProofs().stream().filter(proof -> proof.owner().equals(waitingOwner))
                .max(Comparator.comparing(OwnerProof::getOwnerCheckAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(OwnerProof::getId));
    }

    /** Whom an answer about this owner speaks of on the other side: the owner of now, else whom the one that stands was about. */
    public static Optional<OwnerRef> otherOwner(CaseFacts facts, OwnerRef waitingOwner) {
        return facts.otherOwnerOrNull() != null ? Optional.of(facts.otherOwnerOrNull())
                : standing(facts, waitingOwner).map(CaseOwnerAnswer::otherOwner);
    }

    /** The landlord records that only an answer still names, because nobody knows the other side's owner now. */
    public static Set<String> storedRecords(CaseFacts facts) {
        return facts.otherOwnerOrNull() != null ? Set.of() : owners(facts).flatMap(owner -> standing(facts, owner).stream())
                .map(CaseOwnerAnswer::otherOwner).filter(OwnerRef::isParty).map(OwnerRef::id).collect(Collectors.toSet());
    }

    /**
     * Whether "other person" ends this evidence, because it corrects a "same person" about two records (PL-37): the evidence
     * was recorded before and names the record that the corrected answer led to, or one that another answer led to from
     * there.
     *
     * @param correctedOrNull the answer that stood until then
     * @param ofTheIntake     the pairs that hold the waiting intake, with the correction among their answers
     */
    public static boolean correctionEnds(CaseOwnerAnswer correction, CaseOwnerAnswer correctedOrNull, List<CaseFacts> ofTheIntake,
                                         OwnerProof inForce) {
        if (correction.answer() != OwnerAnswer.OTHER_PERSON || correctedOrNull == null
                || !correctedOrNull.samePersonOfTwoRecords()
                || !inForce.isPaper() || !inForce.evidenceOrNull().recordedAt().isBefore(correction.answeredAt())) {
            return false;
        }
        return inForce.owner().equals(correction.otherOwner()) || aboutSomebodyElse(correction, ofTheIntake).stream()
                .anyMatch(answer -> answer.otherOwner().equals(inForce.owner()));
    }

    // ==================== parts ====================

    private static boolean askedAbout(OwnerRef oneOrNull, OwnerRef otherOrNull) {
        return oneOrNull != null && otherOrNull != null && !oneOrNull.equals(otherOrNull)
                && (oneOrNull.isParty() || otherOrNull.isParty());
    }

    private static boolean tiesByEqualOwners(CaseFacts facts) {
        return holds(facts) && OwnerRef.same(CasePolicy.presentOwner(facts), facts.otherOwnerOrNull()) && !otherPersonCounts(facts);
    }

    private static boolean bindsHere(CaseFacts facts, Optional<CaseOwnerAnswer> binding) {
        return binding.isPresent() && binding.get().caseId().equals(facts.row().getId());
    }

    private static boolean sameCase(CaseFacts one, CaseFacts other) {
        return one.row().getId().equals(other.row().getId());
    }

    /**
     * Whose home the latest accepted evidence of the intake named: the owner of the other side of a pair that holds, without
     * an "other person" that counts there. No answer leads the landlord away from it to another record.
     */
    private static Optional<OwnerRef> ownerOfOwnHome(List<CaseFacts> ofTheIntake) {
        return ofTheIntake.stream().filter(facts -> facts.otherOwnerOrNull() != null && holds(facts) && !otherPersonCounts(facts))
                .flatMap(facts -> facts.waitingProofs().stream()
                        .filter(proof -> proof.isPaper() && proof.owner().equals(facts.otherOwnerOrNull())))
                .max(Comparator.comparing((OwnerProof proof) -> proof.evidenceOrNull().recordedAt()).thenComparing(OwnerProof::getId))
                .map(OwnerProof::owner);
    }

    /** The first of the unbroken run of equal answers about the same two owners that ends with this one. */
    private static CaseOwnerAnswer firstOfItsRun(CaseFacts facts, CaseOwnerAnswer answer) {
        List<CaseOwnerAnswer> aboutThem = facts.answers().stream().filter(other -> aboutTheSameTwo(answer, other))
                .filter(other -> hasProof(facts, other)).sorted(AS_GIVEN).toList();
        CaseOwnerAnswer first = answer;
        for (CaseOwnerAnswer other : aboutThem.reversed()) {
            if (other.answer() != answer.answer()) {
                return first;
            }
            first = other;
        }
        return first;
    }

    /** The answers of a pair that are the latest about their two owners, their proofs not cancelled. */
    private static Stream<CaseOwnerAnswer> uncorrected(CaseFacts facts) {
        List<CaseOwnerAnswer> valid = facts.answers().stream().filter(answer -> hasProof(facts, answer)).toList();
        return valid.stream().filter(answer -> valid.stream().filter(other -> aboutTheSameTwo(answer, other))
                .noneMatch(other -> AS_GIVEN.compare(answer, other) < 0));
    }

    private static boolean aboutTheSameTwo(CaseOwnerAnswer one, CaseOwnerAnswer other) {
        return one.waitingOwner().equals(other.waitingOwner()) && one.otherOwner().equals(other.otherOwner());
    }

    private static boolean hasProof(CaseFacts facts, CaseOwnerAnswer answer) {
        return facts.waitingProofs().stream().anyMatch(proof -> proof.getId().equals(answer.waitingProofId()));
    }

    /** The owners the answers of a pair speak of, once each. */
    private static Stream<OwnerRef> owners(CaseFacts facts) {
        return facts.answers().stream().map(CaseOwnerAnswer::waitingOwner).distinct();
    }

    /** The owners whom the accepted proofs of the waiting intake show to the ruling, once each. */
    private static Stream<OwnerRef> shown(CaseFacts facts) {
        Instant decidedAt = facts.row().getDecidedAt();
        return facts.waitingProofs().stream().filter(proof -> CasePolicy.notOverBefore(proof, decidedAt)).map(OwnerProof::owner)
                .distinct();
    }

    /** A reader that gives no sides asks only for the pairs that name the home it reads about. */
    private static boolean namesHome(CaseFacts facts) {
        return facts.row().onProperty() || facts.side() == null || CasePolicy.winner(facts).completed();
    }

    private static boolean isRecord(OwnerRef ownerOrNull) {
        return ownerOrNull != null && ownerOrNull.isParty();
    }
}
