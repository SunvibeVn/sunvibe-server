package vn.sunvibe.property.core.domain.model.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** What a manager says about the two owners of one home (property-create paper-owner spec 4.10). */
class CaseOwnerAnswerTest {

    private static final Instant NOW = Instant.parse("2026-12-24T02:00:00Z");
    private static final OwnerRef FIRST_RECORD = OwnerRef.party("01PARTYA");
    private static final OwnerRef SECOND_RECORD = OwnerRef.party("01PARTYB");
    private static final OwnerRef ACCOUNT = OwnerRef.user("01USERA");

    @Test
    void of_targetOnlyBetweenTwoRecords() {
        assertEquals("01PARTYB", answer(FIRST_RECORD, SECOND_RECORD, OwnerAnswer.SAME_PERSON).targetPartyIdOrNull());
        assertNull(answer(FIRST_RECORD, SECOND_RECORD, OwnerAnswer.OTHER_PERSON).targetPartyIdOrNull());
        assertNull(answer(FIRST_RECORD, ACCOUNT, OwnerAnswer.SAME_PERSON).targetPartyIdOrNull());
        assertNull(answer(ACCOUNT, SECOND_RECORD, OwnerAnswer.SAME_PERSON).targetPartyIdOrNull());
    }

    @Test
    void of_sameOwnerTwice_throws() {
        for (OwnerAnswer answer : OwnerAnswer.values()) {
            assertThrows(IllegalArgumentException.class, () -> answer(FIRST_RECORD, OwnerRef.party("01PARTYA"), answer));
        }
    }

    /** The basis is what a manager writes about people: it stays out of every line that prints the answer. */
    @Test
    void print_hidesTheBasis() {
        assertEquals("CaseOwnerAnswer[7 01CASE]", answer(FIRST_RECORD, SECOND_RECORD, OwnerAnswer.SAME_PERSON).toString());
    }

    /** An answer is stored beside its case, so all that shows of it on the case is that the case has moved. */
    @Test
    void answered_movesOnlyTheVersion() {
        DuplicateCase row = DuplicateCase.load("01CASE", "01INTAKE", null, "01OTHER", "I:01INTAKE:01OTHER", "scope", "other",
                CaseSignal.INTAKE, CaseStatus.DECIDED, CaseOutcome.SAME_ASSET, "01OTHER", "Same house", "01MANAGER", NOW, 4L,
                NOW.minusSeconds(60));

        row.answered();

        assertEquals(5L, row.getVersion());
        assertEquals(List.of(CaseStatus.DECIDED, CaseOutcome.SAME_ASSET, "01OTHER", "Same house", "01MANAGER", NOW),
                List.of(row.getStatus(), row.getOutcome(), row.getProceedingIntakeId(), row.getBasis(), row.getDecidedByUserId(),
                        row.getDecidedAt()));
    }

    private static CaseOwnerAnswer answer(OwnerRef waiting, OwnerRef other, OwnerAnswer answer) {
        return CaseOwnerAnswer.of(7L, "01CASE", "01PROOF", waiting, other, answer, "The neighbour knows them both", "01MANAGER",
                NOW);
    }
}
