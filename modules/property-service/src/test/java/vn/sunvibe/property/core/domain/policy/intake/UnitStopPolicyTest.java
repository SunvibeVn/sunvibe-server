package vn.sunvibe.property.core.domain.policy.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.ownership.OwnerRef;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.policy.intake.UnitStopPolicy.Completion;
import vn.sunvibe.property.core.domain.policy.intake.UnitStopPolicy.Facts;
import vn.sunvibe.property.core.domain.policy.intake.UnitStopPolicy.OtherLead;
import vn.sunvibe.property.core.domain.policy.intake.UnitStopPolicy.Stop;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The stops of brokerage-agreement BR-3 on one unit, from another lead or from the property (SV-215, spec section 3.1). */
class UnitStopPolicyTest {

    private static final Instant T0 = Instant.parse("2026-11-06T02:00:00Z");
    private static final Instant T1 = T0.plusSeconds(60);
    private static final Instant T2 = T0.plusSeconds(120);
    private static final Instant T3 = T0.plusSeconds(180);
    private static final Instant T4 = T0.plusSeconds(240);
    private static final String U1 = "U1";
    private static final String U2 = "U2";
    private static final OwnerRef OWNER = OwnerRef.user("01OWNER");
    private static final OwnerRef STRANGER = OwnerRef.user("01STRANGER");
    private static final OwnerRef RECORD = OwnerRef.party("01RECORD");
    private static final List<Stop> NONE = List.of();
    private static final List<Stop> PROPERTY = List.of(Stop.PROPERTY_STOP);
    private static final List<Stop> UNIT = List.of(Stop.UNIT_STOP);

    @Test
    void stops_nothingStopped_none() {
        Facts facts = new Facts(true, true, false, false, List.of(), List.of(), null);

        assertEquals(NONE, UnitStopPolicy.stops(U1, facts));
    }

    @Test
    void stops_ownerNotEligibleNotAloneDisputedOrRuledOut_propertyStop() {
        List<Facts> each = List.of(new Facts(false, true, false, false, List.of(), List.of(), null),
                new Facts(true, false, false, false, List.of(), List.of(), null),
                new Facts(true, true, true, false, List.of(), List.of(), null),
                new Facts(true, true, false, true, List.of(), List.of(), null));

        for (Facts facts : each) {
            assertEquals(PROPERTY, UnitStopPolicy.stops(U1, facts), facts.toString());
            assertEquals(PROPERTY, UnitStopPolicy.stops(U2, facts), facts.toString());
        }
    }

    /** The record has no lead status: a closed lead's withdrawal stops the same way (spec SV215-D3 (d)). */
    @Test
    void stops_otherLeadRestrictionOrWithdrawal_propertyStop() {
        for (OtherLead other : List.of(new OtherLead(true, null, Set.of()), new OtherLead(false, T1, Set.of()))) {
            Facts facts = facts(List.of(other), List.of());

            assertEquals(PROPERTY, UnitStopPolicy.stops(U1, facts), other.toString());
            assertEquals(PROPERTY, UnitStopPolicy.stops(U2, facts), other.toString());
        }
    }

    /** Spec SV215-D3 (d) end 2: the property's owner confirming again, strictly after the withdrawal, on any result of P. */
    @Test
    void stops_withdrawal_endsOnALaterOwnerConfirmation() {
        OtherLead withdrew = new OtherLead(false, T1, Set.of());
        for (Completion later : List.of(new Completion(false, Set.of(U1), T3, false, null, T2),
                new Completion(true, Set.of(), T3, false, null, T2))) {
            Facts facts = facts(List.of(withdrew), List.of(later));

            assertEquals(NONE, UnitStopPolicy.stops(U1, facts), later.toString());
            assertEquals(NONE, UnitStopPolicy.stops(U2, facts), later.toString());
        }
        for (Completion notLater : List.of(new Completion(false, Set.of(U1), T3, false, null, T0),
                new Completion(false, Set.of(U1), T3, false, null, T1), new Completion(false, Set.of(U1), T3, false, null, null))) {
            Facts facts = facts(List.of(withdrew), List.of(notLater));

            assertEquals(PROPERTY, UnitStopPolicy.stops(U1, facts), notLater.toString());
            assertEquals(PROPERTY, UnitStopPolicy.stops(U2, facts), notLater.toString());
        }
    }

    @Test
    void stops_twoWithdrawals_eachNeedsItsOwnConfirmation() {
        List<OtherLead> withdrew = List.of(new OtherLead(false, T1, Set.of()), new OtherLead(false, T3, Set.of()));
        Completion between = new Completion(false, Set.of(), T4, false, null, T2);

        assertEquals(PROPERTY, UnitStopPolicy.stops(U1, facts(withdrew, List.of(between))));
        assertEquals(NONE, UnitStopPolicy.stops(U1, facts(withdrew, List.of(between,
                new Completion(true, Set.of(), T4, false, null, T4)))));
    }

    /** An owner confirmation ends only a withdrawal; a later completion does not lift a whole-asset mark. */
    @Test
    void stops_otherLeadWholeAssetMark_propertyStopNotLifted() {
        Completion marked = completion(true, Set.of(), T0, true, T1);

        assertEquals(PROPERTY, UnitStopPolicy.stops(U1, facts(List.of(), List.of(marked))));
        assertEquals(PROPERTY, UnitStopPolicy.stops(U2, facts(List.of(), List.of(marked))));
        Facts withLater = facts(List.of(), List.of(marked, new Completion(false, Set.of(U1), T2, false, null, T3)));
        assertEquals(PROPERTY, UnitStopPolicy.stops(U1, withLater));
        assertEquals(PROPERTY, UnitStopPolicy.stops(U2, withLater));
    }

    @Test
    void stops_otherLeadSuspendedUnit_unitStopOnThatUnitOnly() {
        Facts facts = facts(List.of(new OtherLead(false, null, Set.of(U1))), List.of());

        assertEquals(UNIT, UnitStopPolicy.stops(U1, facts));
        assertEquals(NONE, UnitStopPolicy.stops(U2, facts));
    }

    @Test
    void stops_otherLeadMarkedCompletion_unitStopOnItsUnitsOnly() {
        Facts facts = facts(List.of(), List.of(completion(true, Set.of(U1), T0, false, T1)));

        assertEquals(UNIT, UnitStopPolicy.stops(U1, facts));
        assertEquals(NONE, UnitStopPolicy.stops(U2, facts));
    }

    /** This lead's own marks keep their as-built place (lead level ENDED, gate RECONCILIATION_REQUIRED). */
    @Test
    void stops_ownMarkedCompletion_none() {
        assertEquals(NONE, UnitStopPolicy.stops(U1, facts(List.of(), List.of(completion(false, Set.of(U1), T0, false, T1)))));
        assertEquals(NONE, UnitStopPolicy.stops(U1, facts(List.of(), List.of(completion(false, Set.of(U1), T0, true, T1)))));
    }

    @Test
    void stops_laterCompletion_liftsForGood() {
        Completion marked = completion(true, Set.of(U1), T0, false, T1);

        assertEquals(NONE, UnitStopPolicy.stops(U1, facts(List.of(), List.of(marked,
                completion(false, Set.of(U1), T2, false, null)))));
        assertEquals(NONE, UnitStopPolicy.stops(U1, facts(List.of(), List.of(marked,
                completion(true, Set.of(U1), T2, false, null)))));
    }

    @Test
    void stops_completionAtOrBeforeTheMarkOrElsewhere_doesNotLift() {
        Completion marked = completion(true, Set.of(U1), T0, false, T1);
        for (Completion other : List.of(completion(false, Set.of(U1), T1, false, null),
                completion(false, Set.of(U1), T0, false, null), completion(false, Set.of(U2), T2, false, null))) {

            assertEquals(UNIT, UnitStopPolicy.stops(U1, facts(List.of(), List.of(marked, other))), other.toString());
        }
    }

    @Test
    void stops_twoMarks_onlyTheEarlierLifted() {
        List<Completion> marks = new ArrayList<>(List.of(completion(true, Set.of(U1), T0, false, T1),
                completion(true, Set.of(U1), T2, false, T3)));

        assertEquals(UNIT, UnitStopPolicy.stops(U1, facts(List.of(), marks)));
        marks.add(completion(false, Set.of(U1), T4, false, null));
        assertEquals(NONE, UnitStopPolicy.stops(U1, facts(List.of(), marks)));
    }

    @Test
    void stops_bothGroups_propertyThenUnit() {
        Facts facts = new Facts(false, true, false, false, List.of(new OtherLead(false, null, Set.of(U1))), List.of(),
                null);

        assertEquals(List.of(Stop.PROPERTY_STOP, Stop.UNIT_STOP), UnitStopPolicy.stops(U1, facts));
    }

    @Test
    void ownerConfirmedAt_checkedInForceProofOfTheOwnerOnly() {
        assertEquals(T1, UnitStopPolicy.ownerConfirmedAt(proof(OwnerCheckState.DONE, null, null), OWNER));
        assertNull(UnitStopPolicy.ownerConfirmedAt(proof(OwnerCheckState.DONE, null, null), STRANGER));
        assertNull(UnitStopPolicy.ownerConfirmedAt(proof(OwnerCheckState.DONE, null, null), null));
        assertNull(UnitStopPolicy.ownerConfirmedAt(proof(OwnerCheckState.REQUIRED, null, null), OWNER));
        assertNull(UnitStopPolicy.ownerConfirmedAt(proof(OwnerCheckState.REFUSED, null, null), OWNER));
        assertNull(UnitStopPolicy.ownerConfirmedAt(proof(OwnerCheckState.DONE, T2, null), OWNER));
        assertNull(UnitStopPolicy.ownerConfirmedAt(proof(OwnerCheckState.DONE, null, T2), OWNER));
        assertNull(UnitStopPolicy.ownerConfirmedAt(null, OWNER));
    }

    // ==================== the later check of a landlord record (property-create paper-owner spec 4.7) ====================

    @Test
    void ownerConfirmedAt_recordsHome_null() {
        assertNull(UnitStopPolicy.ownerConfirmedAt(new Paper().load(), RECORD));
    }

    @Test
    void laterCheckAt_latestAcceptedProofOfTheRecord() {
        OwnerProof first = new Paper().confirmedAt(T1).load();
        OwnerProof last = new Paper().confirmedAt(T3).load();
        OwnerProof between = new Paper().confirmedAt(T2).load();
        OwnerProof voidedLater = new Paper().confirmedAt(T4).voidedAt(T4).load();

        assertEquals(T1, UnitStopPolicy.laterCheckAt(RECORD, 2, List.of(first)));
        assertEquals(T3, UnitStopPolicy.laterCheckAt(RECORD, 2, List.of(first, last, between)));
        assertEquals(T4, UnitStopPolicy.laterCheckAt(RECORD, 2, List.of(first, voidedLater, between)),
                "it died with a new selection, the check stays");
        assertNull(UnitStopPolicy.laterCheckAt(RECORD, 2, List.of()));
    }

    @Test
    void laterCheckAt_eachProofThatDoesNotCount_null() {
        Map<String, Paper> each = Map.of("waiting", new Paper().check(OwnerCheckState.REQUIRED),
                "refused", new Paper().check(OwnerCheckState.REFUSED), "cancelled", new Paper().cancelledAt(T2),
                "withdrawn", new Paper().withdrawnAt(T2), "corrected", new Paper().correctedAt(T2),
                "of another record", new Paper().record("01OTHERRECORD"), "before the last stop", new Paper().stops(1),
                "after an unknown stop", new Paper().stops(3));

        each.forEach((name, paper) -> assertNull(UnitStopPolicy.laterCheckAt(RECORD, 2, List.of(paper.load())), name));
        assertNull(UnitStopPolicy.laterCheckAt(RECORD, 0, List.of(proof(OwnerCheckState.DONE, null, null))), "of an account");
        assertNull(UnitStopPolicy.laterCheckAt(RECORD, -1, List.of(new Paper().stops(-1).load())), "nothing known on both sides");
        assertNull(UnitStopPolicy.laterCheckAt(null, 2, List.of(new Paper().load())), "an owner that is not known");
    }

    @Test
    void laterCheckAt_usersHome_null() {
        assertNull(UnitStopPolicy.laterCheckAt(OWNER, 0, List.of(proof(OwnerCheckState.DONE, null, null))));
        assertNull(UnitStopPolicy.laterCheckAt(OwnerRef.user("01RECORD"), 2, List.of(new Paper().load())));
    }

    /** The same end as a later confirmation: strictly after the withdrawal. */
    @Test
    void stops_withdrawal_endsOnALaterCheck() {
        List<OtherLead> withdrew = List.of(new OtherLead(false, T2, Set.of()));

        assertEquals(NONE, UnitStopPolicy.stops(U1, new Facts(true, true, false, false, withdrew, List.of(), T3)));
        for (Instant notLater : new Instant[] {null, T1, T2}) {
            assertEquals(PROPERTY, UnitStopPolicy.stops(U1, new Facts(true, true, false, false, withdrew, List.of(), notLater)),
                    String.valueOf(notLater));
        }
        assertEquals(PROPERTY, UnitStopPolicy.stops(U1, new Facts(false, true, false, false, withdrew, List.of(), T3)),
                "it ends a withdrawal only");
    }

    /** Evidence of RECORD confirmed at T1 when the landlord had stopped everything twice, unless a test says otherwise. */
    private static final class Paper {

        private String record = "01RECORD";
        private int stops = 2;
        private OwnerCheckState check = OwnerCheckState.DONE;
        private Instant confirmedAt = T1;
        private Instant withdrawnAt;
        private Instant voidedAt;
        private Instant correctedAt;
        private Instant cancelledAt;

        private Paper record(String value) {
            record = value;
            return this;
        }

        private Paper stops(int value) {
            stops = value;
            return this;
        }

        private Paper check(OwnerCheckState value) {
            check = value;
            return this;
        }

        private Paper confirmedAt(Instant value) {
            confirmedAt = value;
            return this;
        }

        private Paper withdrawnAt(Instant value) {
            withdrawnAt = value;
            return this;
        }

        private Paper voidedAt(Instant value) {
            voidedAt = value;
            return this;
        }

        private Paper correctedAt(Instant value) {
            correctedAt = value;
            return this;
        }

        private Paper cancelledAt(Instant value) {
            cancelledAt = value;
            return this;
        }

        private OwnerProof load() {
            return OwnerProof.loadPaper("01PROOF", "01INTAKE", new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"),
                    "paper-check-2026-12", confirmedAt, withdrawnAt, voidedAt, check, "01MANAGER", "Called", confirmedAt,
                    new PaperEvidence(record, stops, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4),
                            "HS-2026-00001", null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(), "LANDLORD", null,
                            correctedAt, cancelledAt, null, null, null));
        }
    }

    private static Facts facts(List<OtherLead> otherLeads, List<Completion> completions) {
        return new Facts(true, true, false, false, otherLeads, completions, null);
    }

    /** A completion with no owner confirmation of its own. */
    private static Completion completion(boolean ofOtherLead, Set<String> unitIds, Instant completedAt, boolean wholeAssetMark,
                                         Instant markedAtOrNull) {
        return new Completion(ofOtherLead, unitIds, completedAt, wholeAssetMark, markedAtOrNull, null);
    }

    /** A proof of OWNER confirmed at T1. */
    private static OwnerProof proof(OwnerCheckState check, Instant withdrawnAt, Instant voidedAt) {
        return OwnerProof.load("01PROOF", "01INTAKE", "01REQUEST", new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope"),
                OWNER.id(), "owner-link-2026-11", T1, withdrawnAt, voidedAt, check, 0, null, null, 0, null, null, null);
    }
}
