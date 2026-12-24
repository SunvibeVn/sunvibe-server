package vn.sunvibe.auth.core.application.service.staff;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.domain.model.user.aggregate.AppUser;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.auth.core.domain.model.user.vo.UserId;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;

import java.util.Optional;
import java.util.Set;

/**
 * Where a notice of new work may go (acquisition-owner-lead-queue-ui DS-D15b): asked when it is written and again when it
 * leaves, so an account that was locked, lost its role or changed its address in between is met as it is.
 */
@Component
@RequiredArgsConstructor
public class StaffNoticeChecks {

    private static final Set<String> MANAGERS = Set.of(RoleName.SALE_LEADER.name(), RoleName.SALES_MANAGER.name());
    private static final Set<String> LEAD_HOLDERS = Set.of(RoleName.SALE.name(), RoleName.SALE_LEADER.name(),
            RoleName.SALES_MANAGER.name());

    private final UserDomainRepository userRepository;

    /** The verified address of an account that may sign in and holds a role for the kind; empty otherwise, never why. */
    public Optional<String> addressFor(String userId, StaffNoticeKind kind) {
        if (userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        return userRepository.findById(UserId.from(userId))
                .filter(AppUser::canAuthenticate)
                .filter(AppUser::isEmailVerified)
                .filter(user -> user.getUserRoles() != null && user.getUserRoles().stream().anyMatch(rolesFor(kind)::contains))
                .map(user -> user.getEmail().getValue());
    }

    private static Set<String> rolesFor(StaffNoticeKind kind) {
        return switch (kind) {
            case LEAD_ASSIGNED -> LEAD_HOLDERS;
            case SURVEY_REVIEW_WAITING, LEAD_UNASSIGNED -> MANAGERS;
        };
    }
}
