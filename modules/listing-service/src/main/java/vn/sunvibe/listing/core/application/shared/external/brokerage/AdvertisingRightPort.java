package vn.sunvibe.listing.core.application.shared.external.brokerage;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Port - E05's viewer-less advertising read, as listing uses it (listing-publish E06-S1 spec E06S1-D9, section 5.2;
 * ADR-009; brokerage-agreement as-built S6-D7 to S6-D11). The caller has checked first that its own caller may see what
 * it asks (ADR-012 decision 2): the read itself checks nothing. Every type here is a {@code java.*} value or a record of
 * listing's ports.
 *
 * <p>Every method takes the one instant of the caller's request, at which E05 judges the agreement's dates
 * (brokerage-agreement E05-S12 spec S12-D10): a request that asks twice gives the same instant twice, so a day that
 * begins between its reads never answers it in two ways.
 */
public interface AdvertisingRightPort {

    /** ADR-012 decision 2: the pairs one call of {@link #reviews} takes, E05's bound of pairs per read. */
    int MAX_PAIRS = 250;

    /** Group (ii) of each of those agreements; an unknown agreement is left out. */
    List<AgreementStandingFacts> standings(Collection<String> agreementIds, Instant now);

    /**
     * E05's answer for the pair, with no lock; empty when the agreement does not exist or belongs to another unit (read
     * as "not allowed").
     */
    Optional<AdvertisingAnswerFacts> answer(String unitId, String agreementId, Instant now);

    /**
     * E05's answer for the pair, read after a FOR SHARE lock on the agreement row held to the end of the caller's
     * transaction (ADR-012 decision 2 "Commands"): a stop that starts while it is held waits until the caller commits.
     * Lock order: the listing's row, then the agreement row. Empty when the agreement does not exist or belongs to
     * another unit. The dates are judged at the start of the command, which {@code now} is, and the state is read after
     * the lock: a stop that committed during the wait wins.
     *
     * @throws IllegalStateException when called with no read-write transaction (PostgreSQL refuses the lock in a
     *                               read-only one)
     */
    Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId, Instant now);

    /**
     * The terms in E05's answer for the pair (listing-publish E06-S2 spec E06S2-D13): a plain read in the caller's
     * transaction, no lock; empty when E05 answers nothing for the pair.
     */
    Optional<AgreementTermsFacts> terms(String unitId, String agreementId, Instant now);

    /**
     * E05's whole answer for the pair as the review shows it (listing-publish E06-S4 spec E06S4-D11, E06S4-D13): a plain
     * read in the caller's transaction, no lock; empty when E05 answers nothing for the pair.
     */
    Optional<AdvertisingReviewFacts> review(String unitId, String agreementId, Instant now);

    /**
     * E05's whole answer for each pair as {@link #review} gives it for one (listing-publish E06-S7c spec E06S7c-D7, the
     * listing job's set read; ADR-012 decision 2): a plain read in the caller's transaction, no lock; a pair E05 leaves out
     * is absent; at most {@link #MAX_PAIRS} pairs. The default exists so the test doubles that never call it compile
     * unchanged; it refuses the call.
     */
    default List<AdvertisingReviewFacts> reviews(Collection<UnitAgreementPair> pairs, Instant now) {
        throw new UnsupportedOperationException("this port has no set form of E05's answer");
    }

    /**
     * {@link #reviews} for the pairs and the availability of their units, both judged from one read of property's units
     * (SV-362). Only in a transaction at {@code REPEATABLE_READ}: there a second read would answer the same. In a weaker
     * one it would also see a unit that was taken in between, so such a caller keeps the two reads. No lock; at most
     * {@link #MAX_PAIRS} pairs. The default refuses the call, as that of {@link #reviews}.
     *
     * @throws IllegalStateException outside a transaction at {@code REPEATABLE_READ}, before any read
     */
    default UnitDisplayFacts displayFacts(Collection<UnitAgreementPair> pairs, Instant now) {
        throw new UnsupportedOperationException("this port has no read of both halves of the display facts");
    }
}
