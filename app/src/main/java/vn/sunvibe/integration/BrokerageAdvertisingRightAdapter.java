package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingPair;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightUseCase;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightView;
import vn.sunvibe.brokerage.core.application.usecase.AgreementStandingView;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingAnswerFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingReviewFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AdvertisingRightPort;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementStandingFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.AgreementTermsFacts;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitAgreementPair;
import vn.sunvibe.listing.core.application.shared.external.brokerage.UnitDisplayFacts;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeUseCase;
import vn.sunvibe.property.core.application.usecase.intake.UnitIntakeView;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Cross-module composition (listing-publish E06-S1 spec E06S1-D9, ADR-009): answers listing-service's advertising port
 * with brokerage-service's published, viewer-less {@link AdvertisingRightUseCase}, after listing checked its caller.
 * It forwards each call, the locked one to the locked read (ADR-012 decision 2), and copies the fields; the reason and
 * type codes pass as E05 sends them, unmapped, and the caller's instant goes on as it is. It joins the caller's
 * transaction. For {@link #displayFacts} it reads the units from property-service's {@link UnitIntakeUseCase} itself and
 * gives them to both (SV-362).
 */
@Component
@RequiredArgsConstructor
public class BrokerageAdvertisingRightAdapter implements AdvertisingRightPort {

    /** The isolation at which every statement of a transaction reads one snapshot. */
    private static final Integer SNAPSHOT = TransactionDefinition.ISOLATION_REPEATABLE_READ;

    private final AdvertisingRightUseCase rights;
    private final UnitIntakeUseCase intakes;

    @Override
    public List<AgreementStandingFacts> standings(Collection<String> agreementIds, Instant now) {
        return rights.standings(agreementIds, now).stream().map(BrokerageAdvertisingRightAdapter::toFacts).toList();
    }

    @Override
    public Optional<AdvertisingAnswerFacts> answer(String unitId, String agreementId, Instant now) {
        return rights.answers(List.of(new AdvertisingPair(unitId, agreementId)), now).stream()
                .findFirst()
                .map(BrokerageAdvertisingRightAdapter::toFacts);
    }

    @Override
    public Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId, Instant now) {
        return rights.answerUnderShareLock(new AdvertisingPair(unitId, agreementId), now)
                .map(BrokerageAdvertisingRightAdapter::toFacts);
    }

    /**
     * listing-publish E06-S2 spec E06S2-D13: E05's answer for the one pair, read as {@link #answer} reads it, and its
     * terms in effect, pending start date and pending terms copied as they are; listing applies the bounds.
     */
    @Override
    public Optional<AgreementTermsFacts> terms(String unitId, String agreementId, Instant now) {
        return rights.answers(List.of(new AdvertisingPair(unitId, agreementId)), now).stream()
                .findFirst()
                .map(view -> new AgreementTermsFacts(view.ended(), toFacts(view.termsInEffectOrNull()),
                        view.pendingStartDateOrNull(), toFacts(view.pendingTermsOrNull())));
    }

    /**
     * listing-publish E06-S4 spec E06S4-D13: E05's answer for the one pair, read as {@link #answer} reads it, every field
     * copied as it is and the terms translated as {@link #terms} translates them; listing maps the codes.
     */
    @Override
    public Optional<AdvertisingReviewFacts> review(String unitId, String agreementId, Instant now) {
        return rights.answers(List.of(new AdvertisingPair(unitId, agreementId)), now).stream()
                .findFirst()
                .map(BrokerageAdvertisingRightAdapter::toReviewFacts);
    }

    /**
     * listing-publish E06-S7c spec E06S7c-D7: E05's answers for the pairs in one {@code answers} call, each view copied as
     * {@link #review} copies it; an empty set makes no call.
     */
    @Override
    public List<AdvertisingReviewFacts> reviews(Collection<UnitAgreementPair> pairs, Instant now) {
        if (pairs.isEmpty()) {
            return List.of();
        }
        return rights.answers(toPairs(pairs), now).stream()
                .map(BrokerageAdvertisingRightAdapter::toReviewFacts)
                .toList();
    }

    /**
     * SV-362: one read of the units for E05's answers and for listing's availability. In one snapshot only a date could
     * tell two reads apart, and three are taken in this order: the caller's instant, then property's own date for the
     * units, then its date for the owners (brokerage-agreement E05-S12 spec S12-D11). The agreement's dates are judged at
     * the caller's instant, the ownership rows at the later dates. So when a day begins in between, a version that starts
     * on it is not yet in effect, and a second owner whose row starts on it still refuses the unit.
     */
    @Override
    public UnitDisplayFacts displayFacts(Collection<UnitAgreementPair> pairs, Instant now) {
        if (pairs.isEmpty()) {
            return new UnitDisplayFacts(List.of(), List.of());
        }
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !SNAPSHOT.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel())) {
            throw new IllegalStateException("one read of the units needs a transaction at REPEATABLE_READ");
        }
        List<String> unitIds = pairs.stream().map(UnitAgreementPair::unitId).distinct().toList();
        List<UnitIntakeView> units = intakes.forUnits(unitIds);
        List<AdvertisingRightView> answers = rights.answers(toPairs(pairs),
                units.stream().map(PropertyUnitBasisAdapter::toBasis).toList(), now);
        return new UnitDisplayFacts(answers.stream().map(BrokerageAdvertisingRightAdapter::toReviewFacts).toList(),
                units.stream().map(PropertyUnitInventoryAdapter::toAvailability).toList());
    }

    private static List<AdvertisingPair> toPairs(Collection<UnitAgreementPair> pairs) {
        return pairs.stream().map(pair -> new AdvertisingPair(pair.unitId(), pair.agreementId())).toList();
    }

    private static AdvertisingReviewFacts toReviewFacts(AdvertisingRightView view) {
        return new AdvertisingReviewFacts(view.unitId(), view.agreementId(), view.ended(), view.allowed(),
                view.reasonGroups(), view.endDateOrNull(), view.interiorPhotos(), view.exteriorPhotos(),
                toFacts(view.termsInEffectOrNull()), view.pendingStartDateOrNull(), toFacts(view.pendingTermsOrNull()));
    }

    private static AgreementTermsFacts.Terms toFacts(AdvertisingRightView.Terms termsOrNull) {
        if (termsOrNull == null) {
            return null;
        }
        AdvertisingRightView.Deposit deposit = termsOrNull.depositOrNull();
        return new AgreementTermsFacts.Terms(termsOrNull.monthlyRentOrNull(), deposit == null ? null : deposit.basis(),
                deposit == null ? null : deposit.monthsOrNull(), deposit == null ? null : deposit.amountOrNull(),
                termsOrNull.minimumTermMonthsOrNull(), termsOrNull.paymentPeriodMonthsOrNull(),
                termsOrNull.mandatoryFees().stream()
                        .map(fee -> new AgreementTermsFacts.Fee(fee.name(), fee.basis(), fee.amountOrNull(),
                                fee.chargeUnitOrNull()))
                        .toList());
    }

    private static AgreementStandingFacts toFacts(AgreementStandingView view) {
        return new AgreementStandingFacts(view.agreementId(), view.unitId(), view.transactionType(), view.ended(),
                view.basisLeadAssigneeIdOrNull());
    }

    private static AdvertisingAnswerFacts toFacts(AdvertisingRightView view) {
        return new AdvertisingAnswerFacts(view.unitId(), view.agreementId(), view.ended(), view.allowed(),
                view.reasonGroups());
    }
}
