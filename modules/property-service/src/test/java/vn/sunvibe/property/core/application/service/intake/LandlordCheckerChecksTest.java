package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLeadPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.property.core.domain.model.intake.IntakeSourceRef;
import vn.sunvibe.property.core.domain.model.intake.IntakeStatus;
import vn.sunvibe.property.core.domain.model.intake.InventoryIntake;
import vn.sunvibe.property.core.domain.model.party.LandlordParty;
import vn.sunvibe.property.core.domain.model.party.LandlordPartyId;
import vn.sunvibe.property.core.domain.model.property.enums.AssetType;
import vn.sunvibe.property.core.domain.model.property.enums.RentalLayout;
import vn.sunvibe.property.core.domain.policy.party.LandlordCheckerPolicy.RecordFacts;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;
import vn.sunvibe.property.core.domain.repository.InventoryIntakeDomainRepository;
import vn.sunvibe.property.core.domain.repository.OwnerProofDomainRepository;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Who had a part in a landlord's record, when its leads stood on many surveys (property-create paper-owner spec 5.2). */
class LandlordCheckerChecksTest {

    private static final Instant NOW = Instant.parse("2026-12-01T03:00:00Z");
    private static final String LEAD = "01LEAD";
    private static final int VISITS = SourceVisitorPort.MAX_REVISIONS + 1;

    @Test
    void recordFacts_moreVisitsThanOneRead_everyVisitor() {
        RecordFacts facts = facts(revisions -> {
            if (revisions.size() > SourceVisitorPort.MAX_REVISIONS) {
                throw new IllegalArgumentException("Too many for one read.");
            }
            return visits(revisions);
        }, null);

        assertEquals(IntStream.range(0, VISITS).boxed().flatMap(number -> List.of("visitor of " + number, "recorder of " + number)
                .stream()).collect(Collectors.toSet()), facts.visitorsOrNull());
    }

    /** One visit without an answer, whichever it is, and nobody knows who is independent. */
    @Test
    void recordFacts_oneVisitWithoutAnswer_nobodyIsKnown() {
        for (String silent : List.of("0", String.valueOf(VISITS - 1))) {
            assertNull(facts(revisions -> visits(revisions.stream().filter(id -> !id.equals(silent)).collect(Collectors.toSet())),
                    null).visitorsOrNull(), silent);
        }
    }

    /** No row of the lead stands on that survey yet, so only the work on the lead can tell of it. */
    @Test
    void recordFacts_surveyOfNowWithoutAnswer_nobodyIsKnown() {
        assertNotNull(facts(LandlordCheckerChecksTest::visits, "now").visitorsOrNull());

        assertNull(facts(revisions -> visits(revisions.stream().filter(id -> !id.equals("now")).collect(Collectors.toSet())), "now")
                .visitorsOrNull());
    }

    @Test
    void recordFacts_leadWithoutAnswer_nobodyIsKnown() {
        assertNull(facts(LandlordCheckerChecksTest::visits, null, Map.of()).visitorsOrNull());
    }

    private static Map<String, SourceVisitorFacts> visits(Set<String> revisions) {
        return revisions.stream().collect(Collectors.toMap(Function.identity(),
                id -> new SourceVisitorFacts("visitor of " + id, "recorder of " + id)));
    }

    /** Of one lead whose rows stood on that many surveys; now it stands on this one, or on none that counts. */
    private static RecordFacts facts(SourceVisitorPort surveys, String nowOrNull) {
        return facts(surveys, nowOrNull,
                Map.of(LEAD, new IntakeLead(LEAD, "L-1", "NEW", "RENT_OUT", 1, null, Set.of(), null, false)));
    }

    private static RecordFacts facts(SourceVisitorPort surveys, String nowOrNull, Map<String, IntakeLead> leads) {
        List<InventoryIntake> rows = IntStream.range(0, VISITS).mapToObj(LandlordCheckerChecksTest::row).toList();
        IntakeWork work = new IntakeWork(null, cycles -> Map.of(LEAD, new SourceStandingFacts(nowOrNull, false, null, List.of())),
                surveys, answers(IntakeTrailDomainRepository.class, "actorsOfLeads", Map.of()));
        LandlordCheckerChecks checks = new LandlordCheckerChecks(work, surveys,
                answers(IntakeLeadPort.class, "systemFacts", leads),
                answers(InventoryIntakeDomainRepository.class, "findByLeadIds", rows),
                answers(OwnerProofDomainRepository.class, "findByPartyId", List.of()), null, null, null, null);
        return checks.recordFacts(LandlordParty.create(LandlordPartyId.of("01RECORD"), "Record Holder", "+84990000000", "01SALE", NOW),
                LEAD);
    }

    private static InventoryIntake row(int number) {
        IntakeSourceRef source = new IntakeSourceRef(String.valueOf(number), "a".repeat(64), RentalLayout.WHOLE, AssetType.HOUSE,
                "20242", "1 bach dang", null, null);
        return InventoryIntake.load("01ROW" + number, number + 1, LEAD, 1, source, IntakeStatus.DRAFT, 1L, List.of(), null, List.of(),
                Map.of(), null, null, null, null, null, NOW, NOW);
    }

    /** The interface with this one method; any other call fails the test. */
    private static <T> T answers(Class<T> type, String method, Object answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, called, arguments) -> {
            if (!called.getName().equals(method)) {
                throw new AssertionError("Not expected: " + called.getName());
            }
            return answer;
        }));
    }
}
