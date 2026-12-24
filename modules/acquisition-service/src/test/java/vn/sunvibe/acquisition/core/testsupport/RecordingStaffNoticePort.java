package vn.sunvibe.acquisition.core.testsupport;

import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffNoticePort;
import vn.sunvibe.acquisition.core.application.shared.external.notice.StaffWorkNotice;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Hand-written fake of the staff notices: keeps what was written and refuses whom the test names. */
public class RecordingStaffNoticePort implements StaffNoticePort {

    public final List<StaffWorkNotice> written = new ArrayList<>();
    public final List<String> managers = new ArrayList<>();
    public final Set<String> refused = new HashSet<>();

    @Override
    public boolean send(StaffWorkNotice notice) {
        if (refused.contains(notice.userId())) {
            return false;
        }
        written.add(notice);
        return true;
    }

    @Override
    public List<String> managerIds() {
        return List.copyOf(managers);
    }
}
