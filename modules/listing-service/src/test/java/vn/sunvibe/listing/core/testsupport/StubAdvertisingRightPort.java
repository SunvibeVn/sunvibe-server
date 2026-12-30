package vn.sunvibe.listing.core.testsupport;

import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitDisplayFacts;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * E05's advertising read for the service tests: standings and answers set per agreement, each call recorded by method,
 * and beside it the instant the call was asked at. An answer is given only for the pair of its own unit, as E05 leaves
 * out a pair on another unit.
 */
public class StubAdvertisingRightPort implements AdvertisingRightPort {

    private final Map<String, AgreementStandingFacts> standings = new HashMap<>();
    private final Map<String, AdvertisingAnswerFacts> answers = new HashMap<>();
    private final Map<String, AgreementTermsFacts> terms = new HashMap<>();
    private final Map<String, AdvertisingReviewFacts> reviews = new HashMap<>();
    private final List<String> calls = new ArrayList<>();
    private final List<Instant> instants = new ArrayList<>();
    private StubUnitInventoryPort units = new StubUnitInventoryPort();

    public void standing(AgreementStandingFacts standing) {
        standings.put(standing.agreementId(), standing);
    }

    public void answer(AdvertisingAnswerFacts answer) {
        answers.put(answer.agreementId(), answer);
    }

    public List<String> calls() {
        return List.copyOf(calls);
    }

    /** The instant of each call of {@link #calls()}, in the same order. */
    public List<Instant> instants() {
        return List.copyOf(instants);
    }

    @Override
    public List<AgreementStandingFacts> standings(Collection<String> agreementIds, Instant now) {
        record("standings " + agreementIds, now);
        return agreementIds.stream().map(standings::get).filter(Objects::nonNull).toList();
    }

    @Override
    public Optional<AdvertisingAnswerFacts> answer(String unitId, String agreementId, Instant now) {
        record("answer " + unitId + " " + agreementId, now);
        return answerOf(unitId, agreementId);
    }

    @Override
    public Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId, Instant now) {
        record("answerUnderShareLock " + unitId + " " + agreementId, now);
        return answerOf(unitId, agreementId);
    }

    /** The terms E05 answers for the agreement's pair; nothing by default. */
    public void terms(String unitId, String agreementId, AgreementTermsFacts facts) {
        terms.put(unitId + " " + agreementId, facts);
    }

    @Override
    public Optional<AgreementTermsFacts> terms(String unitId, String agreementId, Instant now) {
        record("terms " + unitId + " " + agreementId, now);
        return Optional.ofNullable(terms.get(unitId + " " + agreementId));
    }

    /** The whole answer E05 gives the review for its pair; nothing by default. */
    public void review(AdvertisingReviewFacts facts) {
        reviews.put(facts.unitId() + " " + facts.agreementId(), facts);
    }

    @Override
    public Optional<AdvertisingReviewFacts> review(String unitId, String agreementId, Instant now) {
        record("review " + unitId + " " + agreementId, now);
        return Optional.ofNullable(reviews.get(unitId + " " + agreementId));
    }

    /** The set form (E06S7c-D7): one call recorded with its pairs, the stored reviews of those pairs, in their order. */
    @Override
    public List<AdvertisingReviewFacts> reviews(Collection<UnitAgreementPair> pairs, Instant now) {
        record("reviews " + pairs.stream().map(pair -> pair.unitId() + " " + pair.agreementId()).toList(), now);
        return pairs.stream().map(pair -> reviews.get(pair.unitId() + " " + pair.agreementId()))
                .filter(Objects::nonNull).toList();
    }

    /** Where {@link #displayFacts} takes the units from; without it no unit is known. */
    public StubAdvertisingRightPort unitsFrom(StubUnitInventoryPort units) {
        this.units = units;
        return this;
    }

    /** The one read of both halves: one call recorded with its pairs, the stored reviews and the units' availability. */
    @Override
    public UnitDisplayFacts displayFacts(Collection<UnitAgreementPair> pairs, Instant now) {
        record("displayFacts " + pairs.stream().map(pair -> pair.unitId() + " " + pair.agreementId()).toList(), now);
        return new UnitDisplayFacts(pairs.stream().map(pair -> reviews.get(pair.unitId() + " " + pair.agreementId()))
                .filter(Objects::nonNull).toList(),
                units.stored(pairs.stream().map(UnitAgreementPair::unitId).distinct().toList()));
    }

    private void record(String call, Instant now) {
        calls.add(call);
        instants.add(now);
    }

    private Optional<AdvertisingAnswerFacts> answerOf(String unitId, String agreementId) {
        return Optional.ofNullable(answers.get(agreementId)).filter(answer -> answer.unitId().equals(unitId));
    }
}
