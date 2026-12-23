package vn.sunvibe.auth.core.application.service.staff;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.sunvibe.auth.core.application.usecase.staff.StaffPhoneUseCase;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.auth.core.domain.repository.user.StaffPhoneRepository;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Which phones belong to staff accounts (property-create BR-24; paper-owner spec 7.5): every phone asked is answered, and
 * a set that is too large or holds a value of another form is refused before any read, without the value.
 */
class StaffPhoneServiceTest {

    private static final String HELD = "+84900000001";
    private static final String FREE = "+84900000002";

    private final RecordingPhones repository = new RecordingPhones();
    private final StaffPhoneService service = new StaffPhoneService(repository);

    @Test
    void staffPhones_everyPhoneAsked_isAnswered() {
        repository.held.add(HELD);

        assertEquals(Map.of(HELD, true, FREE, false), service.staffPhones(Set.of(HELD, FREE)));

        assertEquals(List.of(Set.of(HELD, FREE)), repository.askedPhones);
        assertEquals(List.of(RoleName.STAFF.stream().map(RoleName::name).collect(Collectors.toSet())),
                repository.askedRoles);
    }

    @Test
    void staffPhones_251Phones_refusedBeforeAnyRead() {
        Set<String> phones = new HashSet<>();
        for (int number = 0; number <= StaffPhoneUseCase.MAX_PHONES; number++) {
            phones.add(String.format("+849%08d", number));
        }

        assertThrows(IllegalArgumentException.class, () -> service.staffPhones(phones));

        assertEquals(List.of(), repository.askedPhones);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0901234567", "+8490123456", "+84 901234567"})
    void staffPhones_malformedPhone_refusedWithoutTheValue(String malformed) {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> service.staffPhones(Set.of(FREE, malformed)));

        assertFalse(refused.getMessage().contains(malformed), refused.getMessage());
        assertFalse(refused.getMessage().contains(FREE), refused.getMessage());
        assertEquals(List.of(), repository.askedPhones);
    }

    @Test
    void staffPhones_empty_noRead() {
        assertEquals(Map.of(), service.staffPhones(Set.of()));

        assertEquals(List.of(), repository.askedPhones);
    }

    /** Answers the held phones of the asked ones and records each call. */
    private static final class RecordingPhones implements StaffPhoneRepository {

        private final Set<String> held = new HashSet<>();
        private final List<Set<String>> askedPhones = new ArrayList<>();
        private final List<Set<String>> askedRoles = new ArrayList<>();

        @Override
        public Set<String> findHeldByAnyRole(Set<String> phones, Set<String> roleNames) {
            askedPhones.add(Set.copyOf(phones));
            askedRoles.add(Set.copyOf(roleNames));
            Set<String> answer = new HashSet<>(phones);
            answer.retainAll(held);
            return answer;
        }
    }
}
