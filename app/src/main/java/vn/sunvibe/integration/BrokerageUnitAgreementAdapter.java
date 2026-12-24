package vn.sunvibe.integration;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import vn.sunvibe.brokerage.core.application.usecase.AdvertisingRightUseCase;
import vn.sunvibe.property.core.application.shared.external.agreement.UnitAgreementPort;

import java.util.List;
import java.util.Set;

/**
 * Cross-module composition (property-create paper-owner spec 7.5, ADR-009): answers property-service's question about
 * unfinished agreements with brokerage-service's published, viewer-less {@link AdvertisingRightUseCase}, which takes one
 * transaction type and a bounded number of units per call. It joins the caller's transaction.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrokerageUnitAgreementAdapter implements UnitAgreementPort {

    /**
     * Every transaction type of brokerage-service, by its code. The use case answers an unknown type with an empty list, so
     * a type missing here would read as no agreement: BrokerageUnitAgreementAdapterTest compares the two lists.
     */
    static final List<String> TRANSACTION_TYPES = List.of("LONG_TERM_RENT");

    private final AdvertisingRightUseCase rights;

    @Override
    public boolean anyUnfinished(Set<String> unitIds) {
        List<String> units = unitIds.stream().toList();
        try {
            for (int from = 0; from < units.size(); from += AdvertisingRightUseCase.MAX_PAIRS) {
                List<String> group = units.subList(from, Math.min(from + AdvertisingRightUseCase.MAX_PAIRS, units.size()));
                for (String transactionType : TRANSACTION_TYPES) {
                    if (!rights.unfinishedOf(group, transactionType).isEmpty()) {
                        return true;
                    }
                }
            }
            return false;
        } catch (RuntimeException e) {
            // The port's contract: every failure is a yes, and the caller refuses. The message may quote ids.
            log.warn("Unfinished agreements could not be read, answered yes: {}", e.getClass().getName());
            return true;
        }
    }
}
