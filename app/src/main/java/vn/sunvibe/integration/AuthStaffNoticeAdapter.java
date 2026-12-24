package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffNoticePort;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkNotice;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeKind;
import vn.sunvibe.auth.core.application.usecase.staff.StaffNoticeUseCase;

import java.util.List;

/**
 * Cross-module composition (acquisition-owner-lead-queue-ui DS-D16; ADR-009): passes the notices of new work to
 * auth-service's published {@link StaffNoticeUseCase}, in the caller's transaction. Who may get one stays in auth.
 */
@Component
@RequiredArgsConstructor
public class AuthStaffNoticeAdapter implements StaffNoticePort {

    private final StaffNoticeUseCase staffNoticeUseCase;

    @Override
    public boolean send(StaffWorkNotice notice) {
        return staffNoticeUseCase.notifyStaff(notice.userId(), StaffNoticeKind.valueOf(notice.kind().name()),
                notice.requestCodes());
    }

    @Override
    public List<String> managerIds() {
        return staffNoticeUseCase.listLeadManagerIds();
    }
}
