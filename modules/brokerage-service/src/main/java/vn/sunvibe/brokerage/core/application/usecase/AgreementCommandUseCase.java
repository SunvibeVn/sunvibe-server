package vn.sunvibe.brokerage.core.application.usecase;

import vn.sunvibe.brokerage.core.application.command.AgreementActivateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementCancelCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementConfirmCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementCreateCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementDraftCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementNotSignedCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementOpenDraftCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementPaperRecordCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementRecordPhotoConsentWithdrawalCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementRefuseActivationCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementRejectCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementReleaseSuspensionCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementSendCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementSuspendCommand;
import vn.sunvibe.brokerage.core.application.command.AgreementTerminateCommand;

/** Use Case - the commands of a brokerage agreement. */
public interface AgreementCommandUseCase {

    /** The most due lapses one run of {@link #storeDueLapses()} stores; the next run takes the rest (spec S5-D8). */
    int MAX_LAPSES_PER_RUN = 100;

    /** The most due starts one run of {@link #storeDueStarts()} stores; the next run takes the rest (spec S6-D6). */
    int MAX_STARTS_PER_RUN = 100;

    /** The most due expiries one run of {@link #storeDueExpiries()} stores; the next run takes the rest (S8-D2). */
    int MAX_EXPIRIES_PER_RUN = 100;

    /**
     * The lead's assigned Sale drafts an agreement for one unit of the lead's intake basis (brokerage-agreement US-1
     * AC-1 to AC-4): DRAFTING with its version 1 DRAFT and one history row. In one transaction, the first failing step
     * answers: the transaction type and the period (400); the lead, locked and visible to the actor (404); the actor is
     * its current assignee with SALE or SALE_LEADER (403); the unit's eligibility on the lead's basis (409 with the
     * groups); no unfinished agreement of the unit and type (409).
     *
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException a refused step
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementPeriodException        the period breaks BR-6
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException the lead is not visible
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementExistsException        a concurrent create took the
     *                                                                                    unit first
     */
    AgreementCreateResult create(AgreementCreateCommand command, StaffViewer actor);

    /**
     * The basis lead's assigned Sale replaces the content of the agreement's draft (brokerage-agreement US-1 AC-3, AC-5)
     * and one history row records it. In one transaction, the first failing step answers (E05-S3 spec 3.1): the
     * transaction type and the period (400); the agreement (404); its basis lead, locked and visible to the actor
     * (404); the actor is its current assignee with SALE or SALE_LEADER (403); the draft (409); the data version (409);
     * the unit's eligibility on the draft's own basis (409 with the groups). A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementPeriodException         the period breaks BR-6
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     */
    void editDraft(AgreementDraftCommand command, StaffViewer actor);

    /**
     * The basis lead's assigned Sale locks the agreement's draft for signing with the owner on paper
     * (brokerage-agreement US-1 AC-5; E05-S4 spec 3.2, S4-D6; E05-S11 spec S11-D2, S11-D10): the version AWAITING_OWNER
     * with its locking time and its content locked, the agreement AWAITING_CONFIRMATION, one history row; no landlord
     * notice. In one transaction, the first failing step answers: the agreement (404); its basis lead, locked and visible to the actor (404); the actor
     * is its current assignee with SALE or SALE_LEADER (403); the draft (409 AGREEMENT_NOT_DRAFT); the data version (409
     * CONCURRENT_MODIFICATION); every part of the version present (409 AGREEMENT_VERSION_INCOMPLETE with the missing
     * parts); no mandatory fee with an old English prefill name (BR-8, E-16; E05-S9b spec S9b-D11: 409
     * AGREEMENT_FEE_NAME_NOT_ALLOWED, an entry per fee); the unit's eligibility on the draft's own basis (409 with the
     * groups); sending to owners open on this server (409 AGREEMENT_SENDING_NOT_AVAILABLE). A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         the agreement changed between
     *                                                                                     its read and the write
     */
    void sendDraft(AgreementSendCommand command, StaffViewer actor);

    /**
     * The owner confirms one or several versions sent to them with their current password (brokerage-agreement US-2
     * AC-2, AC-4, AC-5; E05-S5 spec S5-D4 to S5-D6): each version OWNER_CONFIRMED with its own answer and history row,
     * all or nothing. The first failing step answers: the caller is an eligible owner and every item names a version of
     * theirs that was sent (404, one answer for every case); the statement version is current (409); the password (400 on
     * currentPassword, 423 when locked), checked outside any transaction so its count stays; then in one transaction each
     * version still waits for the owner within its 7 days (409, an entry per failing item), the E05-S1 check on each
     * version's basis (409, entries per item), and the writes. A refusal writes nothing.
     * <p>
     * The old path behind the switch of E05-S11 spec S11-D16: where the landlord's online answers are switched off (every
     * deployed environment), it answers 404 before any read.
     *
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  not the caller's sent version,
     *                                                                                     or online answers switched off
     * @throws org.springframework.dao.ConcurrencyFailureException                         an agreement changed between
     *                                                                                     its read and the write
     */
    void confirmByOwner(AgreementConfirmCommand command, String ownerUserId);

    /**
     * The owner declines the version waiting for them, with an optional private reason (brokerage-agreement US-2 AC-3,
     * BR-17; E05-S5 spec S5-D7): the version OWNER_REJECTED, the agreement drafting again, one history row; no password.
     * In one transaction, the first failing step answers: the reason's rule (400 on reason); the caller is an eligible
     * owner and the version is theirs and was sent (404, one answer for every case); the version still waits for them
     * within its 7 days (409). A refusal writes nothing.
     * <p>
     * The old path behind the switch of E05-S11 spec S11-D16: where the landlord's online answers are switched off (every
     * deployed environment), it answers 404 before any read.
     *
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementContentException       the reason breaks its rule
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  not the caller's sent version,
     *                                                                                     or online answers switched off
     */
    void rejectByOwner(AgreementRejectCommand command, String ownerUserId);

    /**
     * The basis lead's assigned Sale records one signed paper document for 1 to 20 versions of one owner, all or nothing
     * (brokerage-agreement US-2 AC-1, AC-4, AC-5, BR-10, BR-16, BR-17; E05-S11 spec S11-D3, S11-D4): each version
     * OWNER_CONFIRMED with its own SIGNED record (the recorder, the time, the recording statement, the document) and one
     * PAPER_RECORDED history row; no event, no notice. In one transaction, the first failing step answers: the
     * document's values (400 on the field); every item's id and agreement, read in agreement-id order (404, one answer);
     * the distinct basis leads, locked in lead-id order and visible to the actor (404); the actor is each lead's current
     * assignee with SALE or SALE_LEADER (403 AGREEMENT_ASSIGNEE_ONLY); every version locked for signing within its 7
     * days (409 AGREEMENT_NOT_AWAITING_PAPER_RECORD, an entry per failing item); every data version (409
     * CONCURRENT_MODIFICATION, an entry per failing item); the recording statement (409 AGREEMENT_STATEMENT_OUTDATED);
     * one owner (409 AGREEMENT_PAPER_OWNERS_DIFFER); the E05-S1 check on each version's basis (409, entries per item);
     * then the writes in agreement-id order. A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementContentException       a document value breaks its rule
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  an agreement or its lead is not
     *                                                                                     visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         an agreement changed between
     *                                                                                     its read and the write
     */
    void recordPaper(AgreementPaperRecordCommand command, StaffViewer actor);

    /**
     * The basis lead's assigned Sale records that the owner did not sign the version locked for signing, with an
     * optional private reason (brokerage-agreement US-2 AC-3, E-6, BR-10, BR-17; E05-S11 spec S11-D3, S11-D5): the
     * version OWNER_REJECTED with its NOT_SIGNED record, the agreement drafting again, one OWNER_NOT_SIGNED history row;
     * no statement, no E05-S1 recheck, no event, no notice. In one transaction, the first failing step answers: the
     * reason's rule (400 on reason); the agreement (404); its basis lead, locked and visible to the actor (404); the
     * actor is its current assignee with SALE or SALE_LEADER (403 AGREEMENT_ASSIGNEE_ONLY); the version locked for
     * signing within its 7 days (409 AGREEMENT_NOT_AWAITING_PAPER_RECORD); the data version (409
     * CONCURRENT_MODIFICATION). A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementContentException       the reason breaks its rule
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         the agreement changed between
     *                                                                                     its read and the write
     */
    void recordNotSigned(AgreementNotSignedCommand command, StaffViewer actor);

    /**
     * The basis lead's assigned Sale opens the next draft version after the owner's rejection or a lapse
     * (brokerage-agreement US-2 AC-3, E-6; E05-S5 spec S5-D10): version n + 1, a DRAFT copy of the latest version's
     * content, and one history row. In one transaction, the first failing step answers: the agreement (404); its basis
     * lead, locked and visible to the actor (404); the actor is its current assignee with SALE or SALE_LEADER (403); the
     * agreement, with a due lapse applied, is DRAFTING with no pending version (409 AGREEMENT_NEW_DRAFT_NOT_ALLOWED); the
     * data version (409 CONCURRENT_MODIFICATION); the E05-S1 check on the latest version's basis (409). A lapse due and
     * not stored yet is stored first, with its VERSION_LAPSED row at its deadline. A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         the agreement changed between
     *                                                                                     its read and the write
     */
    void openDraft(AgreementOpenDraftCommand command, StaffViewer actor);

    /**
     * An independent manager activates the version whose signed paper was recorded, after calling its owner, or, only
     * where the landlord's online answers are on, the version the owner confirmed online (brokerage-agreement US-3 AC-1,
     * AC-2, AC-4, AC-5; BR-6, BR-11, BR-16; E05-S6 spec S6-D1, E05-S11 spec S11-D6): the version ACTIVATED (its start
     * ahead) or EFFECTIVE with its activation record, the agreement ACTIVE, one history row and the outbox events of E05
     * (now, at the start when ahead, at the end, each within the outbox's horizon); no landlord notice (E05-S11 spec
     * S11-D10). In one transaction, the first failing step answers: without a call time, where online answers are off
     * (400 on ownerCalledAt), else the signed document's values (400 on the field); with one, each document value sent
     * beside it (400, one entry per field) and a call after now (400 on ownerCalledAt); the role is the controller's
     * method rule (403); the agreement (404); its basis lead, locked and visible to the actor (404); the actor is neither
     * the lead's current assignee, nor an author of versions 1 to n, nor the version's paper recorder (403
     * AGREEMENT_ACTIVATOR_NOT_INDEPENDENT); the agreement, with its due transitions applied, awaits confirmation with
     * that version confirmed and within its 14 days (409 AGREEMENT_NOT_AWAITING_ACTIVATION); the data version (409
     * CONCURRENT_MODIFICATION); by the version's basis, a paper record without a call time or with a call before the
     * record's minute (400 on ownerCalledAt), an online confirmation with a call time (409
     * AGREEMENT_PAPER_RECORD_REQUIRED); the statement version of the basis (409 AGREEMENT_STATEMENT_OUTDATED); the end
     * of the version's end date lies ahead (409 AGREEMENT_VERSION_PERIOD_ENDED); no mandatory fee with an old English
     * prefill name (E-16; E05-S9b spec S9b-D11: 409 AGREEMENT_FEE_NAME_NOT_ALLOWED, an entry per fee); the E05-S1 check
     * on the version's basis (409 with the groups). A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementContentException       a document value breaks its rule
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         the agreement changed between
     *                                                                                     its read and the write
     */
    void activate(AgreementActivateCommand command, StaffViewer actor);

    /**
     * An independent manager refuses to activate the version the owner confirmed, with a type and an optional private
     * note (brokerage-agreement US-3 AC-3, E-7, BR-17; E05-S6 spec S6-D4): the version ACTIVATION_REFUSED with its
     * refusal record, the agreement drafting again, one history row; no event and no notice. In one transaction, the
     * first failing step answers: the note's rule (400 on note); the role is the controller's method rule (403); the
     * agreement (404); its basis lead, locked and visible to the actor (404); the actor is independent, as for the
     * activation (403 AGREEMENT_ACTIVATOR_NOT_INDEPENDENT); the version awaits activation within its 14 days (409
     * AGREEMENT_NOT_AWAITING_ACTIVATION); the data version (409 CONCURRENT_MODIFICATION). A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementContentException       the note breaks its rule
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         the agreement changed between
     *                                                                                     its read and the write
     */
    void refuseActivation(AgreementRefuseActivationCommand command, StaffViewer actor);

    /**
     * Stores the lapses that are due, in three branches of one run (brokerage-agreement BR-10, BR-11, US-2 AC-3, US-3
     * AC-4; E05-S5 spec S5-D8, E05-S6 spec S6-D5, E05-S11 spec S11-D8): at most {@link #MAX_LAPSES_PER_RUN} agreements
     * whose version waits for the owner and was sent 7 days ago or more, oldest sending first; then at most as many whose
     * version the owner confirmed online 14 days ago or more without an activation, oldest confirmation first; then at
     * most as many whose version's signed paper was recorded 14 days ago or more without an activation, oldest record
     * first. Each in a transaction of its own:
     * the version LAPSED and the agreement drafting again through the guarded update, then one VERSION_LAPSED history
     * row at the deadline of the lapse that fell due, without an actor. An agreement changed since the selection (a lost
     * row-version race) is skipped silently; any other runtime failure of one agreement rolls it back and is logged as
     * BROKERAGE_TRANSITION_FAILED with its id and the exception's class name, and the run goes on.
     * <p>
     * Its only caller is AgreementLapseJob; no controller reaches it, so it takes no viewer.
     *
     * @return the number of lapses stored
     */
    int storeDueLapses();

    /**
     * Stores the starts that are due (brokerage-agreement BR-5, BR-6, US-3 AC-5; E05-S6 spec S6-D6): at most
     * {@link #MAX_STARTS_PER_RUN} agreements whose ACTIVATED version holds its activation record and starts today or
     * earlier in Vietnam, oldest start first; each in a transaction of its own, the version EFFECTIVE through the guarded
     * update, then one VERSION_STARTED history row at the start of its start date, without an actor. The failure rule of
     * {@link #storeDueLapses()} applies. No event: the one due at the start was appended at the activation.
     * <p>
     * Its only caller is AgreementStartJob; no controller reaches it, so it takes no viewer.
     *
     * @return the number of starts stored
     */
    int storeDueStarts();

    /**
     * Stores the expiries that are due (brokerage-agreement BR-5, BR-6, US-5 AC-1; E05-S8 spec S8-D2, S8-D3): at most
     * {@link #MAX_EXPIRIES_PER_RUN} agreements stored ACTIVE or SUSPENDED whose versions in effect all ended before today
     * in Vietnam, by id; each in a transaction of its own, the agreement EXPIRED at the end of its version that counts
     * through the guarded update, its pending version CANCELLED, then the history rows of what fell due, in time order
     * and without an actor (a lapse due before the end at its deadline, a start at its start, EXPIRED at the end). The
     * failure rule of {@link #storeDueLapses()} applies. No event (the one due at the end was appended at the
     * activation) and no notice; a suspended agreement's open record stays open.
     * <p>
     * Its only caller is AgreementExpiryJob; no controller reaches it, so it takes no viewer.
     *
     * @return the number of expiries stored
     */
    int storeDueExpiries();

    /**
     * A manager suspends an agreement in effect (brokerage-agreement BR-15, BR-16, US-5 AC-2; E05-S8 spec 3.1, S8-D6,
     * S8-D8): SUSPENDED, the transitions due before it stored with their rows, one SUSPENDED history row, a new open
     * suspension record and E05's event now. In one transaction, the first failing step answers: the note's rule (400 on
     * note); the agreement (404); its basis lead, locked and visible to the actor (404); the agreement row locked and read
     * again (404; another basis lead: 409 CONCURRENT_MODIFICATION); the effective state: ended (409 AGREEMENT_ENDED), not
     * in effect (409 AGREEMENT_NOT_IN_EFFECT), already suspended (409 AGREEMENT_ALREADY_SUSPENDED). No data version: a
     * stop wins over any command that read the state before it (S8-D8's named narrowing). A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementContentException       the note breaks its rule
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         the basis lead changed, or a
     *                                                                                     write lost a race
     */
    void suspend(AgreementSuspendCommand command, StaffViewer actor);

    /**
     * A manager who is not the basis lead's current assignee lifts the suspension (brokerage-agreement BR-15, BR-16,
     * US-5 AC-5; E05-S8 spec 3.2, S8-D6): ACTIVE again, the due transitions stored with their rows, one
     * SUSPENSION_RELEASED history row, the open record closed and E05's event now; no eligibility rerun. In one
     * transaction, the first failing step answers: the reason's rule (400 on reason); the agreement, its lead and the
     * locked read as {@link #suspend} (404, 409); the caller is the lead's current assignee (403
     * AGREEMENT_RELEASER_NOT_INDEPENDENT); the effective state: ended (409 AGREEMENT_ENDED), not suspended (409
     * AGREEMENT_NOT_SUSPENDED); the data version (409 CONCURRENT_MODIFICATION). A refusal writes nothing; a missing open
     * record rolls the whole command back.
     *
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementContentException       the reason breaks its rule
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         the basis lead changed, or a
     *                                                                                     write lost a race
     * @throws IllegalStateException                                                       no open record: the rule of
     *                                                                                     the records broken
     */
    void releaseSuspension(AgreementReleaseSuspensionCommand command, StaffViewer actor);

    /**
     * Staff terminate an agreement that has not ended (brokerage-agreement BR-14, BR-16, US-5 AC-2; E05-S8 spec 3.3,
     * S8-D1, S8-D5): TERMINATED at now with the termination record, its pending version CANCELLED, the due transitions
     * stored with their rows, one TERMINATED history row and E05's event now; no notice and no lead change. In one
     * transaction, the first failing step answers: the fields of the type (400 on the field); the agreement, its lead and
     * the locked read as {@link #suspend} (404, 409); UNIT_LET by a viewer who is not the assigned Sale (403
     * AGREEMENT_ASSIGNEE_ONLY), SUNVIBE_TERMINATED by a viewer who is not a manager (403
     * AGREEMENT_TERMINATION_NOT_ALLOWED); the effective state ended (409 AGREEMENT_ENDED). No data version (S8-D8's
     * named narrowing). A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementContentException       a field breaks its rule
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         the basis lead changed, or a
     *                                                                                     write lost a race
     */
    void terminate(AgreementTerminateCommand command, StaffViewer actor);

    /**
     * The basis lead's assigned Sale cancels an agreement that never took effect (brokerage-agreement BR-5, BR-16, US-1
     * AC-5; E05-S8 spec 3.4, S8-D7): CANCELLED at now, its pending version CANCELLED, the due transitions stored with
     * their rows, one CANCELLED history row and E05's event now. In one transaction, the first failing step answers: the
     * agreement, its lead and the locked read as {@link #suspend} (404, 409); the viewer is not the assigned Sale (403
     * AGREEMENT_ASSIGNEE_ONLY); the effective state: ended (409 AGREEMENT_ENDED), in effect (409 AGREEMENT_TOOK_EFFECT);
     * the data version (409 CONCURRENT_MODIFICATION). A refusal writes nothing.
     *
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible
     * @throws org.springframework.dao.ConcurrencyFailureException                         the basis lead changed, or a
     *                                                                                     write lost a race
     */
    void cancel(AgreementCancelCommand command, StaffViewer actor);

    /**
     * Staff record that the owner withdrew or narrowed the photo permission outside the site (brokerage-agreement BR-9,
     * BR-16, US-7 AC-1, AC-2; E05-S9b spec 3.1, S9b-D5, S9b-D6), on every agreement that has not ended: one record that
     * nobody edits or deletes, the latest reported date of each item it covers on the agreement, the due transitions
     * stored with their rows, one PHOTO_CONSENT_WITHDRAWN history row and E05's event now. No status, version, fee or
     * term changes. In one transaction, the first failing step answers: the record's fields (400 on the field); the
     * agreement, its lead and the locked read as {@link #suspend} (404, 409); a viewer who is neither the assigned Sale
     * nor a manager (404); the effective state ended (409 AGREEMENT_ENDED). A refusal writes nothing.
     * <p>
     * No data version is asked, a named narrowing of BR-5's check that extends the stops' (E05-S8 spec S8-D8): the
     * owner's word is recorded as it comes and must not lose to a write that committed first, and the record holds
     * nothing of the page the caller read that could overwrite a newer value.
     *
     * @throws vn.sunvibe.brokerage.core.domain.exception.AgreementContentException       a field breaks its rule
     * @throws vn.sunvibe.brokerage.core.application.exception.AgreementRefusedException  a refused step
     * @throws vn.sunvibe.brokerage.core.application.exception.BrokerageNotFoundException  the agreement or its lead is
     *                                                                                     not visible, or the viewer
     *                                                                                     may not record
     * @throws org.springframework.dao.ConcurrencyFailureException                         the basis lead changed, or a
     *                                                                                     write lost a race
     */
    void recordPhotoConsentWithdrawal(AgreementRecordPhotoConsentWithdrawalCommand command, StaffViewer actor);
}
