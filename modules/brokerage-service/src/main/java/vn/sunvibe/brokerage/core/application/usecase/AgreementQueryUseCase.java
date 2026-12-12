package vn.sunvibe.brokerage.core.application.usecase;

import vn.sunvibe.brokerage.core.application.query.AgreementDetailView;
import vn.sunvibe.brokerage.core.application.query.OwnerAgreementsView;
import vn.sunvibe.brokerage.core.application.query.SurveyTermsView;

/** Use Case - the reads of a brokerage agreement. */
public interface AgreementQueryUseCase {

    /**
     * The detail of an agreement (brokerage-agreement US-4 AC-3 part) for staff who may see its basis lead
     * (brokerage-agreement BR-16). Every answered read writes one access-log row in the same transaction, and no row
     * when it is refused (brokerage-agreement BR-17). Each version answers its paper record without its recorder; the
     * activation statement is that of the awaiting version's basis, none for a version the owner confirmed online where
     * the landlord's online answers are off; the recording statement is answered while the latest version waits for its
     * owner (E05-S11 spec S11-D6, S11-D12).
     *
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException a malformed or unknown id, or a
     *                                                                                    basis lead the viewer may not
     *                                                                                    see; one answer for all three
     */
    AgreementDetailView detail(String agreementId, StaffViewer viewer);

    /**
     * The survey proposal of the agreement's draft terms (brokerage-agreement US-1 AC-3; E05-S3 spec S3-D11, S3-D12) for
     * staff who may see its basis lead: the G8 values of the survey revision the draft's intake rests on, for the unit's
     * space; the empty proposal when that revision is no longer the current one or the unit has no surveyed space. It
     * writes nothing, no access log included.
     *
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException a malformed or unknown id, or a
     *                                                                                    basis lead the viewer may not
     *                                                                                    see
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  the agreement has no draft
     */
    SurveyTermsView surveyTerms(String agreementId, StaffViewer viewer);

    /**
     * The caller's agreements that hold a version sent to them, as the owner reads them in their account
     * (brokerage-agreement US-2 AC-1, AC-4; E05-S5 spec S5-D1, 3.1): newest sending first, at most 50, every sent version
     * in its effective state, the statement of the version they may answer now. Every agreement answered writes one
     * OWNER_DETAIL_READ access row (BR-17). A caller who is not an eligible owner (a staff role, a locked account) gets
     * the empty answer, exactly what an owner with no agreement gets, and nothing is read or written (US-2 AC-1). The
     * old path behind the switch of E05-S11 spec S11-D16: where the landlord's online answers are off (every deployed
     * environment), the list is not found for every caller, before any read.
     *
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException the landlord's online answers
     *                                                                                    are off
     */
    OwnerAgreementsView ownerAgreements(String ownerUserId);
}
