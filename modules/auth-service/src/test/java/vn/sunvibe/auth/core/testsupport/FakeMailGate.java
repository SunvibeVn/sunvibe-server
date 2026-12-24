package vn.sunvibe.auth.core.testsupport;

import vn.sunvibe.auth.core.application.shared.external.email.MailSendGatePort;

/** The mail gate as a test wants it, and what was asked of it. */
public class FakeMailGate implements MailSendGatePort {

    public boolean full;
    public boolean overBudget;
    public int entered;
    public int left;
    public int charged;
    /** How many staff notices the share still lets go. */
    public int staffShare = Integer.MAX_VALUE;
    public boolean noSecondPlace;
    public int staffEntered;
    public int staffCharged;

    @Override
    public boolean tryEnter() {
        if (!full) {
            entered++;
        }
        return !full;
    }

    @Override
    public boolean tryCharge() {
        if (!overBudget) {
            charged++;
        }
        return !overBudget;
    }

    @Override
    public boolean staffShareLeft() {
        return staffShare > 0;
    }

    @Override
    public boolean tryEnterStaff() {
        if (noSecondPlace) {
            return false;
        }
        staffEntered++;
        return true;
    }

    @Override
    public boolean tryChargeStaff() {
        if (staffShare <= 0) {
            return false;
        }
        staffShare--;
        staffCharged++;
        return true;
    }

    @Override
    public void leave() {
        left++;
    }
}
