package vn.sunvibe.property.core.domain.model.property.vo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.sunvibe.property.core.domain.model.property.enums.PropertyType;
import vn.sunvibe.property.core.presentation.converter.PropertyCreateRequestConverter;
import vn.sunvibe.property.core.presentation.dto.request.PropertyCreateRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** SV-103 (CORE-15): upper-casing a code does not depend on the host's locale (the Turkish i has a dot in capitals). */
class UpperCaseLocaleTest {

    private Locale hostLocale;

    @BeforeEach
    void useATurkishHost() {
        hostLocale = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr"));
    }

    @AfterEach
    void restoreTheHost() {
        Locale.setDefault(hostLocale);
    }

    @Test
    void money_currency_isUpperCasedByTheRootLocale() {
        assertEquals("INR", Money.of(1, "inr").getCurrency());
    }

    @Test
    void createRequest_propertyType_isUpperCasedByTheRootLocale() {
        PropertyCreateRequest request = new PropertyCreateRequest("DA-APT-001", "Title", null, "1 Bach Dang",
                "Thach Thang", "Hai Chau", null, null, null, "studio", 1, 1, 35.0, new BigDecimal("5000000"),
                new BigDecimal("5000000"), 6, "01OWNER0000000000000000000", List.of(), List.of(), List.of());

        assertEquals(PropertyType.STUDIO,
                new PropertyCreateRequestConverter().toCommand(request, "01CALLER000000000000000000").propertyType());
    }
}
