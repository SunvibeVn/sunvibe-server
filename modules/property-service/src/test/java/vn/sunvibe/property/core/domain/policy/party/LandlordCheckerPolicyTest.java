package vn.sunvibe.property.core.domain.policy.party;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy.Work;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy.EvidenceFacts;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy.RecordFacts;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** property-create paper-owner spec 5.2: who may not check evidence on paper. Each row has one reason and no other. */
class LandlordCheckerPolicyTest {

    private static final String CHECKER = "01CHECKER";
    private static final Set<String> VISITORS = Set.of("01SURVEYOR", "01RECORDER");
    private static final Set<String> RECORDERS = Set.of("01SALE");

    private final List<Executable> rows = new ArrayList<>();

    private void row(String name, boolean excluded, EvidenceFacts facts) {
        rows.add(() -> assertEquals(excluded, LandlordCheckerPolicy.excluded(CHECKER, facts), name));
    }

    private static Work work(String assignee, String earlier, String surveyor, String recorder, String actor) {
        return new Work(assignee, Set.of(earlier), surveyor, recorder, Set.of(actor));
    }

    private static final Work OTHERS = work("01SALE", "01EARLIER", "01SURVEYOR", "01RECORDER", "01ACTOR");

    @Test
    void excluded_eachReason() {
        row("a stranger, the contact was never verified", false,
                new EvidenceFacts(OTHERS, VISITORS, RECORDERS, "01CREATOR", false, "01TYPER", "01TYPER"));
        row("a stranger, a lead nobody holds", false, new EvidenceFacts(new Work(null, Set.of(), null, null, Set.of()), Set.of(),
                Set.of(), null, false, null, null));
        for (Work worked : List.of(work(CHECKER, "01EARLIER", "01SURVEYOR", "01RECORDER", "01ACTOR"),
                work("01SALE", CHECKER, "01SURVEYOR", "01RECORDER", "01ACTOR"),
                work("01SALE", "01EARLIER", CHECKER, "01RECORDER", "01ACTOR"),
                work("01SALE", "01EARLIER", "01SURVEYOR", CHECKER, "01ACTOR"),
                work("01SALE", "01EARLIER", "01SURVEYOR", "01RECORDER", CHECKER))) {
            row("worked the lead, " + worked, true, new EvidenceFacts(worked, VISITORS, RECORDERS, "01CREATOR", true, "01TYPER", "01TYPER"));
        }
        row("made or recorded an earlier survey", true,
                new EvidenceFacts(OTHERS, Set.of("01SURVEYOR", CHECKER), RECORDERS, "01CREATOR", true, "01TYPER", "01TYPER"));
        row("nobody knows who made a survey", true, new EvidenceFacts(OTHERS, null, RECORDERS, "01CREATOR", true, "01TYPER", "01TYPER"));
        row("recorded evidence since the last acceptance", true,
                new EvidenceFacts(OTHERS, VISITORS, Set.of("01SALE", CHECKER), "01CREATOR", true, "01TYPER", "01TYPER"));
        for (boolean verified : new boolean[] {false, true}) {
            row("made the record, verified " + verified, true,
                    new EvidenceFacts(OTHERS, VISITORS, RECORDERS, CHECKER, verified, "01TYPER", "01TYPER"));
            row("typed the name, verified " + verified, !verified,
                    new EvidenceFacts(OTHERS, VISITORS, RECORDERS, "01CREATOR", verified, CHECKER, "01TYPER"));
            row("typed the phone, verified " + verified, !verified,
                    new EvidenceFacts(OTHERS, VISITORS, RECORDERS, "01CREATOR", verified, "01TYPER", CHECKER));
        }

        assertAll(rows);
    }

    private static RecordFacts record(Work secondLead, Set<String> visitors, String waiting, String creator, String typer,
                                      String changedIt) {
        return new RecordFacts(List.of(OTHERS, secondLead), visitors, Set.of(waiting), creator, Set.of("01TYPER", typer),
                Set.of(changedIt));
    }

    /** Spec 5.2, second row: of every lead of the record one that somebody worked is enough. */
    @Test
    void excludedFromRecord_eachRow() {
        List<Executable> cases = new ArrayList<>();
        cases.add(() -> assertFalse(LandlordCheckerPolicy.excluded(CHECKER,
                record(OTHERS, VISITORS, "01WAITS", "01CREATOR", "01OTHER", "01MANAGER")), "a stranger"));
        cases.add(() -> assertFalse(LandlordCheckerPolicy.excluded(CHECKER,
                new RecordFacts(List.of(), Set.of(), Set.of(), "01CREATOR", Set.of(), Set.of())), "nothing is known of anybody"));
        for (Work worked : List.of(work(CHECKER, "01EARLIER", "01SURVEYOR", "01RECORDER", "01ACTOR"),
                work("01SALE", CHECKER, "01SURVEYOR", "01RECORDER", "01ACTOR"),
                work("01SALE", "01EARLIER", CHECKER, "01RECORDER", "01ACTOR"),
                work("01SALE", "01EARLIER", "01SURVEYOR", CHECKER, "01ACTOR"),
                work("01SALE", "01EARLIER", "01SURVEYOR", "01RECORDER", CHECKER))) {
            cases.add(() -> assertTrue(LandlordCheckerPolicy.excluded(CHECKER,
                    record(worked, VISITORS, "01WAITS", "01CREATOR", "01OTHER", "01MANAGER")), "worked one lead, " + worked));
        }
        cases.add(() -> assertTrue(LandlordCheckerPolicy.excluded(CHECKER,
                record(OTHERS, Set.of("01SURVEYOR", CHECKER), "01WAITS", "01CREATOR", "01OTHER", "01MANAGER")), "an earlier survey"));
        cases.add(() -> assertTrue(LandlordCheckerPolicy.excluded(CHECKER,
                record(OTHERS, VISITORS, CHECKER, "01CREATOR", "01OTHER", "01MANAGER")), "recorded what waits"));
        cases.add(() -> assertTrue(LandlordCheckerPolicy.excluded(CHECKER,
                record(OTHERS, VISITORS, "01WAITS", CHECKER, "01OTHER", "01MANAGER")), "made the record"));
        cases.add(() -> assertTrue(LandlordCheckerPolicy.excluded(CHECKER,
                record(OTHERS, VISITORS, "01WAITS", "01CREATOR", CHECKER, "01MANAGER")), "typed the contact"));
        cases.add(() -> assertTrue(LandlordCheckerPolicy.excluded(CHECKER,
                record(OTHERS, VISITORS, "01WAITS", "01CREATOR", "01OTHER", CHECKER)), "changed it since the mark"));

        assertAll(cases);
    }

    @Test
    void excludedFromRecord_unknownVisitor_everybody() {
        assertTrue(LandlordCheckerPolicy.excluded(CHECKER, record(OTHERS, null, "01WAITS", "01CREATOR", "01OTHER", "01MANAGER")));
    }

    /** The record that a corrected answer names: only who made it, or typed a contact that nobody has verified. */
    @Test
    void madeOrTyped_eachPart() {
        assertTrue(LandlordCheckerPolicy.madeOrTyped(CHECKER, CHECKER, true, "01TYPER", "01TYPER"));
        assertTrue(LandlordCheckerPolicy.madeOrTyped(CHECKER, "01CREATOR", false, CHECKER, "01TYPER"));
        assertTrue(LandlordCheckerPolicy.madeOrTyped(CHECKER, "01CREATOR", false, "01TYPER", CHECKER));
        assertFalse(LandlordCheckerPolicy.madeOrTyped(CHECKER, "01CREATOR", true, CHECKER, CHECKER));
        assertFalse(LandlordCheckerPolicy.madeOrTyped(CHECKER, null, false, null, null));
    }
}
