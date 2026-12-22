package vn.sunvibe.acquisition.core.presentation.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.LocalDate;

/**
 * A date the database can store and an answer can show as yyyy-MM-dd: year 1 to year 9999. A technical range only,
 * not a business limit; far outside it the value would fail on save instead of being refused on its field. Null passes.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = StorableDate.Validator.class)
public @interface StorableDate {

    String message() default "Date must be from 0001-01-01 to 9999-12-31.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /** Checks the year of the date. */
    class Validator implements ConstraintValidator<StorableDate, LocalDate> {

        @Override
        public boolean isValid(LocalDate value, ConstraintValidatorContext context) {
            return value == null || (value.getYear() >= 1 && value.getYear() <= 9999);
        }
    }
}
