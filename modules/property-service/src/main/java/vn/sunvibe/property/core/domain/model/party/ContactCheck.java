package vn.sunvibe.property.core.domain.model.party;

import java.time.Instant;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * The facts of a call to the landlord or a meeting with them (property-create paper-owner spec 4.4).
 *
 * @param numbersUsed the numbers called, in the order of the enum; empty for a check in person, never null
 * @param questionVersion the version of the check questions that were asked
 */
public record ContactCheck(Instant contactedAt, CheckMethod method, Set<CheckNumber> numbersUsed, LeadSender leadSentBy,
                           String questionVersion) {

    public ContactCheck {
        if (contactedAt == null) {
            throw new IllegalArgumentException("Contacted at is required.");
        }
        if (method == null) {
            throw new IllegalArgumentException("Check method is required.");
        }
        if (numbersUsed == null || (method == CheckMethod.CALL && numbersUsed.isEmpty())) {
            throw new IllegalArgumentException("Numbers used is required.");
        }
        if (method == CheckMethod.IN_PERSON && !numbersUsed.isEmpty()) {
            throw new IllegalArgumentException("A check in person has no number.");
        }
        if (leadSentBy == null) {
            throw new IllegalArgumentException("Lead sent by is required.");
        }
        if (questionVersion == null || questionVersion.isBlank()) {
            throw new IllegalArgumentException("Question version is required.");
        }
        EnumSet<CheckNumber> inOrder = EnumSet.noneOf(CheckNumber.class);
        inOrder.addAll(numbersUsed);
        numbersUsed = Collections.unmodifiableSet(inOrder);
    }
}
