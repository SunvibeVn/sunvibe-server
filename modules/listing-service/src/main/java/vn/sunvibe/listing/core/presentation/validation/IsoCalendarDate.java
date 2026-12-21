package vn.sunvibe.listing.core.presentation.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * A text that is a calendar date {@code yyyy-MM-dd} (listing-publish E06-S11 spec 4.1): kept as a text in the request,
 * so a date that does not exist is answered on its own property like every other broken rule, and not as a body that
 * cannot be read. The four digits of the year bound it before any arithmetic. Null passes.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = IsoCalendarDate.Validator.class)
public @interface IsoCalendarDate {

    String message() default "This value is not accepted.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    /** Checks that the text is exactly one existing date. */
    class Validator implements ConstraintValidator<IsoCalendarDate, String> {

        private static final int LENGTH = "yyyy-MM-dd".length();

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            if (value.length() != LENGTH) {
                return false;
            }
            try {
                LocalDate.parse(value);
                return true;
            } catch (DateTimeParseException e) {
                // the answer names the property only, never the text
                return false;
            }
        }
    }
}
