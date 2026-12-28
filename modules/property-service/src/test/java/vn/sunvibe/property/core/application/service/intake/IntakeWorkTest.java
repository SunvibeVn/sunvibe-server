package vn.sunvibe.property.core.application.service.intake;

import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.application.shared.external.lead.IntakeLead;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSource;
import vn.sunvibe.property.core.application.shared.external.survey.IntakeSourcePort;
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

    /** The trail answers for so many leads at once and no more; every lead still gets its own people, in the order asked. */
    @Test
    void ofEach_moreLeadsThanOneRead_eachItsOwn() {
        int leads = IntakeTrailDomainRepository.MAX_LEADS + 1;
        List<Integer> reads = new ArrayList<>();
        IntakeWork work = new IntakeWork(NO_SOURCE, trail(reads));

        List<OwnerCheckerPolicy.Work> each = work.ofEach(IntStream.range(0, leads).mapToObj(IntakeWorkTest::lead).toList());

        assertEquals(List.of(IntakeTrailDomainRepository.MAX_LEADS, 1), reads);
        assertEquals(IntStream.range(0, leads).mapToObj(number -> Set.of("actor of 01LEAD" + number)).toList(),
                each.stream().map(OwnerCheckerPolicy.Work::intakeActors).toList());
    }

    private static IntakeLead lead(int number) {
        return new IntakeLead("01LEAD" + number, "L-" + number, "NEW", "RENT", 1, null, Set.of(), null, false);
    }

    private static final IntakeSourcePort NO_SOURCE = new IntakeSourcePort() {
        @Override
        public Optional<IntakeSource> currentSource(String leadId, int intentCycle) {
            return Optional.empty();
        }

        @Override
        public List<IntakeSource.MarkedRevision> markedRevisions(String leadId) {
            return List.of();
        }
    };

    /** Only the read of many leads, with its limit. */
    private static IntakeTrailDomainRepository trail(List<Integer> reads) {
        return (IntakeTrailDomainRepository) Proxy.newProxyInstance(IntakeWorkTest.class.getClassLoader(),
                new Class<?>[]{IntakeTrailDomainRepository.class}, (proxy, method, arguments) -> {
                    if (!method.getName().equals("actorsOfLeads")) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    Collection<?> ids = (Collection<?>) arguments[0];
                    if (ids.size() > IntakeTrailDomainRepository.MAX_LEADS) {
                        throw new IllegalArgumentException("Too many leads for one read.");
                    }
                    reads.add(ids.size());
                    return ids.stream().map(String.class::cast)
                            .collect(Collectors.toMap(Function.identity(), id -> Set.of("actor of " + id)));
                });
    }
}
