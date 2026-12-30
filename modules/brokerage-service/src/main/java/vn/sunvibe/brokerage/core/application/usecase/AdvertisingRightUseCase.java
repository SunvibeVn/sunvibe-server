package vn.sunvibe.brokerage.core.application.usecase;

import vn.sunvibe.brokerage.core.application.shared.external.property.UnitBasisFacts;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Use Case - whether Sunvibe may advertise units now under their agreements, group (ii) of the listing brief, and a
 * locking read of one agreement (brokerage-agreement BR-12, BR-13, US-4 AC-1, AC-2; listing section 7, LM-16; ADR-012
 * decision 2, D12-13; E05-S6 spec S6-D9 to S6-D11). Each answer is computed at the call and never stored, and judged at
 * the instant its caller gives: one request asks at one instant (E05-S12 spec S12-D10).
 * <p>
 * Viewer-less. Called only by listing's ports through an adapter in {@code vn.sunvibe.integration}, after listing
 * checked its own visibility, or by an anonymous public read that shows none of these values except through the
 * listing's own terms snapshot (ADR-012 decision 1); never exposed over HTTP (ADR-009; ViewerlessReadArchTest). A pair
 * whose agreement does not exist or belongs to another unit is left out: its consumer reads absence as "not allowed"
 * (fail closed). A failing read of another module reaches the caller as its exception, never as an answer.
 * <p>
 * Once an agreement ended (brokerage-agreement E05-S8 spec S8-D13), {@code endDate} and {@code endsAt} stay the planned
 * end of the version that counts, never the moment the agreement ended: a terminated agreement keeps its version's
 * planned end, and one terminated before its activated version started has no version that counts and answers both
 * {@code null}. A consumer reads {@code ended} (and the group {@code ENDED}) to know that the agreement ended.
 */
public interface AdvertisingRightUseCase {

    /** The most pairs, agreement ids or unit ids one call takes, counted after nulls and repeats are dropped. */
    int MAX_PAIRS = 250;

    /**
     * The answer for each pair, read-only, joining the caller's transaction (or none), at a fixed number of statements
     * whatever the count, with no lock. Null elements and repeats are dropped first.
     *
     * @param now the instant of the caller's request, at which the agreement's dates are judged
     * @throws IllegalArgumentException for more than {@link #MAX_PAIRS} distinct pairs, before any statement
     */
    List<AdvertisingRightView> answers(Collection<AdvertisingPair> pairs, Instant now);

    /**
     * As {@link #answers(Collection, Instant)}, from the units the caller already read by read 1 of ADR-012 decision 2
     * instead of reading them here (SV-362), for a caller that needs that read itself. The caller read them in the same
     * transaction at {@code REPEATABLE_READ}, so that they and the reads made here are one snapshot. A unit that is not
     * among them is answered as one property does not know (fail closed).
     *
     * @throws IllegalArgumentException for more than {@link #MAX_PAIRS} distinct pairs, before any statement
     */
    List<AdvertisingRightView> answers(Collection<AdvertisingPair> pairs, List<UnitBasisFacts> units, Instant now);

    /**
     * The unfinished agreement of each of those units and that transaction type code (brokerage-agreement BR-1: at most
     * one each); an unknown type answers empty.
     *
     * @throws IllegalArgumentException for more than {@link #MAX_PAIRS} distinct unit ids, before any statement
     */
    List<UnfinishedAgreementView> unfinishedOf(Collection<String> unitIds, String transactionType);

    /**
     * Group (ii) of each of those agreements: its unit and type, whether it ended, and its basis lead's current assignee;
     * an unknown agreement is left out.
     *
     * @param now the instant of the caller's request, at which an agreement past its end date is ended
     * @throws IllegalArgumentException for more than {@link #MAX_PAIRS} distinct ids, before any statement
     */
    List<AgreementStandingView> standings(Collection<String> agreementIds, Instant now);

    /**
     * The answer for one pair read after a FOR SHARE lock on the agreement row, held to the end of the caller's
     * transaction (ADR-012 decision 2 "Commands", D12-13): a stop or activation that starts while it is held waits on its
     * guarded update until the caller commits. Lock order: the listing's row, then the agreement row. Empty when the
     * agreement does not exist or belongs to another unit.
     * <p>
     * The dates are judged at the start of the caller's command, the state is read after the lock (brokerage-agreement
     * E05-S12 spec S12-D10): a stop that committed during the wait wins, and only a day that began during the wait is
     * still judged as the day before, until the next read.
     *
     * @param now the instant of the caller's command, taken at its start and not after the wait for the lock
     * @throws IllegalStateException when called with no transaction, or inside a read-only one (PostgreSQL refuses the
     *                               lock there), before any statement; one exception type for both misuses
     */
    Optional<AdvertisingRightView> answerUnderShareLock(AdvertisingPair pair, Instant now);
}
