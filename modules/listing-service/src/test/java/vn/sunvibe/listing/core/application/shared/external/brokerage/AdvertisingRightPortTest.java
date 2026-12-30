package vn.sunvibe.listing.core.application.shared.external.brokerage;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The set form of E05's answer on the port (listing-publish E06-S7c spec E06S7c-D7) and the one read of both halves of the
 * display facts (SV-362): a port that does not override one refuses it, so a test double that never calls it compiles
 * unchanged and a production adapter cannot answer nothing.
 */
class AdvertisingRightPortTest {

    @Test
    void setForms_default_unsupported() {
        AdvertisingRightPort port = new AdvertisingRightPort() {
            @Override
            public List<AgreementStandingFacts> standings(Collection<String> agreementIds, Instant now) {
                return List.of();
            }

            @Override
            public Optional<AdvertisingAnswerFacts> answer(String unitId, String agreementId, Instant now) {
                return Optional.empty();
            }

            @Override
            public Optional<AdvertisingAnswerFacts> answerUnderShareLock(String unitId, String agreementId, Instant now) {
                return Optional.empty();
            }

            @Override
            public Optional<AgreementTermsFacts> terms(String unitId, String agreementId, Instant now) {
                return Optional.empty();
            }

            @Override
            public Optional<AdvertisingReviewFacts> review(String unitId, String agreementId, Instant now) {
                return Optional.empty();
            }
        };
        Instant now = Instant.parse("2026-11-30T03:00:00Z");

        List<UnitAgreementPair> pairs = List.of(new UnitAgreementPair("01UNIT00000000000000000001",
                "01AGREEMENT000000000000001"));
        assertAll(
                () -> assertThrows(UnsupportedOperationException.class, () -> port.reviews(pairs, now)),
                () -> assertThrows(UnsupportedOperationException.class, () -> port.displayFacts(pairs, now)));
    }
}
