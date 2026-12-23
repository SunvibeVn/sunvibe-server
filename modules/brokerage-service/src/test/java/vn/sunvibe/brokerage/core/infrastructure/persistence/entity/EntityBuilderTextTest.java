package vn.sunvibe.brokerage.core.infrastructure.persistence.entity;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * brokerage-agreement BR-17: a builder's own text would list every value set so far, the private ones included, so each
 * entity of the module that has a builder replaces it (SV-319).
 */
class EntityBuilderTextTest {

    @Test
    void builders_toString_withoutTheirValues() {
        assertEquals("BrokerageAgreementEntityBuilder[hidden]",
                BrokerageAgreementEntity.builder().ownerUserId("01JOWNER").terminationNote("Secret note").toString());
        assertEquals("AgreementVersionEntityBuilder[hidden]", AgreementVersionEntity.builder().toString());
        assertEquals("AgreementSuspensionEntityBuilder[hidden]",
                AgreementSuspensionEntity.builder().note("Secret note").releaseReason("Secret reason").toString());
        assertEquals("AgreementVersionFeeEntityBuilder[hidden]",
                AgreementVersionFeeEntity.builder().name("Secret fee").amount(BigDecimal.TEN).toString());
        assertEquals("AgreementVersionFeeTierEntityBuilder[hidden]",
                AgreementVersionFeeTierEntity.builder().fromMonths(1).percent(75).toString());
    }
}
