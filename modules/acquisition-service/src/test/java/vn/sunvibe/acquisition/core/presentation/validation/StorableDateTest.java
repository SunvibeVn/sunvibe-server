package vn.sunvibe.acquisition.core.presentation.validation;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SV-104 ACQ-04: a date PostgreSQL cannot store is refused on its field. */
class StorableDateTest {

    private final StorableDate.Validator validator = new StorableDate.Validator();

    @Test
    void isValid_yearOneToYear9999_passes() {
        assertTrue(validator.isValid(LocalDate.of(1, 1, 1), null));
        assertTrue(validator.isValid(LocalDate.of(2026, 11, 1), null));
        assertTrue(validator.isValid(LocalDate.of(9999, 12, 31), null));
        assertTrue(validator.isValid(null, null));
    }

    @Test
    void isValid_outsideTheRange_isRefused() {
        assertFalse(validator.isValid(LocalDate.of(0, 12, 31), null));
        assertFalse(validator.isValid(LocalDate.of(10000, 1, 1), null));
        assertFalse(validator.isValid(LocalDate.MIN, null));
        assertFalse(validator.isValid(LocalDate.MAX, null));
    }
}
