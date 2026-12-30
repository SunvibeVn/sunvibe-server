package vn.sunvibe.brokerage.core.infrastructure.persistence.entity;

import org.junit.jupiter.api.Test;
import vn.sunvibe.brokerage.core.domain.model.agreement.WithdrawalChannel;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * brokerage-agreement BR-17: a builder's own text would list every value set so far, the private ones included, so each
 * entity of the module that has a builder replaces it (SV-319).
 */
class EntityBuilderTextTest {

    @Test
    void builders_toString_withoutTheirValues() {
        assertEquals("BrokerageAgreementEntityBuilder[hidden]",
                BrokerageAgreementEntity.builder().ownerUserId("01JOWNER").ownerPartyId("01JRECORD")
                        .terminationNote("Secret note").toString());
        assertEquals("AgreementVersionEntityBuilder[hidden]", AgreementVersionEntity.builder().toString());
        assertEquals("AgreementSuspensionEntityBuilder[hidden]",
                AgreementSuspensionEntity.builder().note("Secret note").releaseReason("Secret reason").toString());
        assertEquals("AgreementVersionFeeEntityBuilder[hidden]",
                AgreementVersionFeeEntity.builder().name("Secret fee").amount(BigDecimal.TEN).toString());
        assertEquals("AgreementVersionFeeTierEntityBuilder[hidden]",
                AgreementVersionFeeTierEntity.builder().fromMonths(1).percent(75).toString());
        assertEquals("AgreementPhotoConsentWithdrawalEntityBuilder[hidden]",
                AgreementPhotoConsentWithdrawalEntity.builder().channel(WithdrawalChannel.EMAIL).source("Secret source")
                        .reportedOn(LocalDate.parse("2027-01-09")).toString());
    }

    /** E05-S9b spec S9b-D7 (PP-2): the stored record's own text names its id only. */
    @Test
    void photoConsentWithdrawal_toString_idOnly() {
        assertEquals("AgreementPhotoConsentWithdrawalEntity[W1]", AgreementPhotoConsentWithdrawalEntity.builder().id("W1")
                .channel(WithdrawalChannel.EMAIL).source("Secret source").reportedOn(LocalDate.parse("2027-01-09"))
                .build().toString());
    }
}
