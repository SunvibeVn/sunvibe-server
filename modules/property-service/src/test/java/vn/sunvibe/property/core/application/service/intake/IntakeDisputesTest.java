package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which DIFFERENT_ASSET ruling on a lead stops the other leads of the property (brokerage-agreement BR-3 (a),
 * SV-414): one made on a row after a result of that lead on the property, so it rules out a result that existed.
 */
class IntakeDisputesTest {

    private static final Instant T0 = Instant.parse("2026-12-22T02:00:00Z");
    private static final String PROPERTY = "01PROPERTY";
    private static final String LEAD = "01LEADRULED";
    private static final String ANOTHER_LEAD = "01LEADANOTHER";
    private static final String READER = "01LEADREADER";
    private static final IntakeSourceRef SOURCE = new IntakeSourceRef("01CHECKLIST", "a".repeat(64), RentalLayout.WHOLE,
            AssetType.HOUSE, "20242", "1 bach dang", null, null);

    @Test
    void resultRuledOut_rulingAfterTheResult_stops() {
        assertTrue(stops(ruling("01ROW2"), result("01ROW1", 1, LEAD), ruled("01ROW2", 2, LEAD)));
    }

    @Test
    void resultRuledOut_rulingBeforeTheResult_doesNotStop() {
        assertFalse(stops(ruling("01ROW1"), ruled("01ROW1", 1, LEAD), result("01ROW2", 2, LEAD)));
    }

    /** It ruled out the first result, and only reconciliation ends that stop, not a newer result (BR-3 (a), BR-20). */
    @Test
    void resultRuledOut_rulingBetweenTwoResults_stops() {
        assertTrue(stops(ruling("01ROW2"), result("01ROW1", 1, LEAD), ruled("01ROW2", 2, LEAD), result("01ROW3", 3, LEAD)));
    }

    /** A completed row can carry a ruling from before it completed: that one came before the result too. */
    @Test
    void resultRuledOut_rulingOnTheRowOfTheResult_doesNotStop() {
        assertFalse(stops(ruling("01ROW1"), result("01ROW1", 1, LEAD)));
    }

    /** intake_no counts per lead, so the order is read inside one lead: another lead's result does not answer for it. */
    @Test
    void resultRuledOut_resultOfAThirdLead_doesNotStop() {
        assertFalse(stops(ruling("01ROW2"), ruled("01ROW2", 2, LEAD), result("01ROWX", 1, ANOTHER_LEAD)));
    }

    /** The reader's own ruling is its gate's to answer (D5-12), not a stop from another lead. */
    @Test
    void resultRuledOut_ownRuling_doesNotStop() {
        assertFalse(stops(ruling("01ROW2"), result("01ROW1", 1, READER), ruled("01ROW2", 2, READER)));
    }

    /** property-create paper-owner spec 4.10: evidence that names a landlord record shows another owner of a user's home. */
    @Test
    void ownerDisputed_acceptedPaperOfAnotherOwner_true() {
        DuplicateCase sameAsset = DuplicateCase.load("01CASE", "01ROW1", PROPERTY, null, "P:" + PROPERTY, "scope", null,
                CaseSignal.ADDRESS, CaseStatus.OPEN, null, null, null, null, null, 0L, T0);
        sameAsset.decide(CaseOutcome.SAME_ASSET, null, "The basis", "01MANAGER", T0);
        InventoryIntake waiting = ruled("01ROW1", 1, LEAD);
        OwnerProof paper = OwnerProof.loadPaper("01PROOF", "01ROW1", new ProofBinding(LEAD, 1, "01CHECKLIST", "scope"),
                "paper-check-2026-12", T0, null, null, OwnerCheckState.DONE, "01MANAGER", "Called", T0,
                new PaperEvidence("01RECORD", 0, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4),
                        "HS-2026-00001", null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(), "LANDLORD", null, null, null,
                        null, null, null));

        assertTrue(IntakeDisputes.ownerDisputedOf(List.of(sameAsset), id -> Optional.of(waiting), lead -> List.of(paper),
                id -> List.of(), OwnerRef.user("01OWNER")));
    }

    private static boolean stops(DuplicateCase ruling, InventoryIntake... rows) {
        Map<String, InventoryIntake> byId = Stream.of(rows)
                .collect(Collectors.toMap(InventoryIntake::getId, Function.identity()));
        List<InventoryIntake> completed = Stream.of(rows).filter(row -> row.getStatus() == IntakeStatus.COMPLETED).toList();
        return IntakeDisputes.resultRuledOutOf(List.of(ruling), () -> completed,
                id -> Optional.ofNullable(byId.get(id)), READER);
    }

    private static DuplicateCase ruling(String intakeId) {
        DuplicateCase row = DuplicateCase.load("01CASE", intakeId, PROPERTY, null, "P:" + PROPERTY, "scope", null,
                CaseSignal.LINK_PLACE, CaseStatus.OPEN, null, null, null, null, null, 0L, T0);
        row.decide(CaseOutcome.DIFFERENT_ASSET, null, "The basis", "01MANAGER", T0);
        return row;
    }

    private static InventoryIntake result(String id, int intakeNo, String leadId) {
        return row(id, intakeNo, leadId, IntakeStatus.COMPLETED, PROPERTY);
    }

    private static InventoryIntake ruled(String id, int intakeNo, String leadId) {
        return row(id, intakeNo, leadId, IntakeStatus.ABANDONED, null);
    }

    private static InventoryIntake row(String id, int intakeNo, String leadId, IntakeStatus status, String property) {
        return InventoryIntake.load(id, intakeNo, leadId, 1, SOURCE, status, 1L, List.of(), null, List.of(), Map.of(),
                property, null, null, null, null, T0, T0);
    }
}
