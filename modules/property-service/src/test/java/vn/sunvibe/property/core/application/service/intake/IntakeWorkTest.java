package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceStandingPort;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorFacts;
import vn.sunvibe.property.core.application.shared.external.survey.SourceVisitorPort;
import vn.sunvibe.property.core.domain.policy.intake.OwnerCheckerPolicy;
import vn.sunvibe.property.core.domain.repository.IntakeTrailDomainRepository;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IntakeWorkTest {

    private static final int LEADS = 251;

    /** The trail and the visits answer for so many at once and no more; every lead still gets its own people, in the order asked. */
    @Test
    void ofEach_moreLeadsThanOneRead_eachItsOwn() {
        List<Integer> reads = new ArrayList<>();

        List<OwnerCheckerPolicy.Work> each = new IntakeWork(null, STANDINGS, visits(reads), trail(reads)).ofEach(leads(LEADS))
                .orElseThrow();

        assertEquals(List.of(250, 1, 250, 1), reads.stream().toList());
        assertEquals(IntStream.range(0, LEADS).mapToObj(IntakeWorkTest::workOf).toList(), each);
    }

    @Test
    void ofEach_noSurveyThatCounts_nobodyVisited() {
        SourceStandingPort none = cycles -> cycles.keySet().stream()
                .collect(Collectors.toMap(Function.identity(), id -> new SourceStandingFacts(null, false, null, List.of())));

        List<OwnerCheckerPolicy.Work> each = new IntakeWork(null, none, visits(new ArrayList<>()), trail(new ArrayList<>()))
                .ofEach(leads(1)).orElseThrow();

        assertEquals(List.of(new OwnerCheckerPolicy.Work("assignee of 0", Set.of(), null, null, Set.of("actor of 01LEAD0"))), each);
    }

    /** Nobody knows who made a visit that has no answer, so nobody may be called independent of it. */
    @Test
    void ofEach_visitWithoutAnswer_empty() {
        SourceVisitorPort silent = revisions -> Map.of();

        assertEquals(Optional.empty(), new IntakeWork(null, STANDINGS, silent, trail(new ArrayList<>())).ofEach(leads(2)));
    }

    private static List<IntakeLead> leads(int count) {
        return IntStream.range(0, count).mapToObj(number -> new IntakeLead("01LEAD" + number, "L-" + number, "NEW", "RENT", number,
                "assignee of " + number, Set.of(), null, false)).toList();
    }

    private static OwnerCheckerPolicy.Work workOf(int number) {
        String revision = "revision of 01LEAD" + number + " in cycle " + number;
        return new OwnerCheckerPolicy.Work("assignee of " + number, Set.of(), "visitor of " + revision, "recorder of " + revision,
                Set.of("actor of 01LEAD" + number));
    }

    private static final SourceStandingPort STANDINGS = cycles -> cycles.entrySet().stream().collect(Collectors.toMap(
            Map.Entry::getKey, lead -> new SourceStandingFacts("revision of " + lead.getKey() + " in cycle " + lead.getValue(), true,
                    null, List.of())));

    private static SourceVisitorPort visits(List<Integer> reads) {
        return revisions -> {
            refuseMoreThan(SourceVisitorPort.MAX_REVISIONS, revisions, reads);
            return revisions.stream().collect(Collectors.toMap(Function.identity(),
                    id -> new SourceVisitorFacts("visitor of " + id, "recorder of " + id)));
        };
    }

    /** Only the read of many leads. */
    private static IntakeTrailDomainRepository trail(List<Integer> reads) {
        return (IntakeTrailDomainRepository) Proxy.newProxyInstance(IntakeWorkTest.class.getClassLoader(),
                new Class<?>[]{IntakeTrailDomainRepository.class}, (proxy, method, arguments) -> {
                    if (!method.getName().equals("actorsOfLeads")) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    Collection<?> ids = (Collection<?>) arguments[0];
                    refuseMoreThan(IntakeTrailDomainRepository.MAX_LEADS, ids, reads);
                    return ids.stream().map(String.class::cast)
                            .collect(Collectors.toMap(Function.identity(), id -> Set.of("actor of " + id)));
                });
    }

    private static void refuseMoreThan(int limit, Collection<?> ids, List<Integer> reads) {
        if (ids.size() > limit) {
            throw new IllegalArgumentException("Too many for one read.");
        }
        reads.add(ids.size());
    }
}
