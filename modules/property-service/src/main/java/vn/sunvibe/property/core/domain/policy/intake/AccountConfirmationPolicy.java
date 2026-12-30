package vn.sunvibe.property.core.domain.policy.intake;

import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Whether an account that confirmed a lead before it went to paper can still stop what staff do there (property-create
 * paper-owner spec 4.7, PL-43, PL-48, PL-49). It reads every proof of the lead and every answer that the landlord on paper gave
 * about those accounts; an account's own tries change nothing here.
 */
public final class AccountConfirmationPolicy {

    /** What the withdrawal of an account is worth on a lead. */
    public enum Say {
        /** The lead has no evidence on paper, the account never confirmed there, or a refusal is the last word on it. */
        NONE,
        /** The landlord on paper has agreed that it does not count any more. */
        ENDED,
        HAS
    }

    private static final Comparator<OldConfirmationAnswer> STORED =
            Comparator.comparing(OldConfirmationAnswer::recordedAt).thenComparing(OldConfirmationAnswer::id);

    private AccountConfirmationPolicy() {
    }

    /**
     * Whether this answer is a yes that still ends what those accounts can do: the evidence it was given with waits or was
     * accepted and not cancelled, the lead's latest evidence names the same landlord, nobody said no or was in doubt since, and
     * no evidence of the lead turned out to be about the wrong person after the call.
     */
    public static boolean holds(OldConfirmationAnswer answer, List<OwnerProof> proofs, List<OldConfirmationAnswer> answers) {
        if (answer.answer() != OldConfirmationReply.AGREED) {
            return false;
        }
        boolean stands = onPaper(proofs).filter(proof -> proof.getId().equals(answer.proofId()))
                .filter(proof -> proof.waitsForCheck() || proof.accepted())
                .anyMatch(proof -> proof.owner().equals(latestOnPaper(proofs).orElseThrow().owner()));
        boolean undone = answers.stream().anyMatch(later -> later.answer() != OldConfirmationReply.AGREED
                && STORED.compare(later, answer) > 0);
        Instant doubtedAt = personDoubtedAtOrNull(proofs);
        return stands && !undone && (doubtedAt == null || !doubtedAt.isAfter(answer.contactedAtOrNull()));
    }

    /** The yes that ends what those accounts can do now, the one stored last if there are several. */
    public static Optional<OldConfirmationAnswer> latestYes(List<OwnerProof> proofs, List<OldConfirmationAnswer> answers) {
        return answers.stream().filter(answer -> holds(answer, proofs, answers)).max(STORED);
    }

    /** The evidence on paper that was recorded last, whatever became of it. */
    public static Optional<OwnerProof> latestOnPaper(List<OwnerProof> proofs) {
        return onPaper(proofs).max(Comparator.comparing((OwnerProof proof) -> proof.evidenceOrNull().recordedAt())
                .thenComparing(OwnerProof::getId));
    }

    /**
     * When evidence of this lead last turned out to be about the wrong person: refused for the person, or an acceptance that
     * was cancelled. Whatever its landlord record: a new landlord who is refused comes back under another one.
     */
    public static Instant personDoubtedAtOrNull(List<OwnerProof> proofs) {
        return onPaper(proofs).flatMap(proof -> Stream.of(refusedForThePersonAtOrNull(proof),
                proof.evidenceOrNull().cancelledAtOrNull())).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    }

    private static Instant refusedForThePersonAtOrNull(OwnerProof proof) {
        PaperRefusalReason reason = proof.evidenceOrNull().refusalReasonOrNull();
        return reason == PaperRefusalReason.OTHER_PERSON || reason == PaperRefusalReason.LANDLORD_DENIED
                ? proof.getOwnerCheckAt() : null;
    }

    /** A yes ends what the account confirmed until then, so a confirmation after it counts again. */
    public static Say say(String userId, List<OwnerProof> proofs, List<OldConfirmationAnswer> answers) {
        List<OwnerProof> ofAccount = proofs.stream().filter(proof -> userId.equals(proof.getUserId())).toList();
        boolean heard = onPaper(proofs).findAny().isPresent() && !ofAccount.isEmpty()
                && lastCheck(ofAccount).map(proof -> proof.getOwnerCheck() != OwnerCheckState.REFUSED).orElse(true);
        if (!heard) {
            return Say.NONE;
        }
        Instant confirmedAt = ofAccount.stream().map(OwnerProof::getConfirmedAt).max(Comparator.naturalOrder()).orElseThrow();
        boolean ended = answers.stream().filter(answer -> !answer.recordedAt().isBefore(confirmedAt))
                .anyMatch(answer -> holds(answer, proofs, answers));
        return ended ? Say.ENDED : Say.HAS;
    }

    public static boolean anyHasSay(List<OwnerProof> proofs, List<OldConfirmationAnswer> answers) {
        return accounts(proofs).anyMatch(userId -> say(userId, proofs, answers) == Say.HAS);
    }

    /**
     * Whether a manager had checked an account of the lead and none refused it since. A yes does not change that: the next one
     * needs a meeting as the first did.
     */
    public static boolean managerChecked(List<OwnerProof> proofs) {
        return accounts(proofs).filter(userId -> say(userId, proofs, List.of()) != Say.NONE)
                .anyMatch(userId -> lastCheck(proofs.stream().filter(proof -> userId.equals(proof.getUserId())).toList())
                        .isPresent());
    }

    /**
     * The last word of a manager on an account: about the account, so it holds for its older requests too. A check that was only
     * started is no word yet, though it has a time.
     */
    private static Optional<OwnerProof> lastCheck(List<OwnerProof> ofAccount) {
        return ofAccount.stream().filter(proof -> proof.getOwnerCheck() != OwnerCheckState.REQUIRED)
                .max(Comparator.comparing(OwnerProof::getOwnerCheckAt).thenComparing(OwnerProof::getId));
    }

    private static Stream<String> accounts(List<OwnerProof> proofs) {
        return proofs.stream().map(OwnerProof::getUserId).filter(Objects::nonNull).distinct();
    }

    private static Stream<OwnerProof> onPaper(List<OwnerProof> proofs) {
        return proofs.stream().filter(OwnerProof::isPaper);
    }
}
