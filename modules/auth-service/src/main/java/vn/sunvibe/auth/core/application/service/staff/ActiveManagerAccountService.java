package vn.sunvibe.auth.core.application.service.staff;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.auth.core.application.usecase.staff.ActiveManagerAccountUseCase;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.auth.core.domain.repository.user.StaffAccountRow;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who may act as a manager now (property-create paper-owner spec 4.6, 7.5): the rule of every staff list of this module,
 * {@link AppUser#SIGN_IN_BLOCKED_STATUSES} and not soft-deleted (auth-roles BR-7), for three roles.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ActiveManagerAccountService implements ActiveManagerAccountUseCase {

    /** The most accounts one answer holds, as the active staff list. */
    static final int MAX_LISTED_MANAGERS = 500;

    private static final Set<String> MANAGER_ROLES = Set.of(RoleName.SALES_MANAGER.name(), RoleName.ADMIN.name(),
            RoleName.SUPER_ADMIN.name());

    private final UserDomainRepository userRepository;

    @Transactional(readOnly = true)
    @Override
    public Set<String> activeManagers() {
        // one more than the cap tells a cut list from one of exactly 500
        List<String> ids = userRepository.findSignInAbleByAnyRole(MANAGER_ROLES, MAX_LISTED_MANAGERS + 1).stream()
                .map(StaffAccountRow::userId)
                .distinct()
                .toList();
        if (ids.size() > MAX_LISTED_MANAGERS) {
            log.warn("Active manager list is cut at its limit of {} accounts; later accounts are not listed",
                    MAX_LISTED_MANAGERS);
        }
        return ids.stream().limit(MAX_LISTED_MANAGERS).collect(Collectors.toUnmodifiableSet());
    }
}
