package vn.sunvibe.property.core.domain.policy.intake;

import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseOwnerAnswer;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * How a duplicate case reads now (property-create intake spec 4.10). Who owns what is read each time, never stored, so a
 * later checked proof by another account gets the other row of the decision table. An OPEN case with a dead side reads
 * closed everywhere, and a DECIDED case stays decided, because its ruling binds.
 */
public final class CasePolicy {

    private CasePolicy() {
    }

    /** What a case means now. */
    public enum Reading {
        /** Undecided, with both sides live. */
        OPEN,
        /** An exit ended it, or a side died before a decision. */
        CLOSED,
        /** Decided, and it stops nothing now. */
        RELEASED,
        /** A SAME_ASSET decision holds the waiting intake. */
        WAITING,
        /** A SAME_ASSET decision names the property the waiting intake must link to. */
        FORCED
    }

    /**
     * One intake side of a case.
     *
     * @param live                   open, with a live source and proof, on the pair's scope; a COMPLETED winner is live too
     * @param completed              the row is COMPLETED
     * @param checkedOwnerOrNull     whom its live proof names, when that proof is accepted
     * @param resultPropertyIdOrNull its result, when COMPLETED
     */
    public record Side(String intakeId, boolean live, boolean completed, OwnerRef checkedOwnerOrNull,
                       String resultPropertyIdOrNull) {
    }

    /**
     * A case with what it needs to be read.
     *
     * @param side                the side of {@code intake_id}
     * @param candidateOrNull     the side of {@code candidate_intake_id}
     * @param propertyOwnerOrNull the owner of the property the case names, directly or as a completed winner's result
     * @param otherOwnerOrNull    the owner of the side that the intake waits for (property-create paper-owner spec 4.10): the
     *                            owner of the home, or whom the evidence of an open winner names; null when nobody knows
     *                            them, and where the pair does not hold
     * @param waitingProofs       the proofs of the waiting intake that are accepted and not cancelled; what else is given
     *                            is left out
     * @param answers             what managers said about the two owners, in the order in which they said it
     * @param canBind             an answer can bind the waiting intake (PL-37): its row is the lead's current open one, on
     *                            the selection of the case, and the lead has no completed result
     */
    public record CaseFacts(DuplicateCase row, Side side, Side candidateOrNull, OwnerRef propertyOwnerOrNull,
                            OwnerRef otherOwnerOrNull, List<OwnerProof> waitingProofs, List<CaseOwnerAnswer> answers,
                            boolean canBind) {

        public CaseFacts {
            String waiting = waitingIntake(row);
            waitingProofs = waitingProofs.stream().filter(proof -> waiting.equals(proof.getIntakeId()) && proof.accepted())
                    .toList();
            answers = answers.stream().sorted(CaseOwnerAnswerPolicy.AS_GIVEN).toList();
        }

        /** A case that nobody is asked about: the owners of both sides are accounts. */
        public CaseFacts(DuplicateCase row, Side side, Side candidateOrNull, OwnerRef propertyOwnerOrNull) {
            this(row, side, candidateOrNull, propertyOwnerOrNull, propertyOwnerOrNull, List.of(), List.of(), false);
        }

        /**
         * A decided case as the home it names reads it, whatever became of its sides (property-create paper-owner spec 4.10,
         * second table).
         *
         * @param proofs  the proofs of the waiting intake's lead
         * @param answers what managers said about the two owners; without them only {@link CaseOwnerAnswerPolicy#recordOnASide}
         *                may be asked
         */
        public static CaseFacts ofHome(DuplicateCase row, List<OwnerProof> proofs, List<CaseOwnerAnswer> answers,
                                       OwnerRef homeOwnerOrNull) {
            return new CaseFacts(row, null, null, homeOwnerOrNull, homeOwnerOrNull, proofs, answers, false);
        }

        CaseFacts withAnswer(CaseOwnerAnswer answer) {
            return new CaseFacts(row, side, candidateOrNull, propertyOwnerOrNull, otherOwnerOrNull, waitingProofs,
                    Stream.concat(answers.stream(), Stream.of(answer)).toList(), canBind);
        }
    }

    public static Reading read(CaseFacts facts) {
        DuplicateCase row = facts.row();
        if (row.getStatus() == CaseStatus.CLOSED) {
            return Reading.CLOSED;
        }
        if (row.getStatus() == CaseStatus.OPEN) {
            return sidesLive(facts) ? Reading.OPEN : Reading.CLOSED;
        }
        if (row.getOutcome() == CaseOutcome.DIFFERENT_ASSET) {
            return Reading.RELEASED;
        }
        if (row.onProperty()) {
            return byOwner(facts);
        }
        Side winner = winner(facts);
        if (winner.completed()) {
            return byOwner(facts);
        }
        return winner.live() || CaseOwnerAnswerPolicy.waitsForNewCheck(facts) ? Reading.WAITING : Reading.RELEASED;
    }

    /**
     * {@link #read}, with the other pairs the intake waits in (property-create paper-owner spec 4.10, line 6): once it is tied
     * to one home, a pair whose two records are one person holds it no more. The duplicate gate of a create or a link reads a
     * pair alone, because this never leads past a ruling to a new home.
     *
     * @param ofTheIntake the decided SAME_ASSET cases that wait on this intake with its selection of now, this one included
     */
    public static Reading readAmong(CaseFacts facts, List<CaseFacts> ofTheIntake) {
        Reading alone = read(facts);
        if (alone != Reading.WAITING || !facts.canBind() || namedProperty(facts) == null
                || CaseOwnerAnswerPolicy.otherPersonCounts(facts)) {
            return alone;
        }
        boolean samePerson = CaseOwnerAnswerPolicy.counting(facts, presentOwner(facts))
                .filter(CaseOwnerAnswer::samePersonOfTwoRecords).isPresent();
        boolean tiedElsewhere = samePerson && ofTheIntake.stream()
                .filter(other -> !other.row().getId().equals(facts.row().getId()))
                .anyMatch(other -> CaseOwnerAnswerPolicy.ties(other, ofTheIntake));
        return tiedElsewhere ? Reading.RELEASED : alone;
    }

    /** The intake a SAME_ASSET decision can hold: the case's intake, or the loser of an intake pair. */
    public static String waitingIntake(DuplicateCase row) {
        if (row.onProperty() || !row.getIntakeId().equals(row.getProceedingIntakeId())) {
            return row.getIntakeId();
        }
        return row.getCandidateIntakeId();
    }

    /** The scope with which the waiting intake stands in the case. */
    public static String waitingScope(DuplicateCase row) {
        return waitingIntake(row).equals(row.getIntakeId()) ? row.getScopeHash() : row.getCandidateScopeHash();
    }

    /**
     * Whether a decision shows another owner of the property it names (brokerage-agreement BR-3 (c), E-15; SV-215): it is
     * a SAME_ASSET decision, and its waiting intake has an accepted proof of an account or a landlord record other than the
     * property's owner (any owner when the property's is not known) that was in force when the manager ruled or was confirmed
     * after: neither withdrawn nor voided before the decision, a time equal to it counting as in force. Once shown it stays,
     * also after that proof or its lead dies, until a separate flow exists; a proof that died before the decision showed
     * nothing to the ruling.
     *
     * @param proofs the proofs of the waiting intake's lead; only the waiting intake's own count
     */
    public static boolean showsAnotherOwner(DuplicateCase row, List<OwnerProof> proofs,
                                            OwnerRef propertyOwnerOrNull) {
        if (row.getStatus() != CaseStatus.DECIDED || row.getOutcome() != CaseOutcome.SAME_ASSET) {
            return false;
        }
        String waiting = waitingIntake(row);
        Instant decidedAt = row.getDecidedAt();
        return proofs.stream().anyMatch(proof -> waiting.equals(proof.getIntakeId())
                && proof.accepted() && !OwnerRef.same(proof.owner(), propertyOwnerOrNull)
                && notOverBefore(proof, decidedAt));
    }

    /** Whether the proof was in force at the decision or was made after it; a time equal to the decision counts as in force. */
    static boolean notOverBefore(OwnerProof proof, Instant decidedAt) {
        return notBefore(proof.getWithdrawnAt(), decidedAt) && notBefore(proof.getVoidedAt(), decidedAt);
    }

    private static boolean notBefore(Instant atOrNull, Instant decidedAt) {
        return atOrNull == null || !atOrNull.isBefore(decidedAt);
    }

    /** The property the case names: its candidate, or a completed winner's result; null while a winner is open. */
    public static String namedProperty(CaseFacts facts) {
        if (facts.row().onProperty()) {
            return facts.row().getCandidatePropertyId();
        }
        return facts.row().getProceedingIntakeId() == null ? null : winner(facts).resultPropertyIdOrNull();
    }

    /** The same-user property of the earliest decision, by decided_at, then id; later rows bind nothing. */
    public static Optional<String> forcedProperty(List<CaseFacts> cases) {
        return cases.stream().filter(facts -> read(facts) == Reading.FORCED)
                .min(Comparator.comparing((CaseFacts facts) -> facts.row().getDecidedAt())
                        .thenComparing(facts -> facts.row().getId()))
                .map(CasePolicy::namedProperty);
    }

    /**
     * Whether a ruling on this home itself forces the intake to it now (property-create intake spec 4.10, SP-6). Such a ruling answers
     * every other question about the two. A pair of intakes whose winner completed there does not: that manager compared two leads.
     *
     * @param cases the cases of the intake on its selection
     */
    public static boolean forcedByRulingOnHome(List<CaseFacts> cases, String propertyId) {
        return cases.stream().anyMatch(facts -> facts.row().onProperty() && propertyId.equals(facts.row().getCandidatePropertyId())
                && read(facts) == Reading.FORCED);
    }

    /** What the block shows; CLOSED readings count as no case. */
    public static CaseState caseState(List<Reading> readings) {
        if (readings.contains(Reading.OPEN)) {
            return CaseState.OPEN;
        }
        if (readings.contains(Reading.WAITING)) {
            return CaseState.WAITING;
        }
        return readings.contains(Reading.RELEASED) || readings.contains(Reading.FORCED) ? CaseState.DECIDED
                : CaseState.NONE;
    }

    private static boolean sidesLive(CaseFacts facts) {
        return facts.side().live() && (facts.candidateOrNull() == null || facts.candidateOrNull().live());
    }

    /** The pair names a home: what stops or forces the waiting intake there. */
    private static Reading byOwner(CaseFacts facts) {
        Side waiting = waiting(facts);
        if (!waiting.live() || waiting.checkedOwnerOrNull() == null) {
            return Reading.RELEASED;
        }
        if (CaseOwnerAnswerPolicy.recordOnASide(facts) && CaseOwnerAnswerPolicy.otherPersonCounts(facts)) {
            return Reading.WAITING;
        }
        return OwnerRef.same(waiting.checkedOwnerOrNull(), facts.propertyOwnerOrNull()) ? Reading.FORCED : Reading.WAITING;
    }

    /** Whom the live, accepted proof of the waiting intake names; null without one, and for a reader that gives no sides. */
    public static OwnerRef presentOwner(CaseFacts facts) {
        Side waiting = facts.side() == null ? null : waiting(facts);
        return waiting == null ? null : waiting.checkedOwnerOrNull();
    }

    private static Side waiting(CaseFacts facts) {
        return waitingIntake(facts.row()).equals(facts.side().intakeId()) ? facts.side() : facts.candidateOrNull();
    }

    /** Whether the decided pair waits for another intake that is still open. */
    public static boolean openWinnerLive(CaseFacts facts) {
        return facts.row().getProceedingIntakeId() != null && !winner(facts).completed() && winner(facts).live();
    }

    /** The side that proceeds, for a decided pair of intakes only. */
    static Side winner(CaseFacts facts) {
        return facts.row().getProceedingIntakeId().equals(facts.side().intakeId()) ? facts.side()
                : facts.candidateOrNull();
    }
}
