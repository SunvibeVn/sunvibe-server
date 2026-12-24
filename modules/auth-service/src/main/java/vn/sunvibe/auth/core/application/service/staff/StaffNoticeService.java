package vn.sunvibe.auth.core.application.service.staff;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeUseCase;
import vn.sunvibe.auth.core.domain.model.auth.EmailNotification;
import vn.sunvibe.auth.core.domain.model.auth.StaffNoticeDetail;
import vn.sunvibe.auth.core.domain.model.user.enums.RoleName;
import vn.sunvibe.auth.core.domain.repository.auth.EmailNotificationRepository;
import vn.sunvibe.auth.core.domain.repository.user.StaffAccountRow;
import vn.sunvibe.auth.core.domain.repository.user.UserDomainRepository;
import vn.sunvibe.shared.generator.id.IdGenerator;
import vn.sunvibe.shared.time.AppClock;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Writes the notices of new work to the mail queue (acquisition-owner-lead-queue-ui DS-D16). The log has numbers only: no
 * id, address or code (DS-25).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StaffNoticeService implements StaffNoticeUseCase {

    /** The most accounts one answer holds, as the active staff list. */
    static final int MAX_LISTED_MANAGERS = 500;

    private static final Set<String> MANAGER_ROLES = Set.of(RoleName.SALE_LEADER.name(), RoleName.SALES_MANAGER.name());

    private final UserDomainRepository userRepository;
    private final StaffNoticeChecks checks;
    private final EmailNotificationRepository notifications;
    private final IdGenerator<Long> snowflakeIdGenerator;

    @Transactional(propagation = Propagation.MANDATORY)
    @Override
    public boolean notifyStaff(String userId, StaffNoticeKind kind, List<String> requestCodes) {
        List<String> valid = requestCodes.stream().filter(StaffNoticeDetail::isRequestCode).toList();
        if (valid.size() < requestCodes.size()) {
            log.warn("auth.mail.staff-notice codes-left-out count={}", requestCodes.size() - valid.size());
        }
        Optional<String> address = checks.addressFor(userId, kind);
        if (valid.isEmpty() || address.isEmpty()) {
            return false;
        }
        notifications.save(EmailNotification.staffNotice(snowflakeIdGenerator.generateId(), userId, kind.name(), address.get(),
                StaffNoticeDetail.of(valid.stream().distinct().toList()), AppClock.currentUTC()));
        return true;
    }

    @Transactional(readOnly = true)
    @Override
    public List<String> listLeadManagerIds() {
        // one more than the cap tells a cut list from one of exactly 500
        List<String> ids = userRepository.findSignInAbleByAnyRole(MANAGER_ROLES, MAX_LISTED_MANAGERS + 1).stream()
                .map(StaffAccountRow::userId)
                .distinct()
                .toList();
        if (ids.size() > MAX_LISTED_MANAGERS) {
            log.warn("Lead manager list is cut at its limit of {} accounts; later accounts are not listed",
                    MAX_LISTED_MANAGERS);
        }
        return ids.stream().limit(MAX_LISTED_MANAGERS).toList();
    }
}
