package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.shared.external.user.OwnerStandingPort;
import vn.sunvibe.property.core.application.shared.external.user.StaffContactPort;
import vn.sunvibe.property.core.application.shared.external.user.UserDirectoryPort;
import vn.sunvibe.property.core.domain.model.intake.OwnerCheckState;
import vn.sunvibe.property.core.domain.model.intake.OwnerProof;
import vn.sunvibe.property.core.domain.model.intake.PaperDocumentType;
import vn.sunvibe.property.core.domain.model.intake.PaperEvidence;
import vn.sunvibe.property.core.domain.model.intake.ProofBinding;
import vn.sunvibe.property.core.domain.model.party.CheckMethod;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyState;
import vn.sunvibe.property.core.domain.model.party.LandlordStandingFacts;
import vn.sunvibe.property.core.domain.repository.InventoryReadRepository;
import vn.sunvibe.property.core.domain.repository.LandlordPartyDomainRepository;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Which proof carries the steps after the check, and which one a completion (property-create paper-owner spec 4.4). */
class PaperProofChecksTest {

    private static final Instant T0 = Instant.parse("2026-12-01T03:00:00Z");
    private static final ProofBinding BINDING = new ProofBinding("01LEAD", 1, "01CHECKLIST", "scope");
    private static final String PHONE = "+84837000001";
    private static final Map<String, Boolean> NO_STAFF = Map.of(PHONE, false);
    private static final LandlordStandingFacts IN_USE = record(LandlordPartyState.ACTIVE, false, PHONE, false);

    /** What the checks answer for every other step, and for a completion. */
    private record Carries(boolean anyStep, boolean completion) {
    }

    private static final Carries BOTH = new Carries(true, true);
    private static final Carries NEITHER = new Carries(false, false);
    private static final Carries COMPLETION_ONLY = new Carries(false, true);

    @Test
    void carries_eachRow() {
        assertEquals(NEITHER, account(OwnerCheckState.REQUIRED, true), "an account waits for its check");
        assertEquals(BOTH, account(OwnerCheckState.DONE, true), "an account, checked");
        assertEquals(NEITHER, account(OwnerCheckState.DONE, false), "an account that lost its sign-in");
        assertEquals(NEITHER, carries(null, false, IN_USE, NO_STAFF), "nothing is there");
        assertEquals(NEITHER, carries(paper(OwnerCheckState.REQUIRED, null), true, IN_USE, NO_STAFF), "paper waits for its check");
        assertEquals(NEITHER, carries(paper(OwnerCheckState.REFUSED, null), true, IN_USE, NO_STAFF), "paper that was refused");
        assertEquals(NEITHER, carries(paper(OwnerCheckState.DONE, T0), true, IN_USE, NO_STAFF), "an acceptance that was cancelled");
        assertEquals(NEITHER, carries(accepted(), false, IN_USE, NO_STAFF), "accepted, not live");
        assertEquals(BOTH, carries(accepted(), true, IN_USE, NO_STAFF), "accepted, a landlord in use");
        assertEquals(COMPLETION_ONLY, carries(accepted(), true, IN_USE, Map.of(PHONE, true)), "a staff phone");
        assertEquals(COMPLETION_ONLY, carries(accepted(), true, IN_USE, Map.of()), "a phone without an answer");
        assertEquals(NEITHER, onRecord(record(LandlordPartyState.ACTIVE, false, null, false)), "no phone");
        assertEquals(NEITHER, onRecord(record(LandlordPartyState.ACTIVE, true, null, false)), "a released phone");
        assertEquals(NEITHER, onRecord(record(LandlordPartyState.ACTIVE, true, PHONE, false)), "a recheck is due");
        assertEquals(NEITHER, onRecord(record(LandlordPartyState.STOPPED, false, PHONE, false)), "the landlord stopped");
        assertEquals(NEITHER, onRecord(record(LandlordPartyState.ACTIVE, false, PHONE, true)), "a discarded record");
        assertEquals(NEITHER, onRecord(null), "a record that is gone");
    }

    /** Only the check of the account's own confirmation is asked: no record, no phone, and no account a second time. */
    @Test
    void carries_account_readsNoRecord() {
        PaperProofChecks checks = checks(new IntakeOwners(never(InventoryReadRepository.class),
                never(UserDirectoryPort.class), never(OwnerStandingPort.class), never(StaffContactPort.class),
                never(LandlordPartyDomainRepository.class)));

        assertEquals(BOTH, both(checks, state(account(OwnerCheckState.DONE), true)));
        assertEquals(NEITHER, both(checks, state(account(OwnerCheckState.REQUIRED), true)));
        assertEquals(NEITHER, both(checks, state(null, false)));
    }

    private static Carries account(OwnerCheckState check, boolean live) {
        return carries(account(check), live, null, Map.of());
    }

    private static Carries onRecord(LandlordStandingFacts factsOrNull) {
        return carries(accepted(), true, factsOrNull, NO_STAFF);
    }

    private static Carries carries(OwnerProof proofOrNull, boolean live, LandlordStandingFacts factsOrNull,
                                   Map<String, Boolean> staffPhones) {
        IntakeOwners owners = new IntakeOwners(never(InventoryReadRepository.class), never(UserDirectoryPort.class),
                never(OwnerStandingPort.class), phones -> staffPhones,
                only(LandlordPartyDomainRepository.class, "findStandings", () -> Optional.ofNullable(factsOrNull).stream().toList()));
        return both(checks(owners), state(proofOrNull, live));
    }

    /** Without what only a decision under the lock of the record asks. */
    private static PaperProofChecks checks(IntakeOwners owners) {
        return new PaperProofChecks(owners, null, null, null, null, null, null);
    }

    private static Carries both(PaperProofChecks checks, IntakeState state) {
        return new Carries(checks.carries(state), checks.carriesCompletion(state));
    }

    private static IntakeState state(OwnerProof proofOrNull, boolean live) {
        return new IntakeState(null, Optional.empty(), List.of(), List.of(), null, null, null, null, proofOrNull, live,
                proofOrNull != null && proofOrNull.isPaper(), List.of(), List.of(), Optional.empty(), null, List.of(), List.of());
    }

    private static OwnerProof account(OwnerCheckState check) {
        return OwnerProof.load("01PROOF", "01INTAKE", "01REQUEST", BINDING, "01ACCOUNT", "owner-link-2026-11", T0, null, null, check, 0,
                null, null, 0, null, null, null);
    }

    private static OwnerProof accepted() {
        return paper(OwnerCheckState.DONE, null);
    }

    private static OwnerProof paper(OwnerCheckState check, Instant cancelledAt) {
        return OwnerProof.loadPaper("01PROOF", "01INTAKE", BINDING, "paper-check-2026-12", T0, null, null, check, "01MANAGER",
                "Met the landlord", T0, new PaperEvidence("01RECORD", 0, PaperDocumentType.TITLE_CERTIFICATE,
                        LocalDate.of(2020, 5, 4), "HS-2026-00001", null, null, "01SALE", T0, CheckMethod.IN_PERSON, List.of(),
                        "LANDLORD", null, null, cancelledAt, null, null, T0));
    }

    private static LandlordStandingFacts record(LandlordPartyState state, boolean recheckDue, String phoneOrNull, boolean discarded) {
        return new LandlordStandingFacts("01RECORD", state, 0, recheckDue, phoneOrNull, discarded);
    }

    private static <T> T never(Class<T> type) {
        return only(type, "nothing", () -> null);
    }

    /** The interface with this one method; any other call fails the test. */
    private static <T> T only(Class<T> type, String method, Supplier<Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, called, args) -> {
            if (!called.getName().equals(method)) {
                throw new AssertionError("Not expected: " + called.getName());
            }
            return answer.get();
        }));
    }
}
