package vn.sunvibe.auth.core.application.usecase.staff;

import java.util.List;

/**
 * Notices of new work for staff (acquisition-owner-lead-queue-ui DS-D16). Published for one caller, the notice run of
 * acquisition-service, through its adapter in the app module: the ids and the answers never reach HTTP or a log.
 */
public interface StaffNoticeUseCase {

    /**
     * Writes one notice to the queue in the transaction of the caller, which must have one, so it commits with the run or
     * not at all. It is written only for an account that may sign in, holds a role for the kind and has a verified address
     * (DS-D15b); all three are read again when the mail leaves.
     *
     * @param requestCodes the codes of the leads it is about: only texts of the exact form of a request code count, each
     *                     once; the others are left out and counted in the log (DS-25)
     * @return false when nothing was written: no such account, or no code left. Never an exception for either.
     */
    boolean notifyStaff(String userId, StaffNoticeKind kind, List<String> requestCodes);

    /**
     * Every account that may sign in and holds SALE_LEADER or SALES_MANAGER, each once, at most 500 (DS-D9). An
     * administrator without one of the two roles is not among them.
     */
    List<String> listLeadManagerIds();
}
