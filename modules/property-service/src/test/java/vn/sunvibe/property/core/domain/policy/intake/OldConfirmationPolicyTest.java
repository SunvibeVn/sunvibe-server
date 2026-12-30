package vn.sunvibe.property.core.domain.policy.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationAnswer;
import vn.sunvibe.property.core.domain.model.intake.OldConfirmationReply;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperRefusalReason;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.CheckNumber;
import vn.sunvibe.property.core.domain.policy.intake.OldConfirmationPolicy.AnswerInput;
import vn.sunvibe.property.core.domain.policy.party.PaperCheckPolicy.LeadPhone;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.A;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.B;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.U;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.V;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.accepted;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.account;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.at;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.cancelled;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.checked;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.doubt;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.no;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.refused;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.waiting;
import static vn.sunvibe.property.core.domain.policy.intake.LeadProofs.yes;

/** Which call is enough for a landlord's answer about old confirmations (property-create paper-owner spec 4.7, PL-49). */
class OldConfirmationPolicyTest {

    private static final Instant NOW = at(100);
    /** A lead's phone that counts, unless the landlord did not send the lead; the record has another one. */
    private static final LeadPhone USABLE = new LeadPhone(true, false, false, false, false);
    private static final LeadPhone UNKNOWN = new LeadPhone(false, false, false, false, false);

    // ==================== the call ====================

    @Test
    void violations_eachField() {
        assertEquals(List.of(), violations(yesByCall("LANDLORD", CheckNumber.LEAD_PHONE), USABLE));
        assertEquals(List.of(), violations(yesByCall("OTHER_NOT_STAFF", CheckNumber.ORIGINAL_DOCUMENT_PHONE), USABLE),
                "the number of the original needs no sender");
        assertEquals(List.of(), violations(yesInPerson(NOW), USABLE));

        for (String sender : List.of("OTHER_NOT_STAFF", "STAFF")) {
            assertEquals(List.of("numbersUsed"), violations(yesByCall(sender, CheckNumber.LEAD_PHONE), USABLE), sender);
        }
        assertEquals(List.of("numbersUsed"), violations(yesByCall("LANDLORD", CheckNumber.LANDLORD_PHONE), USABLE),
                "the phone that a Sale typed is no independent number");
        for (LeadPhone phone : List.of(new LeadPhone(true, true, false, false, false),
                new LeadPhone(true, false, true, false, false), new LeadPhone(true, false, false, true, false))) {
            assertEquals(List.of("numbersUsed"), violations(yesByCall("LANDLORD", CheckNumber.LEAD_PHONE), phone), phone.toString());
        }
        assertEquals(List.of("numbersUsed"), violations(yesByCall("LANDLORD"), USABLE), "an empty list");
        assertEquals(List.of("numbersUsed"), violations(
                new AnswerInput(OldConfirmationReply.AGREED, CheckMethod.CALL, NOW, null, "LANDLORD"), USABLE), "no list");
        assertEquals(List.of("numbersUsed"), violations(
                new AnswerInput(OldConfirmationReply.AGREED, CheckMethod.IN_PERSON, NOW, Set.of(), "LANDLORD"), USABLE),
                "a meeting has no list, not even an empty one");
        assertEquals(List.of("method", "contactedAt", "numbersUsed"), OldConfirmationPolicy.violations(
                new AnswerInput(OldConfirmationReply.AGREED, CheckMethod.CALL, NOW.plusSeconds(1), Set.of(), "LANDLORD"), USABLE, NOW,
                null, true), "every field at once, in the order of the body");
    }

    /** Nobody can say anything about the lead's phone: a yes that rests on it alone is refused, and no field of it is wrong. */
    @Test
    void violations_leadPhoneUnknown() {
        AnswerInput onIt = yesByCall("LANDLORD", CheckNumber.LEAD_PHONE, CheckNumber.LANDLORD_PHONE);
        assertEquals(List.of(), violations(onIt, UNKNOWN));
        assertTrue(OldConfirmationPolicy.restsOnUnknownPhone(onIt, UNKNOWN));
        assertFalse(OldConfirmationPolicy.restsOnUnknownPhone(onIt, USABLE));
        assertFalse(OldConfirmationPolicy.restsOnUnknownPhone(yesInPerson(NOW), UNKNOWN));
        assertFalse(OldConfirmationPolicy.restsOnUnknownPhone(noByCall(NOW, CheckNumber.LEAD_PHONE), UNKNOWN));

        AnswerInput withOriginal = yesByCall("LANDLORD", CheckNumber.LEAD_PHONE, CheckNumber.ORIGINAL_DOCUMENT_PHONE);
        assertEquals(List.of(), violations(withOriginal, UNKNOWN));
        assertFalse(OldConfirmationPolicy.restsOnUnknownPhone(withOriginal, UNKNOWN));
        AnswerInput sentByAnother = yesByCall("OTHER_NOT_STAFF", CheckNumber.LEAD_PHONE);
        assertEquals(List.of("numbersUsed"), violations(sentByAnother, UNKNOWN), "it would not serve if it were known");
        assertFalse(OldConfirmationPolicy.restsOnUnknownPhone(sentByAnother, UNKNOWN));
    }

    @Test
    void violations_atTheEdges() {
        Duration tick = Duration.of(1, ChronoUnit.MICROS);
        for (OldConfirmationReply reply : List.of(OldConfirmationReply.AGREED, OldConfirmationReply.NOT_AGREED)) {
            Instant dayAgo = NOW.minus(Duration.ofHours(24));
            for (Instant fits : List.of(NOW, dayAgo)) {
                assertEquals(List.of(), violations(inPerson(reply, fits), USABLE), reply + " at " + fits);
            }
            for (Instant wrong : List.of(NOW.plus(tick), dayAgo.minus(tick))) {
                assertEquals(List.of("contactedAt"), violations(inPerson(reply, wrong), USABLE), reply + " at " + wrong);
            }
        }

        assertNull(OldConfirmationPolicy.callAfterOrNull(List.of(accepted("p1", A, 20, 30)), List.of(), null, null),
                "the call of the evidence itself is none of these times");
        Map<String, Instant> eachAlone = Map.of(
                "the last confirmation of an account", callAfter(List.of(accepted("p1", A, 20, 90), account("u1", U, 3),
                        account("v1", V, 7)), List.of()),
                "the last withdrawal that staff recorded", OldConfirmationPolicy.callAfterOrNull(paper(), List.of(), at(7), null),
                "the landlord's last stop of everything", OldConfirmationPolicy.callAfterOrNull(paper(), List.of(), null, at(7)),
                "the call of a no", callAfter(paper(), List.of(no(1, "p1", 7, 9), no(2, "p1", 6, 11))),
                "the storing of a doubt", callAfter(paper(), List.of(doubt(1, "p1", 5), doubt(2, "p1", 7))),
                "evidence refused for the person", callAfter(List.of(accepted("p1", A, 1, 2),
                        refused("p2", B, 3, 7, PaperRefusalReason.OTHER_PERSON)), List.of()),
                "a cancelled acceptance", callAfter(List.of(accepted("p1", A, 1, 2), cancelled("p2", A, 3, 4, 7)), List.of()),
                "the storing of the latest yes that holds", callAfter(paper(), List.of(yes(1, "p1", 4, 5), yes(2, "p1", 6, 7))));
        eachAlone.forEach((name, time) -> {
            assertEquals(at(7), time, name);
            assertEquals(List.of("contactedAt"), after(yesInPerson(at(7)), time), name);
            assertEquals(List.of(), after(yesInPerson(at(7).plus(tick)), time), name);
            assertEquals(List.of(), after(inPerson(OldConfirmationReply.NOT_AGREED, at(7)), time), "a no may be older: " + name);
        });

        assertEquals(at(9), OldConfirmationPolicy.callAfterOrNull(List.of(accepted("p1", A, 1, 2), account("u1", U, 3)),
                List.of(yes(1, "p1", 4, 5), no(2, "p1", 6, 8)), at(7), at(9)), "the latest of them");
        assertEquals(at(6), callAfter(paper(), List.of(yes(1, "p1", 4, 7), no(2, "p1", 6, 8))),
                "a yes that holds no more says nothing, and a no counts by its call");
        assertNull(callAfter(List.of(refused("p1", A, 1, 7, PaperRefusalReason.DOCUMENT_MISSING)), List.of()),
                "a refusal for the paper");
    }

    /** An account that repeats its try would else keep the landlord's answer from ever being stored. */
    @Test
    void violations_accountsTry_isNone() {
        OwnerProof tried = account("u1", U, 3);
        tried.withdraw(at(90));

        Instant callAfter = callAfter(List.of(accepted("p1", A, 20, 30), tried), List.of());

        assertEquals(at(3), callAfter);
        assertEquals(List.of(), after(yesInPerson(at(80)), callAfter));
    }

    /** It only gives those accounts back what they could do. */
    @Test
    void violations_no_asksLess() {
        for (CheckNumber number : CheckNumber.values()) {
            for (LeadPhone phone : List.of(USABLE, UNKNOWN, new LeadPhone(true, true, true, true, true))) {
                assertEquals(List.of(), OldConfirmationPolicy.violations(noByCall(NOW, number), phone, NOW, at(200), true),
                        number + " " + phone);
            }
        }
        assertEquals(List.of("numbersUsed"), violations(noByCall(NOW), USABLE), "a call names its number");
        assertEquals(List.of("numbersUsed"), violations(
                new AnswerInput(OldConfirmationReply.NOT_AGREED, CheckMethod.CALL, NOW, null, "NOT_ASKED"), USABLE));
    }

    @Test
    void violations_managerChecked_needsAMeeting() {
        AnswerInput call = yesByCall("LANDLORD", CheckNumber.LEAD_PHONE, CheckNumber.ORIGINAL_DOCUMENT_PHONE);
        boolean checked = AccountConfirmationPolicy.managerChecked(List.of(waiting("p1", A, 20), checked(account("u1", U, 1), 5)));

        assertEquals(List.of("method"), OldConfirmationPolicy.violations(call, USABLE, NOW, null, checked));
        assertEquals(List.of(), OldConfirmationPolicy.violations(yesInPerson(NOW), USABLE, NOW, null, checked));
        assertEquals(List.of(), OldConfirmationPolicy.violations(noByCall(NOW, CheckNumber.LANDLORD_PHONE), USABLE, NOW, null, checked));
    }

    // ==================== the fields ====================

    @Test
    void misfits_eachAnswer() {
        Set<CheckNumber> numbers = Set.of(CheckNumber.LEAD_PHONE);
        for (OldConfirmationReply reply : List.of(OldConfirmationReply.AGREED, OldConfirmationReply.NOT_AGREED)) {
            assertEquals(List.of(), misfits(reply, CheckMethod.CALL, NOW, numbers, "LANDLORD"));
            assertEquals(List.of(), misfits(reply, CheckMethod.CALL, NOW, null, "STAFF"), "the numbers are asked with the call");
            assertEquals(List.of("method", "contactedAt"), misfits(reply, null, null, numbers, "LANDLORD"));
        }
        assertEquals(List.of("leadSentBy"), misfits(OldConfirmationReply.AGREED, CheckMethod.CALL, NOW, numbers, "NOT_ASKED"));
        assertEquals(List.of(), misfits(OldConfirmationReply.NOT_AGREED, CheckMethod.CALL, NOW, numbers, "NOT_ASKED"));

        for (String sender : List.of("STAFF", "NOT_ASKED")) {
            assertEquals(List.of(), misfits(OldConfirmationReply.IN_DOUBT, null, null, null, sender));
        }
        assertEquals(List.of("method", "contactedAt", "numbersUsed", "leadSentBy"),
                misfits(OldConfirmationReply.IN_DOUBT, CheckMethod.CALL, NOW, Set.of(), "LANDLORD"));
        assertEquals(List.of("leadSentBy"), misfits(OldConfirmationReply.IN_DOUBT, null, null, null, "OTHER_NOT_STAFF"));
    }

    // ==================== fixtures ====================

    private static List<String> violations(AnswerInput input, LeadPhone leadPhone) {
        return OldConfirmationPolicy.violations(input, leadPhone, NOW, null, false);
    }

    private static List<String> after(AnswerInput input, Instant callAfter) {
        return OldConfirmationPolicy.violations(input, USABLE, NOW, callAfter, false);
    }

    private static Instant callAfter(List<OwnerProof> ofLead, List<OldConfirmationAnswer> answers) {
        return OldConfirmationPolicy.callAfterOrNull(ofLead, answers, null, null);
    }

    /** Accepted evidence alone: what its call says is no time that a yes has to come after. */
    private static List<OwnerProof> paper() {
        return List.of(accepted("p1", A, 1, 2));
    }

    private static List<String> misfits(OldConfirmationReply reply, CheckMethod method, Instant contactedAt,
                                        Set<CheckNumber> numbers, String sender) {
        return new ArrayList<>(OldConfirmationPolicy.misfits(new AnswerInput(reply, method, contactedAt, numbers, sender)));
    }

    private static AnswerInput yesByCall(String sender, CheckNumber... numbers) {
        return new AnswerInput(OldConfirmationReply.AGREED, CheckMethod.CALL, NOW, Set.of(numbers), sender);
    }

    private static AnswerInput noByCall(Instant contactedAt, CheckNumber... numbers) {
        return new AnswerInput(OldConfirmationReply.NOT_AGREED, CheckMethod.CALL, contactedAt, Set.of(numbers), "NOT_ASKED");
    }

    private static AnswerInput yesInPerson(Instant contactedAt) {
        return inPerson(OldConfirmationReply.AGREED, contactedAt);
    }

    private static AnswerInput inPerson(OldConfirmationReply reply, Instant contactedAt) {
        return new AnswerInput(reply, CheckMethod.IN_PERSON, contactedAt, null, "LANDLORD");
    }
}
