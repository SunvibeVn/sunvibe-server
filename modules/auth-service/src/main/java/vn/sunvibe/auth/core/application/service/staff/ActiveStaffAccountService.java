package vn.sunvibe.auth.core.application.service.staff;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.auth.core.application.usecase.staff.ActiveStaffAccount;
import vn.sunvibe.auth.core.application.usecase.staff.ActiveStaffAccountUseCase;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.repository.user.StaffAccountRow;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who is active Sunvibe staff (auth-roles BR-7; listing-publish E06-S11 spec 5.7, E06S11-P9). The list and the check
 * share one rule: {@link AppUser#SIGN_IN_BLOCKED_STATUSES}, not soft-deleted, any role of {@link RoleName#STAFF}. The
 * check reads the one account, so it also knows staff beyond the list's cut. Names are never logged.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ActiveStaffAccountService implements ActiveStaffAccountUseCase {

    /** The most accounts one list returns, as the lead assignee list. */
    static final int MAX_LISTED_STAFF = 500;

    private static final Set<String> STAFF_ROLES = RoleName.STAFF.stream().map(RoleName::name)
            .collect(Collectors.toUnmodifiableSet());

    private final UserDomainRepository userRepository;

    @Transactional(readOnly = true)
    @Override
    public boolean isActiveStaff(String userId) {
        if (userId == null || userId.isBlank()) {
            return false;
        }
        return userRepository.findById(UserId.from(userId))
                .filter(AppUser::canAuthenticate)
                .filter(user -> user.getDeletedAt() == null)
                .filter(AppUser::isStaff)
                .isPresent();
    }

    @Transactional(readOnly = true)
    @Override
    public List<ActiveStaffAccount> listActiveStaff() {
        // one more than the cap tells a cut list from one of exactly 500
        List<StaffAccountRow> rows = userRepository.findSignInAbleByAnyRole(STAFF_ROLES, MAX_LISTED_STAFF + 1);
        Map<String, String> namesById = new LinkedHashMap<>();
        rows.stream().sorted(StaffAccountRow.nameOrder())
                .forEach(row -> namesById.putIfAbsent(row.userId(), row.fullName()));
        if (namesById.size() > MAX_LISTED_STAFF) {
            log.warn("Active staff list is cut at its limit of {} accounts; later accounts are not listed",
                    MAX_LISTED_STAFF);
        }
        return namesById.entrySet().stream()
                .limit(MAX_LISTED_STAFF)
                .map(entry -> new ActiveStaffAccount(entry.getKey(), entry.getValue()))
                .toList();
    }
}
