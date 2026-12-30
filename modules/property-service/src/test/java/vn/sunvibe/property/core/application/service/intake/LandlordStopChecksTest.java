package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.domain.model.intake.CaseOutcome;
import vn.sunvibe.property.core.domain.model.intake.CaseSignal;
import vn.sunvibe.property.core.domain.model.intake.CaseStatus;
import vn.sunvibe.property.core.domain.model.intake.DuplicateCase;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.IntakeTarget;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.intake.TargetMode;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.CaseFacts;
import vn.sunvibe.property.core.domain.policy.intake.CasePolicy.Side;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerWithdrawalDomainRepository;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What an earlier stop leaves of a call (property-create paper-owner spec 4.1, 4.4, 4.7). */
class LandlordStopChecksTest {

    private static final Instant T0 = Instant.parse("2026-12-01T03:00:00Z");
    private static final IntakeSourceRef SOURCE = new IntakeSourceRef("01CHECKLIST", "a".repeat(64), RentalLayout.WHOLE,
            AssetType.HOUSE, "20242", "1 bach dang", null, null);
    private static final String LEAD = "01LEAD";
    private static final String OTHER = "01OTHER";
    private static final String HOME = "01HOME";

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

    /** The home of the lead's latest result, else the one its row links to; the lead; the landlord. The latest of them counts. */
    @Test
    void earliestAfter_latestOfEach() {
        InventoryIntake done = result("A", LEAD, 1);
        InventoryIntake open = row("01ROWZ", LEAD, IntakeStatus.DRAFT, null, null, null);
        InventoryIntake linking = row("01ROWZ", LEAD, IntakeStatus.OWNER_CONFIRMED,
                new IntakeTarget(TargetMode.LINK, HOME, null, List.of()), null, null);
        OwnerProof stopped = proof("A", at(5), null, null);

        assertEquals(Optional.empty(), earliest(state(open, null, null), new Stops()));
        assertEquals(Optional.empty(), earliest(state(done, done, null), new Stops().home(done, proof("A", null, null, null))));
        assertEquals(Optional.of(at(5)), earliest(state(done, done, null), new Stops().home(done, stopped)));
        assertEquals(Optional.of(at(5)), earliest(state(open, done, null), new Stops().home(done, stopped)));
        assertEquals(Optional.of(at(5)), earliest(state(linking, null, null), new Stops().home(done, stopped)));
        assertEquals(Optional.empty(), earliest(state(open, null, null), new Stops().home(done, stopped)));
        assertEquals(Optional.of(at(6)), earliest(state(null, null, null), new Stops().recorded(6)));
        assertEquals(Optional.of(at(7)), earliest(state(open, null, null), new Stops().recorded(6).byAccount(7)));
        assertEquals(Optional.of(at(8)), earliest(state(open, null, null), new Stops().recorded(8).byAccount(7)));
        assertEquals(Optional.of(at(9)), earliest(state(open, null, null), new Stops().recorded(8).everything(9)));
        assertEquals(Optional.of(at(9)), earliest(state(done, done, null), new Stops().home(done, proof("A", at(9), null, null))
                .recorded(8).byAccount(7).everything(6)));
    }

    /** Whether evidence stands, whether its result keeps it, and whether it is held, side by side; its call was at hour 4. */
    @Test
    void threeQuestions_table() {
        OwnerProof mine = called("A", LEAD, 4, null);
        InventoryIntake naming = result("A", LEAD, 1);
        InventoryIntake namingAnother = result("C", LEAD, 1);
        InventoryIntake other = result("B", OTHER, 1);
        OwnerProof othersStop = called("B", OTHER, 2, at(5));
        OwnerProof endedIt = called("D", OTHER, 6, null);

        assertHeld("nothing stopped", true, true, state(naming, naming, mine), new Stops().home(naming, mine));
        assertHeld("an open row", true, false, state(row("01ROWZ", LEAD, IntakeStatus.OWNER_CONFIRMED, null, null, null), null, mine),
                new Stops());
        assertHeld("not live, so dead by the counter", false, false, dead(naming, mine), new Stops().home(naming, mine));
        assertHeld("the home stopped behind the call", false, false, state(naming, naming, mine),
                new Stops().home(naming, mine).home(other, othersStop));
        assertHeld("the same, stopped at the time of the call", false, false, state(naming, naming, mine),
                new Stops().home(naming, mine).home(other, called("B", OTHER, 2, at(4))));
        assertHeld("the home stopped before the call", true, true, state(naming, naming, mine),
                new Stops().home(naming, mine).home(other, called("B", OTHER, 2, at(3))));
        assertHeld("over by a later check, and the row names this evidence", false, true, state(naming, naming, mine),
                new Stops().home(naming, mine).home(other, othersStop).accepted(endedIt));
        assertHeld("over by a later check, and the row names another", false, false, state(namingAnother, namingAnother, mine),
                new Stops().home(namingAnother, called("C", LEAD, 1, at(3))).home(other, othersStop).accepted(endedIt));
        assertHeld("a later check behind an earlier stop of everything", false, false, state(naming, naming, mine),
                new Stops().home(naming, mine).home(other, othersStop).accepted(evidence("D", OTHER, 6, null, 0)));
        assertHeld("a later check that was itself withdrawn", false, false, state(naming, naming, mine),
                new Stops().home(naming, mine).home(other, othersStop).accepted(called("D", OTHER, 6, at(7))));
        assertHeld("evidence that waits", false, false, state(naming, naming, waiting()), new Stops().home(naming, mine));
        assertHeld("evidence that another one took the place of", false, false, state(naming, naming, called("E", LEAD, 4, null)),
                mine, new Stops().home(naming, mine));

        // An account's withdrawal on this lead at hour 5, beside the lines above: the assignee reads what they read before
        IntakeState open = state(row("01ROWZ", LEAD, IntakeStatus.OWNER_CONFIRMED, null, null, null), null, mine);
        assertShownAlone("an open row", true, open, new Stops().byAccount(5));
        assertShownAlone("an open row, at the time of the call", true, open, new Stops().byAccount(4));
        assertHeld("an open row, before the call", true, false, open, new Stops().byAccount(3));
        assertShownAlone("the result", true, state(naming, naming, mine), new Stops().home(naming, mine).byAccount(5));
        assertHeld("the result, before the call", true, true, state(naming, naming, mine),
                new Stops().home(naming, mine).byAccount(3));
        assertShownAlone("dead by the counter", false, dead(naming, mine), new Stops().home(naming, mine).byAccount(5));
        assertShownAlone("the home stopped behind the call", false, state(naming, naming, mine),
                new Stops().home(naming, mine).home(other, othersStop).byAccount(5));
        assertShownAlone("over by a later check, and the row names this evidence", true, state(naming, naming, mine),
                new Stops().home(naming, mine).home(other, othersStop).accepted(endedIt).byAccount(5));
        assertShownAlone("over by a later check, and the row names another", false, state(namingAnother, namingAnother, mine),
                new Stops().home(namingAnother, called("C", LEAD, 1, at(3))).home(other, othersStop).accepted(endedIt).byAccount(5));
    }

    /** The evidence carries nothing any more, while the state that is shown may go on. */
    private static void assertShownAlone(String line, boolean shown, IntakeState state, Stops stops) {
        LandlordStopChecks checks = stops.checks();
        OwnerProof asked = state.proofOrNull();
        assertEquals(List.of(false, false, false, shown), List.of(checks.standing(state, asked), checks.keptOnResult(state, asked),
                checks.held(state, asked), checks.heldAsShown(state, asked)), "an account withdrew: " + line);
    }

    private static void assertHeld(String line, boolean standing, boolean kept, IntakeState state, Stops stops) {
        assertHeld(line, standing, kept, state, state.proofOrNull(), stops);
    }

    private static void assertHeld(String line, boolean standing, boolean kept, IntakeState state, OwnerProof asked, Stops stops) {
        LandlordStopChecks checks = stops.checks();
        assertEquals(List.of(standing, kept, standing || kept, standing || kept), List.of(checks.standing(state, asked),
                checks.keptOnResult(state, asked), checks.held(state, asked), checks.heldAsShown(state, asked)), line);
    }

    /**
     * Called at hour 4. Once the first one of a ruled pair is gone, evidence that was accepted no later than the ruling is
     * recorded again (property-create PL-47); what the assignee is shown stays.
     */
    @Test
    void held_ruledPair_untilTheFirstOneIsGone() {
        assertHeldBeside("ruled later", false, ruled(null, "01FIRST", at(5)), gone());
        assertHeldBeside("ruled at the very time of the acceptance", false, ruled(null, "01FIRST", at(4)), gone());
        assertHeldBeside("ruled before the acceptance", true, ruled(null, "01FIRST", at(3)), gone());
        assertHeldBeside("the first one is there", true, ruled(null, "01FIRST", at(5)), new Side("01FIRST", true, false, null, null));
        assertHeldBeside("the first one has a result", true, ruled(null, "01FIRST", at(5)),
                new Side("01FIRST", true, true, null, HOME));
        assertHeldBeside("this one goes on", true, ruled(null, "01ROWA", at(5)), gone());
        assertHeldBeside("ruled to be a home", true, ruled(HOME, null, at(5)), null);
        assertHeldBeside("not ruled", true, pair(null), gone());
    }

    private static void assertHeldBeside(String line, boolean held, DuplicateCase row, Side firstOrNull) {
        OwnerProof mine = called("A", LEAD, 4, null);
        CaseFacts facts = new CaseFacts(row, new Side("01ROWA", true, false, mine.owner(), null), firstOrNull, null, null,
                List.of(mine), List.of(), true);
        IntakeState state = state(row("01ROWA", LEAD, IntakeStatus.CASE_OPEN, null, null, null), null, mine, true, List.of(facts));

        LandlordStopChecks checks = new Stops().checks();

        assertEquals(List.of(held, true, true),
                List.of(checks.held(state, mine), checks.standing(state, mine), checks.heldAsShown(state, mine)), line);
    }

    private static Side gone() {
        return new Side("01FIRST", false, false, null, null);
    }

    /** The case of the intake of this evidence with a home, or else with the intake that was there first. */
    private static DuplicateCase pair(String propertyOrNull) {
        String other = propertyOrNull == null ? "01FIRST" : null;
        return DuplicateCase.load("01CASE", "01ROWA", propertyOrNull, other, "K:01", "scope", other == null ? null : "scope",
                other == null ? CaseSignal.ADDRESS : CaseSignal.INTAKE, CaseStatus.OPEN, null, null, null, null, null, 0L, T0);
    }

    private static DuplicateCase ruled(String propertyOrNull, String proceedingOrNull, Instant ruledAt) {
        DuplicateCase row = pair(propertyOrNull);
        row.decide(CaseOutcome.SAME_ASSET, proceedingOrNull, "Checked both files", "01MANAGER", ruledAt);
        return row;
    }

    /** Recorded at hour 0. Only a withdrawal that staff recorded after that is one of this evidence; no two times are compared as equal. */
    @Test
    void stoppedByAccountOnly_eachLine() {
        OwnerProof stamped = called("A", LEAD, 4, at(5));
        assertTrue(new Stops().checks().stoppedByAccountOnly(stamped), "nobody of the staff recorded anything");
        assertTrue(new Stops().recorded(-1).checks().stoppedByAccountOnly(stamped), "they did, about earlier evidence");
        assertTrue(new Stops().recorded(0).checks().stoppedByAccountOnly(stamped), "not later than the evidence");
        assertFalse(new Stops().recorded(3).checks().stoppedByAccountOnly(stamped), "before the account");
        assertFalse(new Stops().recorded(6).checks().stoppedByAccountOnly(stamped), "after the account");

        assertTrue(new Stops().checks().stoppedByAccountOnly(proof("A", at(5), null, at(3))), "voided before");
        assertFalse(new Stops().byAccount(5).checks().stoppedByAccountOnly(called("A", LEAD, 4, null)), "without a stamp");
        assertFalse(new Stops().checks().stoppedByAccountOnly(waiting()), "never accepted");
        assertFalse(new Stops().checks().stoppedByAccountOnly(ofAccount(at(5))), "the proof of an account");
    }

    private static OwnerProof ofAccount(Instant withdrawnAt) {
        OwnerProof proof = OwnerProof.create("01PROOFU", "01ROWA", "01REQUEST", new ProofBinding(LEAD, 1, "01CHECKLIST", "scope"),
                "01USER", "statement", 0, at(1));
        proof.withdraw(withdrawnAt);
        return proof;
    }

    private static Optional<Instant> earliest(IntakeState state, Stops stops) {
        return stops.checks().earliestAfter(state, "01RECORD");
    }

    /** What is stored about the stops of one home, one lead and one landlord. */
    private static final class Stops {

        private final List<InventoryIntake> completed = new ArrayList<>();
        private final List<OwnerProof> stored = new ArrayList<>();
        private Instant recorded;
        private Instant byAccount;
        private Instant everything;

        /** A result on the home with the evidence it names. */
        Stops home(InventoryIntake result, OwnerProof named) {
            completed.add(result);
            stored.add(named);
            return this;
        }

        Stops accepted(OwnerProof later) {
            stored.add(later);
            return this;
        }

        Stops recorded(int hours) {
            recorded = at(hours);
            return this;
        }

        Stops byAccount(int hours) {
            byAccount = at(hours);
            return this;
        }

        Stops everything(int hours) {
            everything = at(hours);
            return this;
        }

        LandlordStopChecks checks() {
            return new LandlordStopChecks(
                    answers(InventoryIntakeDomainRepository.class, Map.of("findCompletedByResult",
                            args -> HOME.equals(args[0]) ? List.copyOf(completed) : List.of())),
                    answers(OwnerProofDomainRepository.class, Map.of(
                            "findByIds", args -> stored.stream().filter(item -> ((Collection<?>) args[0]).contains(item.getId())).toList(),
                            "findAcceptedByLeadIds", args -> stored.stream().filter(OwnerProof::accepted)
                                    .filter(item -> ((Collection<?>) args[0]).contains(item.getBinding().leadId())).toList(),
                            "latestAccountWithdrawal", args -> ofLead(args, byAccount))),
                    answers(OwnerWithdrawalDomainRepository.class, Map.of("latestRecordedAt", args -> ofLead(args, recorded))),
                    answers(LandlordPartyDomainRepository.class, Map.of("lastStopAt",
                            args -> LandlordPartyId.of("01RECORD").equals(args[0]) ? Optional.ofNullable(everything) : Optional.empty())));
        }

        private static Optional<Instant> ofLead(Object[] args, Instant atOrNull) {
            return LEAD.equals(args[0]) ? Optional.ofNullable(atOrNull) : Optional.empty();
        }
    }

    /** The interface with these methods; any other call fails the test. */
    private static <T> T answers(Class<T> type, Map<String, Function<Object[], Object>> methods) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, called, args) -> {
            Function<Object[], Object> answer = methods.get(called.getName());
            if (answer == null) {
                throw new AssertionError("Not expected: " + called.getName());
            }
            return answer.apply(args);
        }));
    }

    private static IntakeState state(InventoryIntake rowOrNull, InventoryIntake resultOrNull, OwnerProof proofOrNull) {
        return state(rowOrNull, resultOrNull, proofOrNull, proofOrNull != null);
    }

    private static IntakeState dead(InventoryIntake row, OwnerProof proof) {
        return state(row, row, proof, false);
    }

    private static IntakeState state(InventoryIntake rowOrNull, InventoryIntake resultOrNull, OwnerProof proofOrNull, boolean live) {
        return state(rowOrNull, resultOrNull, proofOrNull, live, List.of());
    }

    private static IntakeState state(InventoryIntake rowOrNull, InventoryIntake resultOrNull, OwnerProof proofOrNull, boolean live,
                                     List<CaseFacts> cases) {
        IntakeLead lead = new IntakeLead(LEAD, "OL-1", "INVENTORY_PENDING", "RENT_OUT", 1, null, Set.of(), "Ward", false);
        return new IntakeState(lead, Optional.empty(), List.of(), List.of(), null, rowOrNull, null, null, proofOrNull, live, true,
                cases, List.of(), Optional.empty(), resultOrNull, List.of(), List.of());
    }

    private static void assertStop(Instant expected, List<InventoryIntake> completedOnHome, List<OwnerProof> named) {
        assertEquals(Optional.ofNullable(expected), LandlordStopChecks.latestStop(completedOnHome, named));
    }

    private static Instant at(int hours) {
        return T0.plusSeconds(3600L * hours);
    }

    /** A completed row that names the evidence of the same letter; of two at one time the higher id is the later. */
    private static InventoryIntake result(String letter, String leadId, int completedAfterHours) {
        return row("01ROW" + letter, leadId, IntakeStatus.COMPLETED, null, "01PROOF" + letter, at(completedAfterHours));
    }

    private static InventoryIntake row(String id, String leadId, IntakeStatus status, IntakeTarget targetOrNull,
                                       String proofIdOrNull, Instant completedAtOrNull) {
        boolean completed = completedAtOrNull != null;
        return InventoryIntake.load(id, 1, leadId, 1, SOURCE, status, 1L, List.of(), targetOrNull, List.of(), Map.of(),
                completed ? HOME : null, proofIdOrNull, completed ? "b".repeat(64) : null, completed ? "01SALE" : null,
                completedAtOrNull, T0, T0);
    }

    /** Accepted by a call at this hour, after the landlord's one stop. */
    private static OwnerProof called(String letter, String leadId, int hours, Instant withdrawnAt) {
        return evidence(letter, leadId, hours, withdrawnAt, 1);
    }

    private static OwnerProof evidence(String letter, String leadId, int hours, Instant withdrawnAt, int stops) {
        return OwnerProof.loadPaper("01PROOF" + letter, "01ROW" + letter, new ProofBinding(leadId, 1, "01CHECKLIST", "scope"),
                "landlord-check-2026-12", at(hours), withdrawnAt, null, OwnerCheckState.DONE, "01MANAGER", "Met the landlord", at(hours),
                new PaperEvidence("01RECORD", stops, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4), "HS-2026-00001",
                        null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(), "LANDLORD", null, null, null, null, null, null));
    }

    private static OwnerProof waiting() {
        return OwnerProof.recorded("01PROOFA", "01ROWA", new ProofBinding(LEAD, 1, "01CHECKLIST", "scope"),
                new PaperEvidence("01RECORD", 1, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4), "HS-2026-00001",
                        "Record Holder", "+84990000000", "01SALE", T0, null, List.of(), null, null, null, null, null, null, null));
    }

    private static OwnerProof proof(String letter, Instant withdrawnAt, Instant correctedAt, Instant voidedAt) {
        return OwnerProof.loadPaper("01PROOF" + letter, "01ROW" + letter, new ProofBinding(LEAD, 1, "01CHECKLIST", "scope"),
                "paper-check-2026-12", T0, withdrawnAt, voidedAt, OwnerCheckState.DONE, "01MANAGER", "Met the landlord", T0,
                new PaperEvidence("01RECORD", 0, PaperDocumentType.TITLE_CERTIFICATE, LocalDate.of(2020, 5, 4), "HS-2026-00001",
                        null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(), "LANDLORD", null, correctedAt, null, null, null,
                        T0));
    }
}
