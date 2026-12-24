package vn.sunvibe.auth.core.infrastructure.persistence.adapter.user;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import vn.sunvibe.auth.core.domain.repository.user.StaffPhoneRepository;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Native on purpose: a managed entity may hold an old phone or role, and a username without a key is compared by its last
 * nine digits, whatever was typed before or between them. Cutting off a prefix instead would be wrong for a number whose
 * own digits begin with 84, such as 0841234567.
 */
@Service
public class StaffPhoneRepositoryAdapter implements StaffPhoneRepository {

    private static final int NATIONAL_DIGITS = 9;

    private static final String HELD_BY_ANY_ROLE = """
            select u.phone_key from users u
            where u.phone_key in (:phones) and u.deleted_at is null
              and exists (select 1 from user_roles ur join roles r on r.id = ur.role_id
                          where ur.user_id = u.id and r.name in (:roles))
            union
            select '+84' || right(regexp_replace(u.username, '[^0-9]', '', 'g'), 9) from users u
            where u.phone_key is null and u.username is not null and u.deleted_at is null
              and right(regexp_replace(u.username, '[^0-9]', '', 'g'), 9) in (:lastNine)
              and exists (select 1 from user_roles ur join roles r on r.id = ur.role_id
                          where ur.user_id = u.id and r.name in (:roles))
            """;

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public Set<String> findHeldByAnyRole(Set<String> phones, Set<String> roleNames) {
        if (phones.isEmpty() || roleNames.isEmpty()) {
            return Set.of();
        }
        List<String> lastNine = phones.stream().map(phone -> phone.substring(phone.length() - NATIONAL_DIGITS)).toList();
        List<?> rows = entityManager.createNativeQuery(HELD_BY_ANY_ROLE)
                .setParameter("phones", phones)
                .setParameter("lastNine", lastNine)
                .setParameter("roles", roleNames)
                .getResultList();
        Set<String> held = new HashSet<>();
        rows.forEach(phone -> held.add((String) phone));
        return held;
    }
}
