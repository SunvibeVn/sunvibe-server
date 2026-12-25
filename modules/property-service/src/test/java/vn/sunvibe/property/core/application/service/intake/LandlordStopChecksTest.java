package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The stop time of a home (property-create paper-owner spec 4.7): what the latest result of each lead on it says. */
class LandlordStopChecksTest {

    private static final Instant T0 = Instant.parse("2026-12-01T03:00:00Z");
    private static final IntakeSourceRef SOURCE = new IntakeSourceRef("01CHECKLIST", "a".repeat(64), RentalLayout.WHOLE,
            AssetType.HOUSE, "20242", "1 bach dang", null, null);
    private static final String LEAD = "01LEAD";
    private static final String OTHER = "01OTHER";

    @Test
    void latestStop_eachRow() {
        assertStop(null, List.of(), List.of());
        assertStop(null, List.of(result("A", LEAD, 1)), List.of(proof("A", null, null, null)));
        assertStop(null, List.of(result("A", LEAD, 1)), List.of(proof("A", null, null, at(5))));
        assertStop(null, List.of(result("A", LEAD, 1)), List.of());
        assertStop(at(5), List.of(result("A", LEAD, 1)), List.of(proof("A", at(5), null, null)));
        assertStop(at(6), List.of(result("A", LEAD, 1)), List.of(proof("A", null, at(6), at(6))));

        List<OwnerProof> bothTimes = List.of(proof("A", at(5), at(7), at(7)));
        assertStop(at(7), List.of(result("A", LEAD, 1)), bothTimes);
        assertStop(at(8), List.of(result("A", LEAD, 1)), List.of(proof("A", at(8), at(7), at(7))));

        List<OwnerProof> ofTwo = List.of(proof("A", at(5), null, null), proof("B", at(9), null, null));
        assertStop(at(9), List.of(result("A", LEAD, 1), result("B", OTHER, 1)), ofTwo);
        assertStop(at(9), List.of(result("B", OTHER, 1), result("A", LEAD, 1)), ofTwo);

        List<OwnerProof> earlierStopped = List.of(proof("A", at(5), null, null), proof("B", null, null, null));
        assertStop(null, List.of(result("A", LEAD, 1), result("B", LEAD, 2)), earlierStopped);
        assertStop(at(5), List.of(result("A", LEAD, 3), result("B", LEAD, 2)), earlierStopped);
        assertStop(null, List.of(result("B", LEAD, 1), result("A", LEAD, 1)), earlierStopped);
    }

    private static void assertStop(Instant expected, List<InventoryIntake> completedOnHome, List<OwnerProof> named) {
        assertEquals(Optional.ofNullable(expected), LandlordStopChecks.latestStop(completedOnHome, named));
    }

    private static Instant at(int hours) {
        return T0.plusSeconds(3600L * hours);
    }

    /** A completed row that names the evidence of the same letter; of two at one time the higher id is the later. */
    private static InventoryIntake result(String letter, String leadId, int completedAfterHours) {
        return InventoryIntake.load("01ROW" + letter, 1, leadId, 1, SOURCE, IntakeStatus.COMPLETED, 1L, List.of(), null, List.of(),
                Map.of(), "01HOME", "01PROOF" + letter, "b".repeat(64), "01SALE", at(completedAfterHours), T0, T0);
    }

    private static OwnerProof proof(String letter, Instant withdrawnAt, Instant correctedAt, Instant voidedAt) {
        return OwnerProof.loadPaper("01PROOF" + letter, "01ROW" + letter, new ProofBinding(LEAD, 1, "01CHECKLIST", "scope"),
                "paper-check-2026-12", T0, withdrawnAt, voidedAt, OwnerCheckState.DONE, "01MANAGER", "Met the landlord", T0,
                new PaperEvidence("01RECORD", 0, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4), "HS-2026-00001",
                        null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(), "LANDLORD", null, correctedAt, null, null, null,
                        T0));
    }
}
