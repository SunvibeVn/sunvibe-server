package vn.sunvibe.auth.core.application.service.staff;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.auth.core.application.usecase.staff.StaffPhoneUseCase;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.auth.core.domain.repository.user.StaffPhoneRepository;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Which phones belong to staff accounts, by {@link RoleName#STAFF} (property-create BR-24; paper-owner spec 7.5, PL-24).
 * No phone is logged or quoted.
 */
@Service
@RequiredArgsConstructor
public class StaffPhoneService implements StaffPhoneUseCase {

    private static final Pattern PHONE = Pattern.compile("\\+84[0-9]{9}");
    private static final Set<String> STAFF_ROLES = RoleName.STAFF.stream().map(RoleName::name)
            .collect(Collectors.toUnmodifiableSet());

    private final StaffPhoneRepository phoneRepository;

    @Transactional(readOnly = true)
    @Override
    public Map<String, Boolean> staffPhones(Set<String> phones) {
        if (phones.size() > MAX_PHONES) {
            throw new IllegalArgumentException("At most " + MAX_PHONES + " phones are asked at once.");
        }
        if (phones.stream().anyMatch(phone -> phone == null || !PHONE.matcher(phone).matches())) {
            throw new IllegalArgumentException("A phone must be +84 and 9 digits.");
        }
        if (phones.isEmpty()) {
            return Map.of();
        }
        Set<String> held = phoneRepository.findHeldByAnyRole(phones, STAFF_ROLES);
        Map<String, Boolean> standings = new HashMap<>();
        phones.forEach(phone -> standings.put(phone, held.contains(phone)));
        return Collections.unmodifiableMap(standings);
    }
}
