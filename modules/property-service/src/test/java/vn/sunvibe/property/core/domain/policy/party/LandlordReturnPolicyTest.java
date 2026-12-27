package vn.sunvibe.property.core.domain.policy.party;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.policy.party.LandlordReturnPolicy.Statement;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** When a landlord who comes back is asked about a home, and what the answer has to hold (property-create paper-owner spec 4.4). */
class LandlordReturnPolicyTest {

    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");
    private static final OwnerRef RECORD = OwnerRef.party("01RECORD");
    /** The landlord has stopped everything once. */
    private static final int STOPS = 1;

    @Test
    void stopped_eachCase() {
        OwnerProof standing = named("A", 1, null, null, STOPS);
        assertStopped(false, "nothing ended", List.of(standing), List.of(standing));
        assertStopped(false, "nobody named anything", List.of(), List.of());

        OwnerProof withdrawn = named("A", 1, at(5), null, STOPS);
        assertStopped(true, "withdrawn", List.of(withdrawn), List.of(withdrawn));
        assertStopped(true, "a check before the withdrawal", List.of(withdrawn), List.of(withdrawn, named("B", 4, null, null, STOPS)));
        assertStopped(true, "a check at its very moment", List.of(withdrawn), List.of(withdrawn, named("B", 5, null, null, STOPS)));
        assertStopped(false, "a later check", List.of(withdrawn), List.of(withdrawn, named("B", 6, null, null, STOPS)));

        OwnerProof beforeTheStop = named("A", 1, null, null, 0);
        assertStopped(true, "older than the last stop", List.of(beforeTheStop), List.of(beforeTheStop));
        assertStopped(false, "a check after the stop", List.of(beforeTheStop), List.of(beforeTheStop, standing));

        OwnerProof corrected = named("A", 1, null, at(5), STOPS);
        assertStopped(false, "a correction is no word of the landlord", List.of(corrected), List.of(corrected));
        assertStopped(true, "withdrawn, then corrected", List.of(named("A", 1, at(3), at(5), STOPS)), List.of());

        assertStopped(true, "the other lead withdrew", List.of(standing, named("B", 1, at(5), null, STOPS)), List.of(standing));
        OwnerProof later = named("A", 9, null, null, STOPS);
        assertStopped(false, "the other lead withdrew, and this one was checked later", List.of(later, named("B", 1, at(5), null, STOPS)),
                List.of(later));
    }

    private static void assertStopped(boolean expected, String why, List<OwnerProof> named, List<OwnerProof> accepted) {
        assertEquals(expected, LandlordReturnPolicy.stopped(RECORD, STOPS, named, accepted), why);
    }

    @Test
    void ended_byItsOwnWithdrawalOrAStop() {
        assertTrue(LandlordReturnPolicy.ended(named("A", 1, at(5), null, STOPS), STOPS));
        assertTrue(LandlordReturnPolicy.ended(named("A", 1, null, null, 0), STOPS));
        assertFalse(LandlordReturnPolicy.ended(named("A", 1, null, at(5), STOPS), STOPS));
        assertFalse(LandlordReturnPolicy.ended(named("A", 1, null, null, STOPS), STOPS));
    }

    @Test
    void violations_eachRow() {
        assertFields(List.of(), new Statement(true, false, false, true));
        assertFields(List.of(), new Statement(true, false, false, false));
        assertFields(List.of("stillWantsAdvertising"), new Statement(true, false, false, null));
        assertFields(List.of("stoppedPropertyCode"), new Statement(true, true, true, true));
        assertFields(List.of("stoppedPropertyCode", "stillWantsAdvertising"), new Statement(true, true, false, null));
        assertFields(List.of(), new Statement(false, true, true, false));
        assertFields(List.of("stillWantsAdvertising"), new Statement(false, true, true, null));
        assertFields(List.of("stoppedPropertyCode"), new Statement(false, true, false, null));
        assertFields(List.of("stoppedPropertyCode"), new Statement(false, true, false, true));
        assertFields(List.of("stillWantsAdvertising"), new Statement(false, false, false, true));
        assertFields(List.of(), new Statement(false, false, false, null));
    }

    private static void assertFields(List<String> expected, Statement statement) {
        assertEquals(expected, LandlordReturnPolicy.violations(statement), statement.toString());
    }

    private static Instant at(int hours) {
        return T0.plusSeconds(3600L * hours);
    }

    /** Accepted by a meeting at this hour, recorded when the landlord had stopped everything this many times. */
    private static OwnerProof named(String letter, int hours, Instant withdrawnAt, Instant correctedAt, int stops) {
        return OwnerProof.loadPaper("01PROOF" + letter, "01ROW" + letter, new ProofBinding("01LEAD" + letter, 1, "01CHECKLIST", "scope"),
                "landlord-check-2027-01", at(hours), withdrawnAt, correctedAt, OwnerCheckState.DONE, "01MANAGER", "Met the landlord",
                at(hours), new PaperEvidence("01RECORD", stops, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4),
                        "HS-2026-00001", null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(), "LANDLORD", null, correctedAt,
                        null, null, null, null));
    }
}
